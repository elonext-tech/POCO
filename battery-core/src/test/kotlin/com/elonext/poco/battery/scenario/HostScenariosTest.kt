@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.profile.RamProfiles
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import com.elonext.poco.memory.contracts.Support as MemorySupport
import com.elonext.poco.thermal.contracts.Support as ThermalSupport

/** Cenário 8: o hospedeiro e a pilha com os pilares 04 e 05 reais (BI-11, BI-15, BI-22). */
class HostScenariosTest {
    private val charges = listOf(80 to EnergyLevel.NORMAL, 25 to EnergyLevel.ATTENTION, 10 to EnergyLevel.LOW, 3 to EnergyLevel.CRITICAL)

    @Test fun `recusa vem com motivo e nao prende vaga`() {
        for ((percent, level) in charges) scenario({ this.percent = percent }) { lab ->
            assertEquals(level, lab.level)
            val base = FakeHost(); val host = lab.controller.guard(base); lab.settle()
            val limited = host.policy.value
            for (priority in WorkPriority.entries) for (heavy in listOf(false, true)) for (mb in listOf(0, 1, limited.memoryBudgetMb, limited.memoryBudgetMb + 1)) {
                val m = "$level $priority pesado=$heavy $mb MB"
                val fits = priority in limited.allowedPriorities && (!heavy || limited.maxHeavyOperations > 0) && mb <= limited.memoryBudgetMb
                val quick = priority == WorkPriority.CRITICAL && !heavy
                val admission = host.admit(ask(priority, mb, heavy))
                if (fits) admission.granted(m).close() else if (!quick) admission.refused(m) else (admission as? Admission.Granted)?.close()
                base.assertFree(m)
            }
        }
    }

    @Test fun `soma do que foi admitido nunca passa dos limites e comando rapido ainda cabe`() {
        for ((percent, _) in charges) scenario({ this.percent = percent }) { lab ->
            val base = FakeHost(roomy(concurrency = 8, heavy = 4)); val host = lab.controller.guard(base); lab.settle()
            val p = host.policy.value
            val light = List(10) { host.admit(ask(memoryMb = 10)) }.filterIsInstance<Admission.Granted>()
            assertTrue("$percent%: ${light.size} de ${p.maxConcurrency}", light.size in 1..p.maxConcurrency)
            host.admit(ask(WorkPriority.CRITICAL)).granted("$percent%: rápido com tudo ocupado").close()
            light.forEach { it.close() }
            val heavy = List(10) { host.admit(ask(heavy = true)) }.filterIsInstance<Admission.Granted>()
            assertTrue("$percent%: ${heavy.size} pesados de ${p.maxHeavyOperations}", heavy.size <= p.maxHeavyOperations)
            heavy.forEach { it.close() }
            val chunk = p.memoryBudgetMb / 2
            val big = List(4) { host.admit(ask(memoryMb = chunk)) }.filterIsInstance<Admission.Granted>()
            assertTrue("$percent%: ${big.size} x $chunk MB em ${p.memoryBudgetMb}", big.size * chunk <= p.memoryBudgetMb)
            big.forEach { it.close(); it.close() }
            base.assertFree("$percent%")
        }
    }

    @Test fun `vaga volta em sucesso, erro e cancelamento`() = scenario { lab ->
        val base = FakeHost(); val host = lab.controller.guard(base)
        repeat(300) { host.admit(ask(heavy = it % 2 == 0)).granted("$it").use { } }
        repeat(300) { runCatching { host.admit(ask()).granted("$it").use { error("falhou") } } }
        repeat(300) { val job = launch { host.admit(ask()).granted("$it").use { awaitCancellation() } }; lab.settle(); job.cancel(); job.join() }
        base.assertFree()
    }

    @Test fun `pedir o hospedeiro duas vezes devolve o mesmo`() = scenario { lab ->
        val a = FakeHost(); val b = FakeHost(); val host = lab.controller.guard(a)
        assertSame(host, lab.controller.guard(a)); assertSame(host, lab.controller.guard(host))
        assertTrue(host !== lab.controller.guard(b))
        lab.controller.close()
        assertThrows(IllegalStateException::class.java) { lab.controller.guard(FakeHost()) }
    }

    @Test fun `comando rapido passa em todos os niveis, parado, sem leitura e encerrado`() {
        for (percent in listOf(100, 25, 10, 1, null)) scenario({ this.percent = percent; conditions = PowerConditions(powerSave = true, deviceIdle = true) }) { lab ->
            val base = FakeHost(); val host = lab.controller.guard(base)
            fun quick(m: String) { host.admit(ask(WorkPriority.CRITICAL)).granted("$percent% $m").close(); assertTrue(WorkPriority.CRITICAL in host.policy.value.allowedPriorities) }
            quick("no nível")
            lab.phone.failSample = true; lab.advance(HOUR)
            val reads = lab.phone.samples; quick("sem leitura"); assertEquals("comando rápido não espera leitura", reads, lab.phone.samples)
            lab.controller.stop(); quick("parado"); lab.controller.close(); quick("encerrado")
            base.assertFree()
        }
    }

