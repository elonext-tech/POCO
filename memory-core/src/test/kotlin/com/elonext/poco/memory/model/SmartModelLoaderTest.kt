@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.model

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class SmartModelLoaderTest {
    private class Model(val id: String, private val onClose: () -> Unit = {}) : AutoCloseable {
        val closes = AtomicInteger()
        override fun close() { closes.incrementAndGet(); onClose() }
    }

    private val clock = TestClock()
    private val broker = FakeBroker()
    private val made = ArrayList<Model>()
    private val registry = ModelRegistry(listOf(entry("a", 10 * MB, peak = 30 * MB), entry("b", 10 * MB), entry("top", dependencies = listOf("a"))))
    private var beforeOpen: suspend (ModelEntry) -> Unit = {}
    private val loader = SmartModelLoader(registry, broker, clock, 1_000) { e -> beforeOpen(e); Model(e.id).also { made += it } }

    private fun state(id: String = "a") = registry.states()[id]
    private suspend fun get(id: String = "a", task: TaskClass = TaskClass.CONVERSATION) = (loader.acquire(id, task) as LoadResult.Ready).lease

    private fun settled() {
        loader.close()
        broker.assertSettled()
        assertTrue(made.all { it.closes.get() == 1 })
    }

    @Test fun `reserva o pico antes de abrir e reduz ao estavel depois`() = runTest {
        beforeOpen = {
            assertEquals(30 * MB, broker.held)
            assertEquals(ModelState.LOADING, state())
            clock.advanceMs(25)
        }
        val lease = get()
        assertEquals(10 * MB, broker.held)
        assertTrue(broker.leases.single().committed)
        assertEquals(25L, registry.entry("a")!!.measuredLoadMs)
        assertEquals(ModelState.IN_USE, state())
        lease.close()
        assertEquals(ModelState.READY, state())
        assertEquals(10 * MB, loader.heldBytes())
        settled()
        assertEquals(ModelState.UNLOADED, state())
    }

    @Test fun `pedidos simultaneos compartilham uma unica carga`() = runTest {
        beforeOpen = { delay(100) }
        val leases = List(20) { async { get() } }.awaitAll()
        assertEquals(1, made.size)
        assertEquals(1, broker.requests.size)
        leases.forEach { assertSame(made.single(), it.value) }
        leases.drop(1).forEach { it.close() }
        assertEquals("ainda há uma referência", 0L, loader.release(MemoryLevel.CRITICAL, Long.MAX_VALUE))
        assertEquals(0, made.single().closes.get())
        leases[0].close()
        assertEquals(10 * MB, loader.release(MemoryLevel.CRITICAL, 1))
        assertEquals(1, made.single().closes.get())
        settled()
    }

    @Test fun `quem iniciou cancela e a carga continua para quem espera`() = runTest {
        beforeOpen = { delay(100) }
        val first = launch { get() }
        runCurrent()
        val second = async { get() }
        runCurrent()
        first.cancelAndJoin()
        val lease = second.await()
        assertEquals(1, made.size)
        lease.close()
        assertTrue(loader.unload("a"))
        settled()
    }

    @Test fun `cancelamento durante LOADING sem ninguem esperando devolve tudo`() = runTest {
        beforeOpen = { delay(1_000) }
        val job = launch { get() }
        runCurrent()
        assertEquals(ModelState.LOADING, state())
        job.cancelAndJoin()
        runCurrent()
        assertEquals(ModelState.CANCELLED, state())
        broker.assertSettled()
        beforeOpen = {}
        get().close()
        settled()
    }

    @Test fun `modelo que abre apesar do cancelamento e fechado`() = runTest {
        val gate = CompletableDeferred<Unit>()
        beforeOpen = { withContext(NonCancellable) { gate.await() } }
        val job = launch { get() }
        runCurrent()
        job.cancelAndJoin()
        val next = async { get() }
        runCurrent()
        assertEquals("a nova carga espera a anterior terminar de limpar", 1, broker.requests.size)
        gate.complete(Unit)
        val lease = next.await()
        assertEquals(2, made.size)
        assertEquals(listOf(1, 0), made.map { it.closes.get() })
        lease.close()
        settled()
    }

    @Test fun `cancelamento entre a concessao e a abertura nao abre o modelo`() = runTest {
        val job = launch(start = CoroutineStart.LAZY) { get() }
        broker.queue = CompletableDeferred()
        broker.onGranted = { job.cancel() }
        job.start()
        runCurrent()
        broker.queue!!.complete(Unit)
        var entered = false
        beforeOpen = { entered = true }
        runCurrent()
        job.join()
        assertFalse(entered)
        assertEquals("a reserva chegou a ser concedida", 1, broker.leases.size)
        assertEquals(ModelState.CANCELLED, state())
        broker.assertSettled()
    }

    @Test fun `encerramento exatamente na concessao nao abre o modelo`() = runTest {
        broker.onGranted = { loader.close() }
        assertEquals(RefusalReason.CLOSED, (loader.acquire("a", TaskClass.VOICE) as LoadResult.Refused).grant.reason)
        assertTrue(made.isEmpty())
        settled()
    }

    @Test fun `cancelamento na fila da reserva nao deixa nada para tras`() = runTest {
        broker.queue = CompletableDeferred()
        val job = launch { get() }
        runCurrent()
        assertEquals(ModelState.QUEUED, state())
        job.cancelAndJoin()
        runCurrent()
        assertEquals(ModelState.CANCELLED, state())
        assertTrue(broker.requests.isEmpty())
        settled()
    }

    @Test fun `coordenador que recusa volta a UNLOADED e o motivo chega a todos`() = runTest {
        broker.refusal = RefusalReason.LEVEL
        val all = List(3) { async { loader.acquire("a", TaskClass.VISION) } }.awaitAll()
        assertTrue(all.all { (it as LoadResult.Refused).grant.reason == RefusalReason.LEVEL })
        assertEquals(ModelState.UNLOADED, state())
        settled()
    }

    @Test fun `abertura que lanca devolve a reserva e pode ser repetida`() = runTest {
        for (failure in listOf(IllegalStateException("x"), OutOfMemoryError("x"), UnsatisfiedLinkError("x"))) {
            beforeOpen = { throw failure }
            assertSame(failure, (loader.acquire("a", TaskClass.VOICE) as LoadResult.Failed).cause)
            assertEquals(ModelState.FAILED, state())
            broker.assertSettled()
        }
        beforeOpen = { withTimeout(10) { delay(100) } }
        assertTrue((loader.acquire("a", TaskClass.VOICE) as LoadResult.Failed).cause is TimeoutCancellationException)
        beforeOpen = {}
        get().close()
        settled()
    }

    @Test fun `liberacao dupla e uso depois de fechar`() = runTest {
        val one = get()
        val two = get()
        one.close()
        one.close()
        assertEquals("a segunda devolução não consome a referência de outro", ModelState.IN_USE, state())
        assertThrows(IllegalStateException::class.java) { one.value }
        assertFalse(loader.unload("a"))
        two.value
        two.close()
        settled()
        assertTrue(loader.acquire("a", TaskClass.VOICE) is LoadResult.Refused)
    }

    @Test fun `encerrar com modelo em uso espera a devolucao`() = runTest {
        val lease = get()
        loader.close()
        assertEquals(0, made.single().closes.get())
        lease.close()
        assertEquals("sai na devolução, sem outro close", 1, made.single().closes.get())
        settled()
    }

    @Test fun `encerrar durante a carga recusa quem espera`() = runTest {
        beforeOpen = { delay(1_000) }
        val waiting = List(3) { async { loader.acquire("a", TaskClass.VOICE) } }
        runCurrent()
        loader.close()
        assertTrue(waiting.awaitAll().all { (it as LoadResult.Refused).grant.reason == RefusalReason.CLOSED })
        settled()
    }

    @Test fun `inatividade nivel critico e proximo vencimento`() = runTest {
        get().close()
        loader.limits(limits(idleMs = 1_000))
        assertEquals(1_000L, loader.releaseIdle())
        clock.advanceMs(400)
        assertEquals(600L, loader.releaseIdle())
        loader.limits(limits(MemoryLevel.ELEVATED, idleMs = 400))
        assertNull(loader.releaseIdle())
        assertEquals(ModelState.UNLOADED, state())
        val lease = get()
        loader.limits(limits(MemoryLevel.CRITICAL, idleMs = 0))
        assertEquals("em uso não sai nem em nível crítico", 0, made.last().closes.get())
        lease.close()
        assertEquals("sai assim que fica livre", 1, made.last().closes.get())
        settled()
    }

    @Test fun `modelo ocioso da lugar a outro que nao caberia`() = runTest {
        broker.budget = 30 * MB
        get("b").close()
        get("a").close()
        assertEquals(1, made.first().closes.get())
        val busy = get("b")
        broker.budget = 35 * MB
        assertTrue("em uso não dá lugar", (loader.acquire("a", TaskClass.VOICE) is LoadResult.Ready))
        busy.close()
    }

    @Test fun `pedido mais importante nao espera na fila com a prioridade do outro`() = runTest {
        broker.queue = CompletableDeferred()
        val background = async { get("a", TaskClass.BACKGROUND) }
        runCurrent()
        val voice = async { get("a", TaskClass.VOICE) }
        runCurrent()
        broker.queue!!.complete(Unit)
        listOf(background, voice).awaitAll().forEach { it.close() }
        assertEquals(TaskClass.VOICE, broker.requests.single().task)
        assertEquals(1, made.size)
        settled()
    }

    @Test fun `dependencia fica retida enquanto o dependente estiver em memoria`() = runTest {
        val top = get("top")
        assertEquals(listOf("a", "top"), made.map { it.id })
        assertEquals(ModelState.IN_USE, state("a"))
        top.close()
        assertFalse(loader.unload("a"))
        assertEquals(20 * MB, loader.release(MemoryLevel.CRITICAL, Long.MAX_VALUE))
        beforeOpen = { if (it.id == "top") error("x") }
        assertTrue(loader.acquire("top", TaskClass.VOICE) is LoadResult.Failed)
        assertEquals(ModelState.READY, state("a"))
        settled()
    }

    @Test fun `fechamento que lanca ainda devolve a reserva`() = runTest {
        val bad = SmartModelLoader(registry, broker, clock, 1_000) { Model(it.id) { error("x") } }
        (bad.acquire("a", TaskClass.VOICE) as LoadResult.Ready).lease.close()
        bad.close()
        assertEquals(1, bad.closeFailures)
        broker.assertSettled()
        assertTrue(bad.acquire("nenhum", TaskClass.VOICE) is LoadResult.Failed)
    }

    @Test fun `estresse com threads nunca duplica nem perde um modelo`() {
        val ids = listOf("m0", "m1", "m2", "m3")
        val registry = ModelRegistry(ids.mapIndexed { i, id -> entry(id, 5, peak = 10, dependencies = if (i == 3) listOf("m0") else emptyList()) })
        val broker = FakeBroker(budget = 28)
        val live = ids.associateWith { AtomicInteger() }
        val opened = AtomicInteger()
        val closedCount = AtomicInteger()
        val broken = AtomicInteger()
        class Real(val id: String) : AutoCloseable {
            @Volatile var open = true
            override fun close() {
                if (!open) broken.incrementAndGet()
                open = false
                live.getValue(id).decrementAndGet()
                closedCount.incrementAndGet()
            }
        }
        val clock = TestClock()
        val faults = java.util.Random(7)
        val loader = SmartModelLoader(registry, broker, clock, 5, Dispatchers.IO) { e ->
            if (faults.nextInt(20) == 0) error("falha injetada")
            Real(e.id).also {
                opened.incrementAndGet()
                if (live.getValue(e.id).incrementAndGet() != 1) broken.incrementAndGet()
            }
        }
        val ready = AtomicInteger()
        runBlocking(Dispatchers.Default) {
            withTimeout(60_000) {
                List(16) { worker ->
                    launch {
                        val random = Random(1_000 + worker)
                        repeat(1_500) {
                            val id = ids[random.nextInt(ids.size)]
                            val task = TaskClass.entries[random.nextInt(TaskClass.entries.size)]
                            when (random.nextInt(10)) {
                                0 -> loader.release(MemoryLevel.CRITICAL, random.nextLong(1, 20))
                                1 -> { clock.advanceMs(1); loader.limits(limits(idleMs = random.nextLong(0, 3))) }
                                2, 3 -> {
                                    val job = launch { (loader.acquire(id, task) as? LoadResult.Ready)?.lease?.close() }
                                    if (random.nextBoolean()) yield()
                                    job.cancelAndJoin()
                                }
                                else -> (loader.acquire(id, task) as? LoadResult.Ready)?.lease?.let {
                                    ready.incrementAndGet()
                                    if (!it.value.open) broken.incrementAndGet()
                                    if (random.nextBoolean()) yield()
                                    if (!it.value.open) broken.incrementAndGet()
                                    it.close()
                                    if (random.nextInt(4) == 0) it.close()
                                }
                            }
                        }
                    }
                }.joinAll()
                loader.close()
                // Uma carga abandonada termina a própria limpeza depois do close.
                while (broker.held > 0) delay(1)
            }
        }
        assertTrue("poucas cargas exercitadas: ${opened.get()}", opened.get() > 100 && ready.get() > 1_000)
        assertEquals(0, broken.get())
        assertEquals(opened.get(), closedCount.get())
        assertTrue(live.values.all { it.get() == 0 })
        assertTrue(broker.peak <= 28)
        broker.assertSettled()
        assertEquals(0, loader.closeFailures)
    }
}
