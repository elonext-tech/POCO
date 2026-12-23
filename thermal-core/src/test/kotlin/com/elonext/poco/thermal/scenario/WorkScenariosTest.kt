@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.scenario

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.ResourceGrant
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Cenários 4, 5 e 12 a 18: o que o nível faz com o trabalho e com o próprio serviço. */
class WorkScenariosTest {
    private val heavyModel = setOf(ThermalResource.CPU_HEAVY, ThermalResource.MODEL)
    private fun request(id: String, resources: Set<ThermalResource> = heavyModel, priority: WorkPriority = WorkPriority.USER_VISIBLE) = ResourceRequest(id, resources, priority)
    private fun Lab.busy() = controller.resources.inUse().values.sum()

    private fun cancelsHeavyWork(state: ThermalState, risk: ThermalRisk) = scenario {
        val calls = AtomicInteger()
        val task = assertNotNullAnd(controller.emergency.register("tarefa") { calls.incrementAndGet() })
        assertEquals(0, calls.get())
        heat(state)
        assertEquals(risk, level)
        assertEquals(1, calls.get())
        heat(state); advance(60_000)
        assertEquals("o cancelamento é pedido uma vez só", 1, calls.get())
        assertTrue("quem não parou continua contabilizado", "tarefa" in controller.emergency.running())
        assertTrue("tarefa" in controller.emergency.stuck())
        assertNull("nova tarefa pesada é recusada", controller.emergency.register("outra") {})
        task.close(); task.close()
        assertFalse("tarefa" in controller.emergency.running())
        assertFalse("tarefa" in controller.emergency.stuck())
        assertTrue(WorkPriority.CRITICAL in controller.limits().priorities)
        assertFalse(controller.limits().gpuAllowed)
    }

    private fun assertNotNullAnd(value: AutoCloseable?): AutoCloseable { assertNotNull(value); return value!! }

    @Test fun `cenario 04 - critico cancela a tarefa pesada uma vez e recusa novas`() = cancelsHeavyWork(ThermalState.CRITICAL, ThermalRisk.CRITICAL)
    @Test fun `cenario 05 - emergencia cancela a tarefa pesada uma vez e recusa novas`() = cancelsHeavyWork(ThermalState.EMERGENCY, ThermalRisk.EMERGENCY)
    @Test fun `cenario 05 - desligamento iminente e tratado como emergencia`() = cancelsHeavyWork(ThermalState.SHUTDOWN, ThermalRisk.EMERGENCY)

    @Test fun `cenario 12 - CPU sob carga perde threads e concorrencia e ganha pausas conforme o nivel`() = scenario {
        controller.begin(ThermalActivity.HEAVY).use {
            var threads = Int.MAX_VALUE
            var concurrency = Int.MAX_VALUE
            var pause = 0L
            val first = controller.cpu.threads(8)
            for ((state, _) in RISING) {
                heat(state)
                val nowThreads = controller.cpu.threads(8)
                val nowConcurrency = controller.cpu.concurrency(8)
                assertTrue(nowThreads in 1..minOf(8, threads))
                assertTrue(nowConcurrency in 1..minOf(8, concurrency))
                assertEquals("nunca dá mais do que o pedido", 1, controller.cpu.threads(1))
                val began = scheduler.currentTime
                controller.cpu.pause()
                val waited = scheduler.currentTime - began
                assertTrue("pausa caiu de $pause para $waited", waited >= pause)
                threads = nowThreads; concurrency = nowConcurrency; pause = waited
            }
            assertTrue("a carga precisa cair de verdade", threads < first)
            assertTrue("a pausa precisa existir no fim", pause > 0)
        }
    }

    @Test fun `cenario 13 - GPU indisponivel segue para a CPU em todos os niveis`() = scenario(NeuralProfile.M) {
        val proven = listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
        for ((state, _) in RISING) {
            heat(state)
            val allowed = controller.accelerators.allowed(proven, controller.limits())
            assertTrue("$allowed", proven.containsAll(allowed) && Backend.CPU_BASIC in allowed)
        }
    }

