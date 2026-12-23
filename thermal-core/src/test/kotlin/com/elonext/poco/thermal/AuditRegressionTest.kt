@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.HintSession
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Um teste por achado de `reports/thermal/audit/auditoria-1.md`. */
class AuditRegressionTest {
    private fun heavy(id: String) = ResourceRequest(id, setOf(ThermalResource.CPU_HEAVY), WorkPriority.USER_VISIBLE)
    private fun TestScope.pass(ms: Long) { testScheduler.advanceTimeBy(ms); testScheduler.runCurrent() }

    @Test
    fun `G1 consulta antiga nao apaga evento severo mais novo`() = runTest {
        val bench = Bench()
        var race = false
        val platform = object : ThermalPlatform by bench {
            override fun status(): ThermalState = if (race) { race = false; bench.emit(ThermalState.SEVERE); ThermalState.NONE } else bench.status()
        }
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            race = true
            thermal.refresh()
            assertEquals(ThermalState.SEVERE, thermal.state.value.readings.status)
            pass(600_000)
            assertEquals(ThermalRisk.ELEVATED, thermal.state.value.level)
        }
    }

    @Test
    fun `G2 sem leitura o nivel critico permanece e o trabalho pesado segue recusado`() = runTest {
        val bench = Bench(margin = null)
        controller(bench).use { thermal ->
            thermal.start()
            bench.emit(ThermalState.CRITICAL)
            bench.emit(ThermalState.UNKNOWN)
            repeat(20) { pass(60_000); thermal.refresh() }
            assertEquals(ThermalRisk.CRITICAL, thermal.state.value.level)
            assertTrue(thermal.heavy(heavy("a"), 100) { 1 } is HeavyOutcome.Refused)
        }
    }

    @Test
    fun `G2 parado o nivel critico permanece mesmo com uso`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); bench.emit(ThermalState.CRITICAL); thermal.stop()
            repeat(20) { pass(60_000); thermal.begin(ThermalActivity.HEAVY).close(); thermal.suspendGpu(1) }
            assertEquals(ThermalRisk.CRITICAL, thermal.state.value.level)
            assertEquals(0, thermal.limits().maxHeavy)
        }
    }

    @Test
    fun `G3 evento desconhecido tira o nivel do normal na hora`() = runTest {
        val bench = Bench(margin = null)
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            bench.emit(ThermalState.UNKNOWN)
            assertEquals(ThermalRisk.UNKNOWN, thermal.state.value.level)
        }
    }

    @Test
    fun `M1 aceleradores voltam so depois da recuperacao`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            assertTrue(thermal.limits().gpuAllowed)
            bench.emit(ThermalState.SEVERE); bench.emit(ThermalState.NONE)
            repeat(400) {
                pass(1_000)
                val state = thermal.state.value
                if (state.recovery.active || state.level.severity >= 3) assertFalse("$state", thermal.limits().gpuAllowed || thermal.limits().npuAllowed)
            }
            assertTrue(thermal.limits().gpuAllowed && thermal.limits().npuAllowed)
        }
    }

    @Test
    fun `M2 parar e iniciar frio mantem o orcamento cheio`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val full = thermal.limits()
            repeat(6) {
                thermal.stop()
                assertEquals(ThermalRisk.UNKNOWN, thermal.state.value.level)
                pass(10_000)
                thermal.start()
                assertEquals(full, thermal.limits())
                pass(10_000)
            }
        }
    }

    @Test
    fun `M3 passar pelo hospedeiro e pelo controle reduz uma vez so`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val base = GovernedHost()
            val host = thermal.guard(base)
            bench.emit(ThermalState.MODERATE)
            val once = host.policy.value
            assertEquals(614, once.memoryBudgetMb)
            assertEquals(8_000, once.operationTimeoutMs)
            assertEquals(once, once.restrict(thermal.control.adjust(once, ThermalState.MODERATE)))
            // Um nível pior que o já aplicado ainda reduz.
            assertTrue(thermal.control.adjust(once, ThermalState.CRITICAL).memoryBudgetMb < once.memoryBudgetMb)
        }
    }

    @Test
    fun `M4 o mesmo engine tem um so hospedeiro e o comando rapido nunca e recusado`() = runTest {
        controller(Bench(), NeuralProfile.C).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val base = GovernedHost()
            val first = thermal.guard(base)
            val second = thermal.guard(base)
            assertSame(first, second)
            assertSame(first, thermal.guard(first))
            val stop = java.util.concurrent.atomic.AtomicBoolean()
            val others = List(3) { thread { while (!stop.get()) (first.admit(WorkRequest("n", WorkPriority.USER_VISIBLE, 10, true)) as? Admission.Granted)?.close() } }
            val refused = (1..50_000).count {
                val admission = second.admit(WorkRequest("instant", WorkPriority.CRITICAL, 1))
                (admission as? Admission.Granted)?.close()
                admission is Admission.Refused
            }
            stop.set(true); others.forEach { it.join() }
            assertEquals(0, refused)
        }
    }

    @Test
    fun `M5 bloco que troca o cancelamento por outro erro ainda e interrupcao`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val work = async { thermal.heavy<Unit>(heavy("a"), 1_000) { try { awaitCancellation() } catch (_: CancellationException) { throw IOException("fechado") } } }
            testScheduler.runCurrent()
            bench.emit(ThermalState.CRITICAL)
            testScheduler.runCurrent()
            assertEquals(HeavyOutcome.Interrupted(ThermalRisk.CRITICAL), work.await())
        }
    }

    @Test
    fun `B1 trabalho ainda na fila e recusado e nao interrompido`() = runTest {
        val bench = Bench()
        controller(bench, NeuralProfile.M).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val holder = async { thermal.heavy<Unit>(heavy("a"), 1_000) { awaitCancellation() } }
            testScheduler.runCurrent()
            var ran = false
            val queued = async { thermal.heavy(heavy("b"), 60_000) { ran = true } }
            testScheduler.runCurrent()
            bench.emit(ThermalState.CRITICAL)
            testScheduler.runCurrent()
            assertTrue(holder.await() is HeavyOutcome.Interrupted)
            assertTrue(queued.await() is HeavyOutcome.Refused)
            assertFalse(ran)
        }
    }

    @Test
    fun `M6 suspensao se desfaz tambem com o controlador parado`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val host = thermal.guard(GovernedHost())
            testScheduler.runCurrent()
            thermal.stop()
            assertTrue(Backend.GPU in host.policy.value.backendPreference)
            thermal.suspendGpu(5_000)
            assertFalse(Backend.GPU in host.policy.value.backendPreference)
            pass(6_000)
            assertTrue(Backend.GPU in host.policy.value.backendPreference)
        }
    }

    @Test
    fun `M7 coletor imediato pode esperar outra thread que usa o controlador`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            var blocked = false
            var reacted = false
            val scope = CoroutineScope(Dispatchers.Unconfined)
            scope.launch {
                thermal.state.collect {
                    if (it.level != ThermalRisk.MODERATE || reacted) return@collect
                    reacted = true
                    val done = CountDownLatch(1)
                    thread { thermal.begin(ThermalActivity.LIGHT).close(); done.countDown() }
                    if (!done.await(5, TimeUnit.SECONDS)) blocked = true
                }
            }
            bench.emit(ThermalState.MODERATE)
            scope.cancel()
            assertTrue(reacted)
            assertFalse(blocked)
        }
    }

    @Test
    fun `M8 aviso atrasado encontra o nivel atual`() = runTest {
        val bench = Bench()
        controller(bench).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            bench.emit(ThermalState.EMERGENCY)
            // O que uma thread atrasada faria: avisar de novo, já com o nível lido no momento do aviso.
            thermal.emergency.onLevel { thermal.state.value.level }
            assertEquals(null, thermal.emergency.register("a") {})
        }
    }

    @Test
    fun `falha passageira sai das limitacoes quando o servico volta`() = runTest {
        val bench = Bench()
        var broken = true
        val platform = object : ThermalPlatform by bench {
            override fun status(): ThermalState = if (broken) throw IllegalStateException("fabricante") else bench.status()
        }
        controller(platform).use { thermal ->
            thermal.start()
            assertTrue(thermal.state.value.capabilities.limitations.any { "estado" in it })
            broken = false
            thermal.refresh()
            assertTrue(thermal.state.value.capabilities.limitations.none { "estado" in it })
        }
    }

    @Test
    fun `sessao de dicas acompanha a mudanca de nivel`() = runTest {
        val bench = Bench()
        val efficiency = ArrayList<Boolean>()
        val platform = object : ThermalPlatform by bench {
            override fun hints(threadIds: IntArray, targetNs: Long) = object : HintSession {
                override fun target(ns: Long) = Unit
                override fun report(actualNs: Long) = Unit
                override fun preferEfficiency(enabled: Boolean) { efficiency += enabled }
                override fun close() = Unit
            }
        }
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val session = thermal.cpu.hints(platform, intArrayOf(1), 1_000_000)
            assertNotNull(session)
            session!!.report(10)
            bench.emit(ThermalState.MODERATE)
            session.report(10); session.report(10)
            assertEquals(listOf(true), efficiency)
            // O pedido do aplicativo não é desfeito com o aparelho frio.
            bench.emit(ThermalState.NONE)
            advanceToFull(thermal)
            efficiency.clear()
            session.preferEfficiency(true)
            session.report(10); session.report(10)
            assertTrue(efficiency.none { !it })
        }
    }

    @Test
    fun `N2 sem ouvinte o nivel alto volta a ser conferido depois de uma falha`() = runTest {
        val bench = Bench(ThermalState.CRITICAL, margin = null)
        var broken = false
        val platform = object : ThermalPlatform by bench {
            override fun listen(listener: (ThermalState) -> Unit): AutoCloseable? = null
            override fun battery() = null
            override fun status(): ThermalState = if (broken) ThermalState.UNKNOWN else bench.status()
        }
        controller(platform).use { thermal ->
            thermal.start()
            assertEquals(ThermalRisk.CRITICAL, thermal.state.value.level)
            broken = true
            pass(120_000)
            assertEquals(ThermalRisk.CRITICAL, thermal.state.value.level)
            broken = false
            bench.emit(ThermalState.NONE)
            pass(600_000)
            // Sem ouvinte e em repouso, o normal vence e vira desconhecido; o crítico, porém, não fica preso.
            assertTrue("${thermal.state.value.level}", thermal.state.value.level.severity <= ThermalRisk.UNKNOWN.severity)
        }
    }

    @Test
    fun `controle nao usa root comando de sistema nem frequencia`() {
        val sources = listOf("../thermal-core/src/main", "../thermal/src/main").map { java.io.File(it) }
        val files = sources.flatMap { root -> root.walkTopDown().filter { it.isFile }.toList() }
        assertTrue(files.size > 20)
        val forbidden = Regex("""Runtime\.getRuntime\(\)\.exec|ProcessBuilder|"su"|/sys/|/proc/sys|scaling_(max|min)_freq|uses-permission|setAccessible|Class\.forName""")
        assertEquals(emptyList<String>(), files.filter { forbidden.containsMatchIn(it.readText()) }.map { it.name })
    }
}
