package com.elonext.poco.neural

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.scheduling.InferenceScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class SchedulerTest {
    private fun code(block: suspend () -> Unit): NeuralErrorCode? = runBlocking {
        try { block(); null } catch (e: NeuralException) { e.error.code }
    }

    @Test fun `concorrencia nunca passa do limite nem quando ele diminui`() = runBlocking(Dispatchers.Default) {
        var limit = 4
        val running = AtomicInteger(); val peak = AtomicInteger()
        InferenceScheduler(maxThreads = 3, queueCapacity = 100, limit = { limit }).use { s ->
            suspend fun burst() { peak.set(0); (1..30).map { async { s.submit(WorkPriority.BACKGROUND, 10_000) { peak.accumulateAndGet(running.incrementAndGet(), ::maxOf); Thread.sleep(3); running.decrementAndGet() } } }.awaitAll() }
            burst(); assertEquals(3, peak.get())
            limit = 1
            burst(); assertEquals(1, peak.get())
        }
    }

    @Test fun `prioridade maior sai antes e na mesma prioridade vale a ordem de chegada`() = runBlocking(Dispatchers.Default) {
        InferenceScheduler(maxThreads = 1).use { s ->
            val gate = CountDownLatch(1); val order = java.util.Collections.synchronizedList(mutableListOf<String>())
            val first = async { s.submit(WorkPriority.BACKGROUND, 10_000) { gate.await() } }
            await("primeiro em execução") { s.stats.running == 1 }
            val jobs = listOf("o" to WorkPriority.OPPORTUNISTIC, "b1" to WorkPriority.BACKGROUND, "b2" to WorkPriority.BACKGROUND, "u" to WorkPriority.USER_VISIBLE, "c" to WorkPriority.CRITICAL)
                .mapIndexed { i, (name, p) -> async { s.submit(p, 10_000) { order += name } }.also { await("na fila") { s.stats.queued == i + 1 } } }
            gate.countDown(); (jobs + first).awaitAll()
            assertEquals(listOf("c", "u", "b1", "b2", "o"), order)
        }
    }

    @Test fun `fila cheia recusa com erro tipado e volta a aceitar`() = runBlocking(Dispatchers.Default) {
        InferenceScheduler(maxThreads = 1, queueCapacity = 2).use { s ->
            val gate = CountDownLatch(1)
            val jobs = (1..3).map { i -> async { s.submit(WorkPriority.BACKGROUND, 10_000) { gate.await(); i } }.also { await("aceito") { s.stats.run { running + queued } == i } } }
            assertEquals(NeuralErrorCode.QUEUE_FULL, code { s.submit(WorkPriority.CRITICAL, 100) { } })
            gate.countDown()
            assertEquals(listOf(1, 2, 3), jobs.awaitAll())
            assertEquals(7, s.submit(WorkPriority.CRITICAL, 1_000) { 7 })
        }
    }

    @Test fun `tempo esgotado interrompe o trabalho e o seguinte funciona`() {
        InferenceScheduler(maxThreads = 1).use { s ->
            val stopped = CountDownLatch(1)
            assertEquals(NeuralErrorCode.TIMEOUT, code { s.submit(WorkPriority.CRITICAL, 50) { t -> while (!t.cancelled) Thread.sleep(1); stopped.countDown() } })
            stopped.await()
            assertEquals(5, runBlocking { s.submit(WorkPriority.CRITICAL, 1_000) { 5 } })
            assertEquals(0, s.stats.unresponsive)
        }
    }

    @Test fun `cancelamento do chamador interrompe em execucao e remove da fila`() = runBlocking(Dispatchers.Default) {
        InferenceScheduler(maxThreads = 1).use { s ->
            val seen = AtomicInteger()
            val running = launch { s.submit(WorkPriority.CRITICAL, 10_000) { t -> while (!t.cancelled) Thread.sleep(1); seen.incrementAndGet() } }
            await("em execução") { s.stats.running == 1 }
            val queued = launch { s.submit(WorkPriority.CRITICAL, 10_000) { seen.addAndGet(100) } }
            await("na fila") { s.stats.queued == 1 }
            queued.cancelAndJoin(); assertEquals(0, s.stats.queued)
            running.cancelAndJoin()
            await("terminou") { seen.get() == 1 && s.stats.running == 0 }
        }
    }

    @Test fun `trabalho que ignora o cancelamento nao bloqueia os outros nem multiplica threads`() {
        val release = CountDownLatch(1)
        val s = InferenceScheduler(maxThreads = 1, graceMs = 20)
        repeat(2) { assertEquals(NeuralErrorCode.TIMEOUT, code { s.submit(WorkPriority.CRITICAL, 30) { release.await() } }); await("substituída") { s.stats.unresponsive == it + 1 } }
        assertEquals(1, runBlocking { s.submit(WorkPriority.CRITICAL, 2_000) { 1 } })
        // Terceiro travado: o teto de threads presas foi atingido e nenhuma nova é criada.
        assertEquals(NeuralErrorCode.TIMEOUT, code { s.submit(WorkPriority.CRITICAL, 30) { release.await() } })
        Thread.sleep(60)
        assertEquals(2, s.stats.unresponsive); assertTrue(s.stats.threads <= 3)
        release.countDown()
        await("threads presas terminam") { s.stats.unresponsive == 0 && s.stats.running == 0 }
        assertEquals(2, runBlocking { s.submit(WorkPriority.CRITICAL, 2_000) { 2 } })
        s.close()
        await("nenhuma thread restante") { s.stats.threads == 0 }
    }

    @Test fun `threads terminam sozinhas quando nao ha trabalho e voltam depois`() {
        InferenceScheduler(maxThreads = 2, keepAliveMs = 30).use { s ->
            repeat(3) { round ->
                assertEquals(round, runBlocking { s.submit(WorkPriority.CRITICAL, 2_000) { round } })
                await("ociosas encerradas") { s.stats.threads == 0 }
            }
        }
    }

    @Test fun `falha do trabalho chega inteira e interrupcao do backend nao parece cancelamento do chamador`() {
        InferenceScheduler().use { s ->
            val e = runCatching { runBlocking { s.submit(WorkPriority.CRITICAL, 1_000) { error("quebrou") } } }.exceptionOrNull()
            assertTrue(e is IllegalStateException)
            assertEquals(NeuralErrorCode.BACKEND_FAILED, code { s.submit(WorkPriority.CRITICAL, 1_000) { throw CancellationException("runtime") } })
        }
    }

    @Test fun `encerrar cancela limpa a fila e recusa novos pedidos`() = runBlocking(Dispatchers.Default) {
        val s = InferenceScheduler(maxThreads = 1)
        val a = async { code { s.submit(WorkPriority.CRITICAL, 10_000) { t -> while (!t.cancelled) Thread.sleep(1); t.throwIfCancelled() } } }
        await("em execução") { s.stats.running == 1 }
        val b = async { code { s.submit(WorkPriority.CRITICAL, 10_000) { } } }
        await("na fila") { s.stats.queued == 1 }
        s.close()
        assertEquals(NeuralErrorCode.BACKEND_FAILED, a.await()); assertEquals(NeuralErrorCode.ENGINE_CLOSED, b.await())
        assertEquals(NeuralErrorCode.ENGINE_CLOSED, code { s.submit(WorkPriority.CRITICAL, 100) { } })
        assertEquals(0, s.stats.threads); assertFalse(s.stats.running > 0)
    }
}