    @Test fun `cenario 13 - GPU sai no calor e a suspensao pedida se desfaz sozinha no prazo`() = scenario {
        val proven = listOf(Backend.GPU, Backend.CPU_BASIC)
        fun gpu() = Backend.GPU in controller.accelerators.allowed(proven, controller.limits())
        assertTrue(gpu())
        controller.accelerators.suspendGpu(30_000)
        assertFalse(gpu())
        assertTrue(controller.accelerators.gpuSuspendedMs() in 1..30_000)
        advance(30_001)
        assertTrue(gpu())
        assertEquals(0, controller.accelerators.gpuSuspendedMs())
        heat(ThermalState.CRITICAL)
        assertFalse(gpu())
        assertTrue(controller.resources.tryAcquire(request("gpu", setOf(ThermalResource.GPU))) is ResourceGrant.Refused)
        assertEquals(0, busy())
    }

    @Test fun `cenario 14 - NPU ausente ou suspensa cai para a CPU e nunca e acrescentada nem preferida`() = scenario {
        val without = listOf(Backend.GPU, Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
        assertEquals(without, controller.accelerators.allowed(without, controller.limits()))
        val with = listOf(Backend.CPU_OPTIMIZED, Backend.NPU_QUALCOMM, Backend.CPU_BASIC)
        val allowed = controller.accelerators.allowed(with, controller.limits())
        assertEquals("a ordem recebida é mantida", with.filter { it in allowed }, allowed)
        controller.accelerators.suspendNpu(60_000)
        assertEquals(listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC), controller.accelerators.allowed(with, controller.limits()))
        heat(ThermalState.EMERGENCY)
        val hot = controller.accelerators.allowed(listOf(Backend.NPU_MEDIATEK, Backend.CPU_BASIC), controller.limits())
        assertEquals(listOf(Backend.CPU_BASIC), hot)
    }

    @Test fun `cenario 15 - inferencia cancelada devolve o recurso uma unica vez`() = scenario { scope ->
        repeat(20) { round ->
            var entered = false
            val job = scope.launch { controller.resources.use<Unit>(request("inferencia-$round"), 1_000) { entered = true; awaitCancellation() } }
            settle()
            assertTrue(entered)
            assertTrue(busy() > 0)
            job.cancel(); settle()
            assertTrue(job.isCancelled)
            assertEquals(0, busy())
        }
    }

    @Test fun `cenario 15 - erro na inferencia e fechamento repetido tambem devolvem o recurso`() = scenario {
        val failure = runCatching { controller.resources.use<Unit>(request("erro"), 1_000) { error("falha do motor") } }
        assertEquals("falha do motor", failure.exceptionOrNull()?.message)
        assertEquals(0, busy())
        val first = controller.resources.tryAcquire(request("a")) as ResourceGrant.Lease
        first.close(); first.close()
        assertEquals(0, busy())
        val again = controller.resources.tryAcquire(request("b")) as ResourceGrant.Lease
        first.close()
        assertTrue("fechar o antigo não solta o novo", busy() > 0)
        again.close()
        assertEquals(0, busy())
    }

    @Test fun `cenario 15 - quem cancela esperando na fila nao deixa vaga presa`() = scenario { scope ->
        val held = generateSequence(0) { it + 1 }.map { controller.resources.tryAcquire(request("dono-$it")) }.takeWhile { it is ResourceGrant.Lease }.take(64).toList()
        assertTrue(held.size in 1..63)
        val waiting = scope.launch { controller.resources.acquire(request("fila"), 60_000) }
        settle()
        waiting.cancel(); settle()
        held.forEach { (it as ResourceGrant.Lease).close() }
        settle()
        assertEquals(0, busy())
    }

    @Test fun `cenario 16 - muitas threads reais nunca passam do limite nem travam`() {
        val platform = FakeThermalPlatform()
        ThermalController(platform, ThermalProfile.of(HARDWARE.getValue(NeuralProfile.F)), EngineClock.System, Dispatchers.Default).use { controller ->
            controller.start()
            assertEquals(ThermalRisk.NORMAL, controller.state.value.level)
            val limits = controller.limits()
            val inside = AtomicInteger(); val heavy = AtomicInteger(); val maxInside = AtomicInteger(); val maxHeavy = AtomicInteger(); val done = AtomicInteger()
            runBlocking(Dispatchers.Default) {
                withTimeout(60_000) {
                    List(48) { worker ->
                        launch {
                            repeat(100) { step ->
                                val resources = if ((worker + step) % 2 == 0) heavyModel else setOf(ThermalResource.AGENT, ThermalResource.CAMERA)
                                controller.resources.use(request("$worker-$step", resources), 20) {
                                    maxInside.accumulateAndGet(inside.incrementAndGet(), ::maxOf)
                                    val isHeavy = ThermalResource.CPU_HEAVY in resources
                                    if (isHeavy) maxHeavy.accumulateAndGet(heavy.incrementAndGet(), ::maxOf)
                                    yield()
                                    done.incrementAndGet()
                                    if (isHeavy) heavy.decrementAndGet()
                                    inside.decrementAndGet()
                                }
                            }
                        }
                    }.joinAll()
                }
            }
            assertTrue("nada executou", done.get() > 0)
            assertTrue("${maxInside.get()} de ${limits.maxConcurrency}", maxInside.get() <= limits.maxConcurrency)
            assertTrue("${maxHeavy.get()} de ${limits.maxHeavy}", maxHeavy.get() <= limits.maxHeavy)
            assertEquals(0, controller.resources.inUse().values.sum())
        }
    }

