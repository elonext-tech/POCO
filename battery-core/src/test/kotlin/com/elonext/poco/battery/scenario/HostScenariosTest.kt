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
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
            // 50% cabe duas vezes; 70% só uma, mesmo que a sobra do pilar 01 desse para mais.
            for (share in listOf(20, 50, 70)) {
                val chunk = p.memoryBudgetMb * share / 100
                val big = List(8) { host.admit(ask(memoryMb = chunk)) }.filterIsInstance<Admission.Granted>()
                assertTrue("$percent%: ${big.size} x $chunk MB em ${p.memoryBudgetMb}", big.size in 1..p.memoryBudgetMb / chunk)
                big.forEach { it.close(); it.close() }
            }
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

    /** O pedido rápido chega de outra thread no meio da conferência de outro, em cada passo dela: repetível, sem depender de sorte. */
    @Test fun `comando rapido que chega durante a admissao de outro nao e recusado`() {
        for ((percent, level) in charges) scenario({ this.percent = percent }) { lab ->
            val base = FakeHost(roomy(concurrency = 4)); lateinit var host: NeuralEngineHost
            val owner = Thread.currentThread(); val quick = ArrayList<Thread>(); val refused = events()
            val busy = object : NeuralEngineHost by base {
                override fun admit(request: WorkRequest): Admission = base.admit(request).also {
                    if (Thread.currentThread() === owner) {
                        val other = Thread { when (val answer = host.admit(ask(WorkPriority.CRITICAL))) { is Admission.Granted -> answer.close(); is Admission.Refused -> refused += answer.reason } }
                        quick += other; other.start()
                        // Respondido ou à espera da conferência: só então a admissão comum segue.
                        while (other.isAlive && other.state != Thread.State.BLOCKED) Thread.yield()
                    }
                }
            }
            host = lab.controller.guard(busy)
            (host.admit(ask()) as? Admission.Granted)?.close()
            quick.forEach { it.join(5_000); assertTrue("$level: comando rápido preso", !it.isAlive) }
            assertTrue(quick.isNotEmpty()); assertEquals("$level: ${quick.size} pedidos", emptyList<String>(), refused.toList())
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
        val memory = MemoryController(ram, RamProfiles.of(ram.sample(SampleDepth.entries.first()), 512), lab.clock, context)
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

    /** Prazos do pilar 02 em tempo real: bloqueia para o relógio virtual não correr durante a inferência. */
    @Test fun `inferencia real passa pela pilha e e recusada quando a bateria nao permite`() = scenario { lab ->
        val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }
        val manifest = models.manifests().first { it.id == "digits-cnn-int8" }
        val graph = ModelValidator.validate(manifest, models.model(manifest))
        val case = ReferenceSets.parse(models.references(manifest), graph).first()
        fun request(priority: WorkPriority) = InferenceRequest(graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, case.inputs[i]) }, manifest.id, priority = priority)
        val hardware = NeuralHardware(arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD), openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36)
        val ram = Ram(lab.clock::monotonicNs); val context = StandardTestDispatcher(testScheduler) + lab.parent
        val memory = MemoryController(ram, RamProfiles.of(ram.sample(SampleDepth.entries.first()), 512), lab.clock, context)
        val thermal = ThermalController(Heat(), ThermalProfile.of(NeuralProfile.F), lab.clock, context)
        memory.start(); thermal.start(); lab.advance(10 * MINUTE)
        val base = FakeHost(); val stacked = lab.controller.guard(thermal.guard(memory.guard(base)))
        val controls = BudgetControls(thermal = thermal.control, memory = memory.control, battery = lab.controller.control)
        NeuralEngine(NeuralPlatform(stacked, { hardware }), models, emptyList(), NeuralConfig(controls = controls)).use { neural ->
            fun run(priority: WorkPriority = WorkPriority.BACKGROUND) = runBlocking(Dispatchers.Default) { neural.run(request(priority)) }
            // A leitura de memória envelhece rápido e recupera por etapas: sem isto, o pilar 05 é que estaria limitando.
            repeat(8) { memory.refresh(); lab.advance(MINUTE) }
            memory.refresh()
            val free = neural.budget(); val first = run()
            assertTrue("$first", first is NeuralResult.Success)
            memory.refresh(); lab.percent(3)
            val tight = neural.budget()
            assertTrue("livre $free, apertado $tight", tight.memoryMb < free.memoryMb && tight.concurrency <= free.concurrency && tight.threads <= free.threads && Backend.GPU !in tight.backends)
            val second = run()
            assertTrue("segundo plano no nível crítico: $second", second is NeuralResult.Failure)
            assertTrue("conversa leve da pessoa continua", run(WorkPriority.USER_VISIBLE) is NeuralResult.Success)
            stacked.admit(ask(WorkPriority.CRITICAL)).granted("comando rápido").close()
            lab.percent(90); repeat(8) { memory.refresh(); lab.advance(MINUTE) }; memory.refresh()
            assertTrue("depois de recuperar", run() is NeuralResult.Success)
        }
        base.assertFree(); thermal.close(); memory.close(); lab.settle()
    }

    private companion object { const val MB = 1L shl 20 }
}