    @Test fun `mudanca de nivel e do pilar 01 chega a quem observa`() = scenario { lab ->
        val base = FakeHost(); val host = lab.controller.guard(base); lab.settle()
        assertEquals(base.policy.value.maxHeavyOperations, host.policy.value.maxHeavyOperations)
        lab.percent(10); assertEquals(0, host.policy.value.maxHeavyOperations)
        base.change(roomy(memoryMb = 100)); lab.settle()
        assertTrue(host.policy.value.memoryBudgetMb <= 50)
        host.admit(ask(memoryMb = 60)).refused()
    }

    @Test fun `aceleradores ficam fora no nivel baixo e critico com o motivo`() {
        for ((percent, level) in charges) scenario({ this.percent = percent }) { lab ->
            val base = FakeHost(); val host = lab.controller.guard(base)
            val selection = host.select(Operation.DOT_I8)
            assertTrue(base.selection.order.containsAll(selection.order) && Backend.CPU_BASIC in selection.order)
            if (level.severity >= EnergyLevel.LOW.severity) {
                assertTrue("$level", Backend.GPU !in selection.order && Backend.GPU !in host.policy.value.backendPreference)
                assertTrue("$level", selection.rejected.any { it.backend == Backend.GPU && it.reason.isNotBlank() })
            } else assertEquals(base.selection.order, selection.order)
        }
    }

    private class Heat(var state: ThermalState = ThermalState.NONE) : ThermalPlatform {
        private var listener: ((ThermalState) -> Unit)? = null
        override fun capabilities() = ThermalCapabilities(36, ThermalSupport.SUPPORTED)
        override fun status() = state
        override fun listen(listener: (ThermalState) -> Unit): AutoCloseable { this.listener = listener; listener(state); return AutoCloseable { this.listener = null } }
        override fun headroom(forecastSeconds: Int): Float? = null
        override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
        override fun battery() = BatteryHeat(31.0, false)
        fun emit(now: ThermalState) { state = now; listener?.invoke(now) }
    }
    private class Ram(private val now: () -> Long, var availableMb: Long = 5_000) : MemoryPlatform {
        override fun capabilities() = MemoryCapabilities(36, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED)
        override fun sample(depth: SampleDepth) = MemorySample(now(), 8_000 * MB, availableMb * MB, 400 * MB, availableMb <= 400, false, javaUsedBytes = 40 * MB, javaMaxBytes = 512 * MB)
        override fun listen(listener: (MemorySignal) -> Unit) = AutoCloseable {}
        override fun exits(): List<ProcessExit> = emptyList()
        override fun close() {}
    }

    @Test fun `empilhado sobre os pilares 04 e 05 reais vale o limite mais restritivo`() = scenario { lab ->
        val heat = Heat(); val ram = Ram(lab.clock::monotonicNs)
        val context = StandardTestDispatcher(testScheduler) + lab.parent
        val memory = MemoryController(ram, RamProfiles.of(ram.sample(SampleDepth.SYSTEM), 512), lab.clock, context)
        val thermal = ThermalController(heat, ThermalProfile.of(NeuralProfile.F), lab.clock, context)
        memory.start(); thermal.start(); lab.advance(10 * MINUTE)
        val base = FakeHost(roomy(memoryMb = 400, concurrency = 6, heavy = 3))
        // Cada pilar sozinho, sobre bases próprias, dá a referência.
        val alone = listOf(memory.guard(FakeHost(base.policy.value)), thermal.guard(FakeHost(base.policy.value)), lab.controller.guard(FakeHost(base.policy.value)))
        val stacked = lab.controller.guard(thermal.guard(memory.guard(base)))
        assertSame(stacked, lab.controller.guard(stacked))
        for (percent in listOf(80, 25, 10, 3)) for (state in listOf(ThermalState.NONE, ThermalState.MODERATE, ThermalState.CRITICAL)) for (free in listOf(5_000L, 900L, 300L)) {
            // Várias etapas de recuperação de cada pilar antes de conferir.
            lab.phone.percent = percent; heat.emit(state); ram.availableMb = free
            repeat(8) { lab.emit(); memory.refresh(); lab.advance(MINUTE) }
            memory.refresh(); lab.emit()
            val now = stacked.policy.value; val m = "$percent% $state $free MB"
            for (one in alone.map { it.policy.value }) {
                assertUp("$m memória", one.memoryBudgetMb, now.memoryBudgetMb); assertUp("$m vagas", one.maxConcurrency, now.maxConcurrency); assertUp("$m pesado", one.maxHeavyOperations, now.maxHeavyOperations)
                assertTrue("$m: ${now.allowedPriorities}", one.allowedPriorities.containsAll(now.allowedPriorities)); assertTrue(m, one.backendPreference.containsAll(now.backendPreference))
            }
            assertEquals("$m: pesado é o menor dos três", alone.minOf { it.policy.value.maxHeavyOperations }, now.maxHeavyOperations)
            stacked.admit(ask(WorkPriority.CRITICAL)).granted("$m rápido").close()
            val heavy = stacked.admit(ask(heavy = true))
            if (now.maxHeavyOperations == 0) heavy.refused(m) else (heavy as? Admission.Granted)?.close()
            base.assertFree(m)
        }
        lab.phone.percent = 80; heat.emit(ThermalState.NONE); ram.availableMb = 5_000
        repeat(10) { lab.emit(); memory.refresh(); lab.advance(MINUTE) }
        stacked.admit(ask(heavy = true)).granted("tudo normal de novo").close()
        thermal.close(); memory.close(); lab.settle()
    }

    private companion object { const val MB = 1L shl 20 }
}
