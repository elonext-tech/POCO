@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.ResourceGrant
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalResource.AGENT
import com.elonext.poco.thermal.contracts.ThermalResource.CAMERA
import com.elonext.poco.thermal.contracts.ThermalResource.CPU_HEAVY
import com.elonext.poco.thermal.contracts.ThermalResource.GPU
import com.elonext.poco.thermal.contracts.ThermalResource.MODEL
import com.elonext.poco.thermal.contracts.ThermalResource.NPU
import com.elonext.poco.thermal.contracts.ThermalRisk
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ResourceCoordinatorTest {
    @Volatile private var level = ThermalRisk.NORMAL
    private val coordinator = ResourceCoordinator { ThermalProfile.of(NeuralProfile.F).limits(level) }

    private fun request(vararg resources: ThermalResource, priority: WorkPriority = WorkPriority.USER_VISIBLE) =
        ResourceRequest(resources.joinToString("+"), resources.toSet(), priority)
    private fun lease(grant: ResourceGrant) = grant as? ResourceGrant.Lease ?: throw AssertionError("$grant")
    private fun refused(grant: ResourceGrant) = assertTrue("$grant", grant is ResourceGrant.Refused)
    private fun change(risk: ThermalRisk) { level = risk; coordinator.limitsChanged() }

    @Test fun `concede tudo ou nada e fechar duas vezes devolve uma`() {
        val model = lease(coordinator.tryAcquire(request(MODEL)))
        refused(coordinator.tryAcquire(request(CAMERA, MODEL)))
        assertEquals(mapOf(MODEL to 1), coordinator.inUse())
        model.close()
        val second = lease(coordinator.tryAcquire(request(MODEL)))
        model.close()
        assertEquals(mapOf(MODEL to 1), coordinator.inUse())
        second.close()
        assertTrue(coordinator.inUse().isEmpty())
    }

    @Test fun `combinacoes so em nivel baixo`() {
        for (resources in listOf(arrayOf(GPU, NPU), arrayOf(CAMERA, GPU, MODEL))) {
            for (risk in ThermalRisk.entries) {
                change(risk)
                val grant = coordinator.tryAcquire(request(*resources))
                if (risk.severity <= 1) lease(grant).close() else refused(grant)
            }
        }
    }

    @Test fun `combinacao formada por pedidos separados tambem e barrada`() {
        change(ThermalRisk.MODERATE)
        val gpu = lease(coordinator.tryAcquire(request(GPU, MODEL)))
        refused(coordinator.tryAcquire(request(CAMERA)))
        lease(coordinator.tryAcquire(request(CAMERA, priority = WorkPriority.CRITICAL))).close()
        gpu.close()
        lease(coordinator.tryAcquire(request(CAMERA))).close()
    }

    @Test fun `CRITICAL leve passa com tudo ocupado e em emergencia`() {
        val heavy = List(3) { listOf(MODEL, GPU, CPU_HEAVY)[it] }.map { lease(coordinator.tryAcquire(request(it))) }
        val agents = List(8) { lease(coordinator.tryAcquire(request(AGENT))) }
        refused(coordinator.tryAcquire(request(AGENT)))
        change(ThermalRisk.EMERGENCY)
        lease(coordinator.tryAcquire(request(AGENT, priority = WorkPriority.CRITICAL))).close()
        refused(coordinator.tryAcquire(request(MODEL, priority = WorkPriority.CRITICAL)))
        (heavy + agents).forEach { it.close() }
        assertTrue(coordinator.inUse().isEmpty())
    }

    @Test fun `reduzir o limite mantem quem ja tem e barra novos`() {
        val held = listOf(CPU_HEAVY, CPU_HEAVY).map { lease(coordinator.tryAcquire(request(it))) }
        change(ThermalRisk.CRITICAL)
        assertEquals(mapOf(CPU_HEAVY to 2), coordinator.inUse())
        change(ThermalRisk.MODERATE)
        held[0].close()
        refused(coordinator.tryAcquire(request(CPU_HEAVY)))
        held[1].close()
        lease(coordinator.tryAcquire(request(CPU_HEAVY))).close()
    }

    @Test fun `espera por prioridade e chegada`() = runTest {
        val first = lease(coordinator.tryAcquire(request(MODEL)))
        val order = mutableListOf<String>()
        for ((name, priority) in listOf("fundo" to WorkPriority.BACKGROUND, "a" to WorkPriority.USER_VISIBLE, "b" to WorkPriority.USER_VISIBLE)) {
            launch { coordinator.use(request(MODEL, priority = priority), 1_000) { order += name } }
            runCurrent()
        }
        first.close()
        refused(coordinator.tryAcquire(request(MODEL)))
        runCurrent()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "fundo"), order)
        assertTrue(coordinator.inUse().isEmpty())
    }

    @Test fun `pedido impedido pelo nivel nao segura a fila`() = runTest {
        change(ThermalRisk.ELEVATED)
        val gpu = async { coordinator.acquire(request(GPU), 10_000) }
        runCurrent()
        lease(coordinator.tryAcquire(request(MODEL))).close()
        change(ThermalRisk.NORMAL)
        lease(gpu.await()).close()
        assertEquals(0L, currentTime)
    }

    @Test fun `prazo esgotado recusa e sai da fila`() = runTest {
        val held = lease(coordinator.tryAcquire(request(MODEL)))
        val out = coordinator.acquire(request(MODEL), 500)
        assertTrue((out as ResourceGrant.Refused).reason.startsWith("Tempo de espera esgotado"))
        assertEquals(500L, currentTime)
        refused(coordinator.acquire(request(MODEL), 0))
        held.close()
        assertTrue(coordinator.inUse().isEmpty())
        lease(coordinator.tryAcquire(request(MODEL))).close()
    }

    @Test fun `erro e cancelamento devolvem o recurso`() = runTest {
        try {
            coordinator.use<Unit>(request(GPU), 0) { throw IllegalStateException("falhou") }
            fail()
        } catch (_: IllegalStateException) { }
        assertTrue(coordinator.inUse().isEmpty())
        val job = launch { coordinator.use(request(GPU), 0) { awaitCancellation() } }
        runCurrent()
        assertEquals(mapOf(GPU to 1), coordinator.inUse())
        assertNull(coordinator.use(request(GPU), 0) { 1 })
        job.cancelAndJoin()
        assertTrue(coordinator.inUse().isEmpty())
    }

    @Test fun `cancelar no instante da concessao nao perde o recurso`() = runTest {
        val held = lease(coordinator.tryAcquire(request(MODEL)))
        var received = false
        val waiter = launch { coordinator.acquire(request(MODEL), 1_000); received = true }
        runCurrent()
        held.close()
        assertEquals(mapOf(MODEL to 1), coordinator.inUse())
        waiter.cancel(CancellationException("desistiu"))
        runCurrent()
        assertTrue(!received)
        assertTrue(coordinator.inUse().isEmpty())
    }

    @Test fun `quem desiste libera a vez de quem estava atras`() = runTest {
        val held = lease(coordinator.tryAcquire(request(GPU)))
        val both = launch { coordinator.acquire(request(GPU, MODEL), 1_000) }
        runCurrent()
        val model = async { coordinator.acquire(request(MODEL), 1_000) }
        runCurrent()
        both.cancel()
        runCurrent()
        lease(model.await()).close()
        held.close()
        assertEquals(0L, currentTime)
    }

    @Test fun `carga concorrente respeita limites e termina`() = runBlocking {
        val inside = ThermalResource.entries.associateWith { AtomicInteger() }
        val done = AtomicInteger()
        coroutineScope {
            List(300) { i ->
                async(Dispatchers.Default) {
                    val random = Random(i)
                    val wanted = ThermalResource.entries.shuffled(random).take(random.nextInt(1, 4)).toSet()
                    val result = coordinator.use(ResourceRequest("$i", wanted, WorkPriority.entries.random(random)), 60_000) {
                        for (r in wanted) {
                            val now = inside.getValue(r).incrementAndGet()
                            if (r == MODEL || r == GPU || r == NPU || r == CAMERA) check(now == 1) { "$r $now" }
                            if (r == CPU_HEAVY) check(now <= 3)
                        }
                        repeat(3) { yield() }
                        wanted.forEach { inside.getValue(it).decrementAndGet() }
                    }
                    if (result != null) done.incrementAndGet()
                }
            }.awaitAll()
        }
        assertEquals(300, done.get())
        assertTrue(coordinator.inUse().isEmpty())
    }
}
