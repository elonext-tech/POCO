@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.resource

import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.model.FakeBroker
import com.elonext.poco.memory.model.TestClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

class NativeResourcesTest {
    private val clock = TestClock()
    private val broker = FakeBroker()
    private val natives = NativeResources(broker, 4, clock)
    private var created = 0
    private val destroyed = ArrayList<Int>()

    private suspend fun open(owner: String = "o", bytes: Long = 10, create: () -> Int = { ++created }) =
        natives.open(owner, bytes, TaskClass.VOICE, create) { destroyed += it }

    private suspend inline fun <reified E : Throwable> throws(crossinline block: suspend () -> Unit): E {
        try {
            block()
        } catch (e: Throwable) {
            if (e is E) return e
            throw e
        }
        fail("esperava ${E::class.simpleName}")
        error("inalcançável")
    }

    @Test fun `libera exatamente uma vez`() = runTest {
        val h = open()
        assertEquals(1, h.use { it })
        repeat(3) { h.close() }
        natives.close()
        assertEquals(listOf(1), destroyed)
        broker.assertSettled()
        throws<IllegalStateException> { h.use { } }
        throws<IllegalStateException> { open() }
    }

    @Test fun `fechar durante o uso espera o ultimo uso`() = runTest {
        val h = open()
        h.use {
            h.use { h.close() }
            assertTrue(destroyed.isEmpty())
            assertThrows(IllegalStateException::class.java) { h.use { } }
            assertEquals(10L, broker.held)
        }
        assertEquals(listOf(1), destroyed)
        broker.assertSettled()
        val g = open()
        throws<IllegalArgumentException> { g.use { g.close(); throw IllegalArgumentException() } }
        assertEquals("exceção no uso também libera", listOf(1, 2), destroyed)
    }

    @Test fun `falha ao criar devolve a reserva`() = runTest {
        throws<UnsatisfiedLinkError> { open { throw UnsatisfiedLinkError() } }
        broker.assertSettled()
        assertTrue(natives.leaks().isEmpty())
        broker.refusal = RefusalReason.LEVEL
        assertEquals(RefusalReason.LEVEL, throws<MemoryRefusedException> { open() }.grant.reason)
        assertEquals(0, created)
    }

    @Test fun `falha ao destruir e registrada sem repetir`() = runTest {
        var calls = 0
        val h = natives.open("ruim", 5, TaskClass.VOICE, { 1 }) { calls++; error("x") }
        h.close()
        h.close()
        natives.close()
        assertEquals(1, calls)
        assertEquals(listOf(DestroyFailure("ruim", 5, "IllegalStateException")), natives.failures)
        broker.assertSettled()
    }

    @Test fun `cancelamento na fila entre a concessao e a criacao e durante a criacao`() = runTest {
        broker.queue = CompletableDeferred()
        val waiting = launch { open() }
        runCurrent()
        waiting.cancelAndJoin()
        broker.queue = null

        val granted = launch(start = CoroutineStart.LAZY) { open() }
        broker.onGranted = { granted.cancel() }
        granted.start()
        granted.join()
        assertEquals("não chegou a criar", 0, created)
        broker.onGranted = {}

        var returned = false
        launch {
            val self = coroutineContext.job
            open { self.cancel(); 9 }
            returned = true
        }.join()
        assertFalse(returned)
        assertEquals(listOf(9), destroyed)
        broker.assertSettled()
    }

    @Test fun `encerrar durante a abertura destroi o que nascer`() = runTest {
        throws<IllegalStateException> { open { natives.close(); 5 } }
        assertEquals(listOf(5), destroyed)
        broker.assertSettled()
    }

    @Test fun `quantidade tem teto e esquecidos aparecem com dono tamanho e idade`() = runTest {
        open("a", 1)
        clock.advanceMs(500)
        val b = open("b", 2)
        clock.advanceMs(10)
        b.use { assertEquals(listOf(LeakReport("a", 1, 510, false), LeakReport("b", 2, 10, true)), natives.leaks()) }
        assertEquals(listOf("a"), natives.leaks(100).map { it.owner })
        open(); open()
        assertEquals(RefusalReason.QUEUE_FULL, throws<MemoryRefusedException> { open() }.grant.reason)
        natives.close()
        assertTrue(natives.leaks().isEmpty())
        broker.assertSettled()
    }

    @Test fun `trocar libera o anterior antes de reservar o novo`() = runTest {
        broker.budget = 10
        val slot = NativeSlot<Int>(natives)
        slot.replace("cpu", 10, TaskClass.VOICE, { 1 }) { destroyed += it }
        slot.replace("gpu", 10, TaskClass.VOICE, { 2 }) { destroyed += it }
        assertEquals(listOf(1), destroyed)
        assertEquals("gpu", slot.handle!!.owner)
        assertEquals(10L, broker.held)
        throws<IllegalStateException> { slot.replace("ruim", 10, TaskClass.VOICE, { error("x") }) { } }
        assertNull(slot.handle)
        broker.assertSettled()
        broker.queue = CompletableDeferred()
        val late = async { runCatching { slot.replace("npu", 10, TaskClass.VOICE, { 3 }) { destroyed += it } } }
        runCurrent()
        slot.close()
        broker.queue!!.complete(Unit)
        assertTrue(late.await().isFailure)
        assertEquals(listOf(1, 2, 3), destroyed)
        broker.assertSettled()
    }

    @Test fun `estresse de uso e fechamento concorrentes`() {
        class Real { val alive = AtomicInteger(1) }
        val broken = AtomicInteger()
        val random = Random(42)
        repeat(1_500) {
            val h = runBlocking {
                natives.open("r", 1, TaskClass.VOICE, { Real() }) { if (it.alive.decrementAndGet() != 0) broken.incrementAndGet() }
            }
            val go = CountDownLatch(1)
            val closers = random.nextInt(1, 3)
            val threads = List(4) { t ->
                thread {
                    go.await()
                    if (t < closers) h.close()
                    else repeat(10) { try { h.use { r -> if (r.alive.get() != 1) broken.incrementAndGet() } } catch (_: IllegalStateException) {} }
                }
            }
            go.countDown()
            threads.forEach { t -> t.join(TimeUnit.SECONDS.toMillis(20)); if (t.isAlive) broken.incrementAndGet() }
        }
        assertEquals(0, broken.get())
        assertTrue(natives.leaks().isEmpty())
        broker.assertSettled()
    }
}