    @Test fun `cenario 16 - niveis mudando durante a disputa nao travam nem vazam recurso ou ouvinte`() {
        val platform = FakeThermalPlatform()
        val controller = ThermalController(platform, ThermalProfile.of(HARDWARE.getValue(NeuralProfile.F)), EngineClock.System, Dispatchers.Default)
        controller.use {
            controller.start()
            val original = FakeEngineHost()
            val host = controller.guard(original)
            runBlocking(Dispatchers.Default) {
                withTimeout(60_000) {
                    val work = List(24) { worker ->
                        launch {
                            repeat(100) { step ->
                                controller.resources.use(request("$worker-$step"), 5) { yield() }
                                (host.admit(WorkRequest("$worker-$step", WorkPriority.USER_VISIBLE, 1, heavy = true)) as? Admission.Granted)?.close()
                                controller.refresh()
                                controller.begin(ThermalActivity.HEAVY).close()
                            }
                        }
                    }
                    val changes = launch { repeat(300) { platform.emit(RISING[it % RISING.size].first); yield() } }
                    val restarts = launch { repeat(50) { controller.stop(); controller.start(); yield() } }
                    (work + changes + restarts).joinAll()
                }
            }
            assertEquals(0, controller.resources.inUse().values.sum())
            assertEquals(1, platform.listeners)
            val slots = List(4) { original.admit(WorkRequest("fim-$it", WorkPriority.CRITICAL, 128)) }
            assertTrue("a admissão do anfitrião vazou: $slots", slots.all { it is Admission.Granted })
        }
        assertEquals(0, platform.listeners)
    }

    @Test fun `cenario 17 - servico encerrado nao deixa ouvinte nem tarefa nem consulta`() = scenario {
        controller.begin(ThermalActivity.HEAVY)
        heat(ThermalState.CRITICAL, 1.2f)
        var ran = false
        controller.background.submit("adiado", heavy = true) { ran = true }
        advance(30_000)
        close()
        assertEquals(0, platform.listeners)
        assertTrue("sobrou corrotina", parent.children.none { it.isActive })
        assertFalse(snapshot.running)
        val queries = platform.queries
        val last = snapshot
        platform.emitLate(ThermalState.EMERGENCY)
        runCatching { controller.refresh() }
        advance(3_600_000)
        assertEquals(queries, platform.queries)
        assertEquals("aviso atrasado não muda um serviço fechado", last, snapshot)
        assertFalse(ran)
        runCatching { controller.start() }
        settle()
        assertEquals("fechar é definitivo", 0, platform.listeners)
        close()
    }

    @Test fun `cenario 17 - parar tambem encerra ouvinte e consultas`() = scenario {
        controller.begin(ThermalActivity.HEAVY)
        advance(30_000)
        controller.stop(); controller.stop(); settle()
        assertEquals(0, platform.listeners)
        assertFalse(snapshot.running)
        val queries = platform.queries
        advance(3_600_000)
        assertEquals(queries, platform.queries)
    }

    @Test fun `cenario 18 - reiniciar volta a ouvir sem duplicar o ouvinte`() = scenario {
        controller.start(); settle()
        assertEquals("start repetido", 1, platform.listeners)
        repeat(20) {
            controller.stop(); settle()
            assertEquals(0, platform.listeners)
            controller.start(); settle()
            assertEquals(1, platform.listeners)
        }
        assertEquals(1, platform.maxListeners)
        assertTrue(snapshot.running)
        controller.stop(); settle()
        platform.silently(ThermalState.CRITICAL)
        controller.start(); settle()
        assertEquals("o calor surgido na parada é visto ao voltar", ThermalRisk.CRITICAL, level)
        heat(ThermalState.EMERGENCY)
        assertEquals(ThermalRisk.EMERGENCY, level)
    }
}
