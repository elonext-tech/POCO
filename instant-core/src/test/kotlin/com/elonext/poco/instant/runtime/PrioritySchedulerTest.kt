package com.elonext.poco.instant.runtime

import com.elonext.poco.core.policy.WorkPriority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PrioritySchedulerTest {
    @Test
    fun `prioridade maior passa a frente e a fila tem fim`() = runTest {
        val scheduler = PriorityScheduler({ 1 }, { 2 })
        val gate = CompletableDeferred<Unit>()
        val order = ArrayList<String>()
        val first = async { scheduler.run(WorkPriority.USER_VISIBLE) { gate.await(); order += "primeiro" } }
        runCurrent()
        val low = async { scheduler.run(WorkPriority.BACKGROUND) { order += "fundo" } }
        runCurrent()
        val high = async { scheduler.run(WorkPriority.CRITICAL) { order += "urgente" } }
        runCurrent()
        assertEquals(Scheduled.QueueFull, scheduler.run(WorkPriority.CRITICAL) { order += "excedente" })
        gate.complete(Unit)
        awaitAll(first, low, high)
        assertEquals(listOf("primeiro", "urgente", "fundo"), order)
        assertEquals(0, scheduler.active)
    }

    @Test
    fun `cancelar atinge quem roda e quem espera`() = runTest {
        val scheduler = PriorityScheduler({ 1 }, { 4 })
        val never = CompletableDeferred<Unit>()
        val jobs = List(3) { async { scheduler.run(WorkPriority.USER_VISIBLE) { never.await() } } }
        runCurrent()
        assertEquals(3, scheduler.cancelAll())
        assertTrue(jobs.awaitAll().all { it == Scheduled.Interrupted })
        assertEquals(0, scheduler.active)
        assertEquals(Scheduled.Completed(7), scheduler.run(WorkPriority.USER_VISIBLE) { 7 })
    }

    @Test
    fun `cancelar quem espera nao prende a fila`() = runTest {
        val scheduler = PriorityScheduler({ 1 }, { 4 })
        val gate = CompletableDeferred<Unit>()
        val running = async { scheduler.run(WorkPriority.USER_VISIBLE) { gate.await() } }
        runCurrent()
        val waiting = async { scheduler.run(WorkPriority.USER_VISIBLE) { 1 } }
        runCurrent()
        waiting.cancel()
        val last = async { scheduler.run(WorkPriority.USER_VISIBLE) { 2 } }
        gate.complete(Unit)
        assertEquals(Scheduled.Completed(2), last.await())
        running.await()
        assertEquals(0, scheduler.active)
    }

    @Test
    fun `nunca passa do limite sob concorrencia real`() = runBlocking {
        val scheduler = PriorityScheduler({ 2 }, { 1_000 })
        val now = AtomicInteger()
        val peak = AtomicInteger()
        withContext(Dispatchers.Default) {
            List(500) { async { scheduler.run(WorkPriority.USER_VISIBLE) { peak.accumulateAndGet(now.incrementAndGet(), ::maxOf); kotlinx.coroutines.yield(); now.decrementAndGet() } } }.awaitAll()
        }
        assertTrue("pico ${peak.get()}", peak.get() in 1..2)
        assertEquals(0, scheduler.active)
    }
}
