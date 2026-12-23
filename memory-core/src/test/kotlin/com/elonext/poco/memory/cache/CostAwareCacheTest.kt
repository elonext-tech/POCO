package com.elonext.poco.memory.cache

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.model.FakeBroker
import com.elonext.poco.memory.model.TestClock
import com.elonext.poco.memory.model.limits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

class CostAwareCacheTest {
    private val clock = TestClock()
    private val broker = FakeBroker()
    private val dropped = ArrayList<String>()
    private var max = 300L
    private val cache = CostAwareCache<String, String>("c", { max }, clock, broker, 8) { dropped += it }
    private fun put(k: String, bytes: Long = 100, cost: Long = 10, priority: TaskClass = TaskClass.CONVERSATION) = cache.put(k, k, bytes, cost, priority)

    @Test fun `nunca passa do limite e recusa o que nao cabe sem sacrificar ninguem`() {
        assertTrue(put("a") && put("b") && put("c"))
        assertFalse(put("grande", 301))
        assertEquals(3, cache.size)
        assertTrue(put("d", 150))
        assertEquals(250L, cache.totalBytes)
        assertEquals(250L, broker.held)
        assertEquals(listOf("a", "b"), dropped)
        max = Long.MAX_VALUE
        repeat(20) { put("n$it", 0) }
        assertEquals("teto de entradas", 8, cache.size)
        cache.close()
        assertFalse(put("z"))
        broker.assertSettled()
    }

    @Test fun `custo prioridade e ultimo acesso decidem quem sai`() {
        put("barato", cost = 1); put("caro", cost = 500); put("medio", cost = 50)
        put("x")
        assertEquals(listOf("barato"), dropped)
        cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE); dropped.clear()

        put("fundo", priority = TaskClass.BACKGROUND); put("voz", priority = TaskClass.VOICE); put("normal")
        put("x")
        assertEquals(listOf("fundo"), dropped)
        cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE); dropped.clear()

        put("a"); clock.advanceMs(1_000); put("b"); clock.advanceMs(1_000); put("c"); clock.advanceMs(1_000)
        assertEquals("a", cache["a"])
        put("x")
        assertEquals(listOf("b"), dropped)
        cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE); dropped.clear()

        put("velho-caro", cost = 100); clock.advanceMs(3_600_000); put("novo", cost = 10); put("novo2", cost = 10)
        put("x")
        assertEquals("custo antigo não protege para sempre", listOf("velho-caro"), dropped)
    }

    @Test fun `entrada em uso nao sai e o limite menor vale na devolucao`() {
        put("a"); put("b")
        val pin = cache.pin("a")!!
        assertEquals(100L, cache.release(MemoryLevel.CRITICAL, Long.MAX_VALUE))
        assertFalse("chave em uso não é trocada", put("a"))
        assertFalse(put("c", 201))
        put("c")
        cache.limits(limits(cache = 50))
        assertEquals("livres saem na hora", 100L, cache.totalBytes)
        assertEquals("a", cache["a"])
        pin.close()
        pin.close()
        assertEquals(0L, cache.totalBytes)
        broker.assertSettled()
    }

    @Test fun `remover em uso para de servir e solta na devolucao`() {
        put("a")
        val one = cache.pin("a")!!
        val two = cache.pin("a")!!
        assertTrue(cache.remove("a"))
        assertFalse(cache.remove("a"))
        assertNull(cache["a"])
        assertNull(cache.pin("a"))
        one.close()
        one.close()
        assertTrue(dropped.isEmpty())
        two.close()
        assertEquals(listOf("a"), dropped)
        broker.assertSettled()
    }

    @Test fun `coordenador que recusa e descarte que lanca`() {
        put("a")
        broker.refusal = RefusalReason.LEVEL
        assertFalse(put("b"))
        assertEquals("a", cache["a"])
        assertFalse("o valor antigo já não é o atual", put("a"))
        assertNull(cache["a"])
        broker.refusal = null
        val bad = CostAwareCache<Int, Int>("d", { 100 }, clock, broker) { error("x") }
        bad.put(1, 1, 10, 0); bad.put(2, 2, 10, 0)
        assertThrows(IllegalStateException::class.java) { bad.close() }
        broker.assertSettled()
    }

    @Test fun `estresse respeita o limite e nao serve valor descartado`() {
        val broken = AtomicInteger()
        class Value { @Volatile var dead = false }
        val shared = CostAwareCache<Int, Value>("s", { 1_000 }, clock, broker, 64) { if (it.dead) broken.incrementAndGet(); it.dead = true }
        val done = AtomicInteger()
        List(8) { t ->
            thread {
                val random = Random(500 + t)
                repeat(5_000) {
                    val key = random.nextInt(40)
                    when (random.nextInt(10)) {
                        in 0..4 -> shared.put(key, Value(), random.nextLong(1, 200), random.nextLong(0, 50))
                        5 -> shared.release(MemoryLevel.ELEVATED, 100)
                        6 -> shared.remove(key)
                        else -> shared.pin(key)?.let { p ->
                            if (p.value.dead) broken.incrementAndGet()
                            Thread.yield()
                            if (p.value.dead) broken.incrementAndGet()
                            p.close()
                        }
                    }
                    if (shared.totalBytes > 1_000) broken.incrementAndGet()
                }
                done.incrementAndGet()
            }
        }.forEach { it.join(60_000) }
        assertEquals(8, done.get())
        assertEquals(0, broken.get())
        shared.close()
        broker.assertSettled()
    }

    @Test fun `entrada livre sem acesso vence no prazo do nivel e a que esta em uso nao`() {
        put("a"); put("b")
        val pinned = checkNotNull(cache.pin("b"))
        cache.limits(com.elonext.poco.memory.model.limits().copy(idleModelMs = 1_000, cacheBytes = 300))
        clock.advanceMs(999)
        cache.expire()
        assertEquals(emptyList<String>(), dropped)
        clock.advanceMs(1)
        cache.expire()
        assertEquals(listOf("a"), dropped)
        pinned.close()
        cache.expire()
        assertEquals("o prazo conta desde a devolução", 1, cache.size)
        clock.advanceMs(1_000)
        cache.expire()
        assertEquals(0, cache.size)
        assertEquals(0L, broker.held)
    }
}
