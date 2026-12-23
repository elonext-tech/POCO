package com.elonext.poco.memory.scenario

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.cache.*
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.*
import com.elonext.poco.memory.recovery.*
import com.elonext.poco.memory.resource.*
import com.elonext.poco.neural.contracts.ElementType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Cenários 10, 16 a 19 e 22: caches, buffers, memória nativa e reinício do processo. */
class ResourceScenariosTest {
    private class ManualClock(@Volatile var ms: Long = 0) : EngineClock {
        override fun wallMs(): Long = 1_700_000_000_000 + ms
        override fun monotonicNs(): Long = ms * 1_000_000
    }
    private val clock = ManualClock()
    private val broker = AllocationCoordinator({ limitsOf() }, clock)

    @Test fun `cenario 10 - excecao dentro da tarefa devolve a reserva`() = scenario {
        val size = morethanHalf()
        val failed = runCatching { controller.run(request(size), 1_000) { throw IOException("quebrou no meio") } }
        assertEquals("a causa chega a quem pediu", "quebrou no meio", failed.exceptionOrNull()?.message)
        // Dois pedidos deste tamanho não cabem juntos: só passa se o primeiro foi devolvido.
        val again = controller.broker.tryReserve(request(size)).lease()
        controller.broker.tryReserve(request(size)).refusal()
        again.close()
        assertEquals(TaskOutcomeDone, controller.run(request(size), 1_000) { "ok" })
        controller.broker.tryReserve(request(size)).lease().close()
    }

    @Test fun `cenario 10 - falha ao criar ou destruir recurso nativo devolve a reserva`() = runBlocking {
        val resources = NativeResources(broker, 8)
        val error = runCatching { resources.open("ruim", 10 * MB, TaskClass.CONVERSATION, { throw IOException("sem memória") }, { _: String -> }) }.exceptionOrNull()
        assertTrue("$error", error is IOException)
        assertEquals(0L, broker.heldBytes)
        val destroyed = AtomicInteger()
        val handle = resources.open("teimoso", 10 * MB, TaskClass.CONVERSATION, { "r" }, { destroyed.incrementAndGet(); throw IOException("destruição falhou") })
        runCatching { handle.close() }
        runCatching { handle.close() }
        assertEquals("não tenta destruir de novo", 1, destroyed.get())
        assertThrows(IllegalStateException::class.java) { handle.use { it.length } }
        assertEquals(0L, broker.heldBytes)
    }

    private fun cache(max: () -> Long) = CostAwareCache<String, String>("teste", max, clock)
    private fun CostAwareCache<String, String>.keys() = listOf("a", "b", "c", "d").filter { get(it) != null }

    @Test fun `cenario 16 - cache cheio descarta o menos usado e nunca passa do limite`() {
        val cache = cache { 100 }
        cache.store("a", "A", 40); clock.ms++
        cache.store("b", "B", 40); clock.ms++
        assertEquals("A", cache.get("a")); clock.ms++
        cache.store("c", "C", 40)
        assertTrue("${cache.heldBytes()}", cache.heldBytes() <= 100)
        assertEquals(listOf("a", "c"), cache.keys())
        cache.store("d", "D", 101)
        assertEquals("entrada maior que o limite não entra nem expulsa as outras", listOf("a", "c"), cache.keys())
        cache.store("a", "A2", 50)
        assertEquals("substituir não conta duas vezes", 90L, cache.heldBytes())
    }

    @Test fun `cenario 16 - o caro e o prioritario ficam, e a decisao se repete`() {
        fun play(): List<String> = cache { 100 }.let { c ->
            c.store("a", "A", 40, cost = 1_000); c.store("b", "B", 40, cost = 1); c.store("c", "C", 40, cost = 1)
            c.keys()
        }
        assertEquals("a cara de refazer fica mesmo sendo a mais antiga", listOf("a", "c"), play())
        repeat(20) { assertEquals(listOf("a", "c"), play()) }
        val byPriority = cache { 100 }
        byPriority.store("a", "A", 40, priority = TaskClass.VOICE); byPriority.store("b", "B", 40, priority = TaskClass.BACKGROUND); byPriority.store("c", "C", 40)
        assertEquals(listOf("a", "c"), byPriority.keys())
    }

