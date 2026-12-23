@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.MB
import com.elonext.poco.memory.SchedulerClock
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class AllocationCoordinatorTest {
    private var now = limits()

    private fun limits(budgetMb: Long = 100, freeMb: Long? = null, heavy: Int = 1, tasks: Set<TaskClass> = TaskClass.entries.toSet()) =
        MemoryLimits(MemoryLevel.NORMAL, budgetMb * MB, freeMb?.times(MB), minOf(budgetMb, 10) * MB, heavy, tasks, 60_000, 100)

    private fun TestScope.coordinator(maxQueue: Int = 32) = AllocationCoordinator({ now }, SchedulerClock(testScheduler), maxQueue)

    private fun ask(mb: Long, task: TaskClass = TaskClass.CONVERSATION, kind: MemoryKind = MemoryKind.TENSOR, owner: String = "a") = MemoryRequest(owner, mb * MB, task, kind)

    private fun reason(grant: MemoryGrant) = (grant as MemoryGrant.Refused).reason

    @Test
    fun `reserva desconta, encolhe e devolve uma vez so`() = runTest {
        val c = coordinator()
        val lease = c.tryReserve(ask(60)) as MemoryGrant.Lease
        assertEquals(RefusalReason.OVER_BUDGET, reason(c.tryReserve(ask(50))))
        lease.shrink(20 * MB)
        assertEquals(20 * MB, c.heldBytes)
        val other = c.tryReserve(ask(50)) as MemoryGrant.Lease
        lease.close(); lease.close()
        assertEquals(50 * MB, c.heldBytes)
        other.close()
        assertEquals(0L, c.heldBytes)
        assertTrue(c.held().isEmpty())
    }

    @Test
    fun `numero gigante nao estoura a conta`() = runTest {
        val c = coordinator()
        c.tryReserve(ask(60))
        assertEquals(RefusalReason.OVER_BUDGET, reason(c.tryReserve(MemoryRequest("x", Long.MAX_VALUE, TaskClass.CONVERSATION, MemoryKind.TENSOR))))
        assertEquals(60 * MB, c.heldBytes)
    }

    @Test
    fun `memoria livre do aparelho limita e a alocacao ja vista nao conta duas vezes`() = runTest {
        now = limits(budgetMb = 1_000, freeMb = 100)
        var sampledAt = -1L
        val c = AllocationCoordinator({ now }, SchedulerClock(testScheduler), 32, { sampledAt }, { 30 * MB })
        val first = c.tryReserve(ask(80)) as MemoryGrant.Lease
        assertEquals(RefusalReason.NO_FREE_MEMORY, reason(c.tryReserve(ask(30))))
        first.commit()
        assertEquals("ainda não apareceu na leitura", RefusalReason.NO_FREE_MEMORY, reason(c.tryReserve(ask(30))))
        advanceTimeBy(10)
        sampledAt = testScheduler.currentTime * 1_000_000
        now = limits(budgetMb = 1_000, freeMb = 40)
        assertTrue(c.tryReserve(ask(30)) is MemoryGrant.Lease)
        assertEquals("heap Java tem limite próprio", RefusalReason.NO_FREE_MEMORY, reason(c.tryReserve(ask(31, kind = MemoryKind.JAVA_HEAP))))
    }

    @Test
    fun `comando local sempre passa e uma rajada nao vira brecha`() = runTest {
        now = limits(budgetMb = 0, freeMb = 0, heavy = 0, tasks = setOf(TaskClass.LOCAL_COMMAND))
        val c = coordinator()
        val quick = List(8) { c.tryReserve(ask(4, TaskClass.LOCAL_COMMAND)) }
        assertTrue(quick.all { it is MemoryGrant.Lease })
        assertEquals(0L, c.heldBytes)
        assertEquals(RefusalReason.OVER_BUDGET, reason(c.tryReserve(ask(4, TaskClass.LOCAL_COMMAND))))
        assertEquals(RefusalReason.OVER_BUDGET, reason(c.tryReserve(ask(5, TaskClass.LOCAL_COMMAND))))
        assertEquals(RefusalReason.TASK_SUSPENDED, reason(c.tryReserve(ask(1))))
    }

    @Test
    fun `modelos pesados respeitam o limite do nivel`() = runTest {
        val c = coordinator()
        val model = c.tryReserve(ask(10, kind = MemoryKind.MODEL)) as MemoryGrant.Lease
        assertEquals(RefusalReason.LEVEL, reason(c.tryReserve(ask(10, kind = MemoryKind.MODEL))))
        assertTrue("voz essencial não é pesada", c.tryReserve(ask(10, TaskClass.VOICE, MemoryKind.MODEL)) is MemoryGrant.Lease)
        model.close()
        assertTrue(c.tryReserve(ask(10, kind = MemoryKind.MODEL)) is MemoryGrant.Lease)
    }

    @Test
    fun `fila atende por classe e chegada, tem teto e prazo`() = runTest {
        val c = coordinator(maxQueue = 3)
        val all = c.tryReserve(ask(100)) as MemoryGrant.Lease
        val order = mutableListOf<String>()
        val jobs = listOf("fundo" to TaskClass.BACKGROUND, "conversa1" to TaskClass.CONVERSATION, "conversa2" to TaskClass.CONVERSATION).map { (name, task) ->
            async { (c.reserve(ask(60, task, owner = name), 10_000) as MemoryGrant.Lease).also { order += name } }.also { runCurrent() }
        }
        assertEquals(3, c.queued)
        assertEquals(RefusalReason.QUEUE_FULL, reason(c.reserve(ask(60, TaskClass.BACKGROUND), 10_000)))
        all.close(); jobs[1].await().close(); jobs[2].await().close(); jobs[0].await().close()
        assertEquals(listOf("conversa1", "conversa2", "fundo"), order)

        val again = c.tryReserve(ask(100)) as MemoryGrant.Lease
        assertEquals(RefusalReason.TIMEOUT, reason(c.reserve(ask(60), 500)))
        assertEquals(0, c.queued)
        again.close()
        assertEquals(0L, c.heldBytes)
    }

    @Test
    fun `fila cheia de tarefas de fundo nao barra a voz`() = runTest {
        val c = coordinator(maxQueue = 3)
        val all = c.tryReserve(ask(100)) as MemoryGrant.Lease
        val background = List(3) { async { c.reserve(ask(60, TaskClass.BACKGROUND), 10_000) }.also { runCurrent() } }
        val voice = async { c.reserve(ask(60, TaskClass.VOICE), 10_000) }
        runCurrent()
        assertEquals("sai só o último a chegar", RefusalReason.QUEUE_FULL, reason(background[2].await()))
        assertEquals(3, c.queued)
        all.close()
        (voice.await() as MemoryGrant.Lease).close()
        background.take(2).forEach { (it.await() as MemoryGrant.Lease).close() }
        assertEquals(0L, c.heldBytes)
        assertEquals(0, c.queued)
    }

    @Test
    fun `cancelar a espera nao deixa reserva nem lugar na fila`() = runTest {
        val c = coordinator()
        val all = c.tryReserve(ask(100)) as MemoryGrant.Lease
        val waiting = async { c.reserve(ask(60), 10_000) }
        runCurrent()
        // Concedida e cancelada no mesmo instante, antes de quem pediu retomar.
        all.close()
        assertEquals(60 * MB, c.heldBytes)
        waiting.cancelAndJoin()
        assertEquals(0L, c.heldBytes)
        assertEquals(0, c.queued)
    }

    @Test
    fun `pedido grande nao trava os pequenos nem passa fome`() = runTest {
        val c = coordinator()
        val base = c.tryReserve(ask(50)) as MemoryGrant.Lease
        val big = async { c.reserve(ask(90), 60_000) }
        runCurrent()
        var passed = 0
        while (true) { (c.tryReserve(ask(10)) as? MemoryGrant.Lease ?: break).close(); passed++ }
        assertEquals("ultrapassagens limitadas", 8, passed)
        base.close()
        assertTrue(big.await() is MemoryGrant.Lease)
    }

    @Test
    fun `fechar recusa quem espera e conserva o que esta em uso`() = runTest {
        val c = coordinator()
        val held = c.tryReserve(ask(100)) as MemoryGrant.Lease
        val waiting = async { c.reserve(ask(60), 10_000) }
        runCurrent()
        c.close()
        assertEquals(RefusalReason.CLOSED, reason(waiting.await()))
        assertEquals(RefusalReason.CLOSED, reason(c.tryReserve(ask(1))))
        assertEquals(100 * MB, c.heldBytes)
        held.close()
        assertEquals(0L, c.heldBytes)
    }

    @Test
    fun `corrida entre threads nunca passa do orcamento`() {
        val c = AllocationCoordinator({ now }, EngineClock.System)
        val most = AtomicLong()
        val using = AtomicLong()
        val gate = CountDownLatch(1)
        List(8) { n ->
            thread {
                gate.await()
                repeat(2_000) {
                    (c.tryReserve(ask(20L + n)) as? MemoryGrant.Lease)?.let { lease ->
                        val total = using.addAndGet(lease.bytes)
                        most.accumulateAndGet(total, ::maxOf)
                        using.addAndGet(-lease.bytes)
                        lease.close()
                    }
                }
            }
        }.also { gate.countDown() }.forEach(Thread::join)
        assertTrue("pico de ${most.get()}", most.get() in 1..100 * MB)
        assertEquals(0L, c.heldBytes)
    }
}