    @Test fun `cenario 16 - entrada em uso so sai na devolucao`() {
        var max = 100L
        val cache = cache { max }
        cache.store("a", "A", 60); cache.store("b", "B", 40)
        val pinned = cache.pin("a")!!
        max = 10
        cache.limits(limitsOf(budgetBytes = 100, cacheBytes = 10))
        assertEquals("a livre sai na hora e a em uso fica", listOf("a"), cache.keys())
        assertEquals(0L, cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE))
        assertEquals("A", pinned.value)
        pinned.close()
        assertNull("na devolução o limite novo vale", cache.get("a"))
        assertEquals(0L, cache.heldBytes())
    }

    @Test fun `cenario 17 - buffer so e reutilizado com tamanho, tipo e alinhamento compativeis`() {
        val allocations = AtomicInteger()
        val pool = poolOf({ 1 * MB }, broker, allocations)
        val first = pool.borrow(1_024)
        val memory = first.buffer
        first.close()
        val different = listOf(pool.borrow(2_048), pool.borrow(1_024, ElementType.INT8), pool.borrow(1_024, alignment = 128))
        different.forEach { assertNotSame(memory, it.buffer); assertTrue(it.buffer.capacity() >= 1_024) }
        assertEquals(4, allocations.get())
        val same = pool.borrow(1_024)
        assertEquals("o compatível é reutilizado", 4, allocations.get())
        same.close()
        different.forEach { it.close() }
    }

    @Test fun `cenario 17 - buffer devolvido volta zerado, uma vez so, e nunca vai a dois donos`() {
        val allocations = AtomicInteger()
        val pool = poolOf({ 1 * MB }, broker, allocations)
        val first = pool.borrow(64)
        repeat(64) { first.buffer.put(it, 7) }
        first.close(); first.close()
        val a = pool.borrow(64)
        val b = pool.borrow(64)
        assertEquals("o segundo fechamento não pode duplicar o buffer", 2, allocations.get())
        a.buffer.put(0, 9)
        assertEquals("dois donos do mesmo buffer", 0, b.buffer.get(0).toInt())
        assertTrue("dado de outro pedido", (1 until 64).all { a.buffer.get(it).toInt() == 0 && b.buffer.get(it).toInt() == 0 })
        a.close(); b.close()
        pool.release(MemoryLevel.CRITICAL, Long.MAX_VALUE)
        assertEquals(0L, pool.heldBytes())
        assertEquals("a reserva dos parados é devolvida", 0L, broker.heldBytes)
    }

    @Test fun `cenario 18 - fechar durante o uso espera o ultimo uso e destroi uma vez`() = runBlocking {
        val resources = NativeResources(broker, 8)
        val destroyed = AtomicInteger()
        val handle = resources.open("tradutor", 10 * MB, TaskClass.CONVERSATION, { "nativo" }, { destroyed.incrementAndGet() })
        assertEquals(10 * MB, broker.heldBytes)
        handle.use {
            handle.close()
            assertEquals("ainda em uso", 0, destroyed.get())
            assertEquals("a reserva vale enquanto a memória existe", 10 * MB, broker.heldBytes)
        }
        assertEquals(1, destroyed.get())
        assertEquals(0L, broker.heldBytes)
        handle.close()
        assertEquals(1, destroyed.get())
        assertThrows(IllegalStateException::class.java) { handle.use { it.length } }
        Unit
    }

    @Test fun `cenario 18 - excecao durante o uso nao prende o recurso, e o esquecido aparece no diagnostico`() = runBlocking {
        val resources = NativeResources(broker, 8)
        val destroyed = AtomicInteger()
        val handle = resources.open("esquecido", 5 * MB, TaskClass.CONVERSATION, { "nativo" }, { destroyed.incrementAndGet() })
        assertThrows(IOException::class.java) { handle.use { throw IOException("no meio") } }
        assertTrue(resources.leaks().single().toString().let { "esquecido" in it && (5 * MB).toString() in it })
        handle.close()
        assertEquals("o contador de usos voltou a zero", 1, destroyed.get())
        assertTrue(resources.leaks().isEmpty())
    }

    @Test fun `cenario 19 - reinicio traz so sugestoes, sem carregar nem reservar nada`() {
        val store = FakeStore()
        ProcessRecovery(store, clock).save(MemoryLevel.ELEVATED, listOf("modelo-a", "../fora", "Texto do usuário"), false)
        assertFalse("nome inválido nunca é gravado", store.bytes!!.toString(Charsets.UTF_8).let { "fora" in it || "usuário" in it })
        clock.ms += 60_000
        val restored = ProcessRecovery(store, clock).restore(listOf(ProcessExit(ExitCause.LOW_MEMORY, clock.wallMs(), null), ProcessExit(ExitCause.USER, clock.wallMs(), null)))
        assertEquals(listOf("modelo-a"), restored.suggestedModels)
        assertEquals(1, restored.lowMemoryKills)
        clock.ms += 25L * 3_600_000
        assertTrue("antigo demais", ProcessRecovery(store, clock).restore(emptyList()).suggestedModels.isEmpty())
    }

    @Test fun `cenario 19 - estado corrompido, do futuro, de outra versao ou ilegivel e descartado sem falhar`() {
        val good = FakeStore().also { ProcessRecovery(it, ManualClock(3_600_000)).save(MemoryLevel.NORMAL, listOf("modelo-a"), true) }.bytes!!
        val text = good.toString(Charsets.UTF_8)
        assertTrue(text, "\"schemaVersion\":" in text)
        val cases = mapOf(
            "vazio" to ByteArray(0), "lixo" to ByteArray(300) { it.toByte() }, "truncado" to good.copyOf(good.size / 2), "do futuro" to good,
            "outra versão" to text.replace(Regex("\"schemaVersion\":\\s*\\d+"), "\"schemaVersion\":999").toByteArray(),
        )
        for ((label, bytes) in cases) assertTrue(label, ProcessRecovery(FakeStore(bytes), clock).restore(emptyList()).suggestedModels.isEmpty())
        assertTrue(ProcessRecovery(FakeStore().apply { failing = true }, clock).restore(emptyList()).suggestedModels.isEmpty())
    }

    @Test fun `cenario 22 - quinhentos ciclos nativos, de buffer e de cache nao deixam nada`() = runBlocking {
        val resources = NativeResources(broker, 4)
        val alive = AtomicInteger()
        val allocations = AtomicInteger()
        val pool = poolOf({ 1 * MB }, broker, allocations)
        val cache = CostAwareCache<String, String>("ciclos", { 10 * MB }, clock, broker)
        repeat(500) { i ->
            resources.open("ciclo-$i", 10 * MB, TaskClass.CONVERSATION, { alive.incrementAndGet() }, { alive.decrementAndGet() }).close()
            pool.borrow(4_096).close()
            cache.store("k${i % 7}", "v", MB)
            clock.ms++
        }
        assertEquals("o buffer é sempre o mesmo", 1, allocations.get())
        cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE)
        pool.release(MemoryLevel.CRITICAL, Long.MAX_VALUE)
        assertEquals(0, alive.get())
        assertTrue(resources.leaks().isEmpty())
        assertEquals("${broker.held()}", 0L, broker.heldBytes)
    }

    private companion object { val TaskOutcomeDone = com.elonext.poco.memory.TaskOutcome.Done("ok") }
}
