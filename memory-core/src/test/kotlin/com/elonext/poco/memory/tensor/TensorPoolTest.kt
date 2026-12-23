package com.elonext.poco.memory.tensor

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.model.FakeBroker
import com.elonext.poco.memory.model.limits
import com.elonext.poco.neural.contracts.ElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

class TensorPoolTest {
    private val broker = FakeBroker()
    private val allocated = ArrayList<ByteBuffer>()
    private var maxIdle = 1_000L
    private val pool = TensorPool({ maxIdle }, broker) { ByteBuffer.allocateDirect(it).also(allocated::add) }
    private fun get(bytes: Int = 100, type: ElementType = ElementType.FLOAT32, alignment: Int = 8) = (pool.acquire(bytes, type, alignment) as TensorResult.Ready).lease

    @Test fun `so reaproveita com tamanho tipo e alinhamento iguais`() {
        get().close()
        listOf(get(104), get(type = ElementType.INT32), get(alignment = 4)).forEach { it.close() }
        assertEquals(4, allocated.size)
        get().close()
        assertEquals(4, allocated.size)
        pool.close()
        broker.assertSettled()
    }

    @Test fun `alinhamento pedido e entregue com o tamanho exato`() {
        for (a in listOf(16, 64, 4096)) {
            val data = get(100, alignment = a).data
            assertEquals(100, data.capacity())
            assertEquals(0, data.alignmentOffset(0, a))
        }
        assertThrows(IllegalArgumentException::class.java) { get(alignment = 12) }
        assertThrows(IllegalArgumentException::class.java) { get(bytes = 0) }
    }

    @Test fun `devolucao repetida nao entrega o mesmo buffer a dois pedidos`() {
        val a = get()
        a.close()
        a.close()
        assertEquals(100L, pool.heldBytes())
        val b = get()
        val c = get()
        b.data.put(0, 1)
        assertEquals(0, c.data.get(0).toInt())
        assertThrows(IllegalStateException::class.java) { a.data }
        a.close()
        assertEquals(0L, pool.heldBytes())
    }

    @Test fun `dados e posicao de um pedido nao aparecem no seguinte`() {
        val a = get()
        while (a.data.hasRemaining()) a.data.put(9)
        a.close()
        val b = get()
        assertEquals(1, allocated.size)
        assertEquals(100, b.data.remaining())
        repeat(100) { assertEquals(0, b.data.get(it).toInt()) }
    }

    @Test fun `parados tem teto e saem sob pressao`() {
        List(15) { get() }.forEach { it.close() }
        assertEquals(1_000L, pool.heldBytes())
        assertEquals(1_000L, broker.held)
        assertEquals(200L, pool.release(MemoryLevel.ELEVATED, 101))
        pool.limits(limits(cache = 300))
        assertEquals(300L, pool.heldBytes())
        val busy = get()
        pool.limits(limits(MemoryLevel.CRITICAL, cache = 0))
        assertEquals(100L, broker.held)
        busy.close()
        assertEquals(0L, broker.held)
        pool.close()
        broker.assertSettled()
        assertTrue(pool.acquire(1, ElementType.INT8) is TensorResult.Refused)
    }

    @Test fun `recusa solta os parados e tenta outra vez`() {
        broker.budget = 150
        get(100).close()
        val lease = get(120)
        assertTrue(pool.acquire(100, ElementType.INT8) is TensorResult.Refused)
        lease.close()
        pool.close()
        broker.assertSettled()
    }

    @Test fun `falha de alocacao devolve a reserva`() {
        val poor = TensorPool({ 0 }, broker) { throw OutOfMemoryError() }
        assertTrue(poor.acquire(10, ElementType.INT8) is TensorResult.Refused)
        val broken = TensorPool({ 0 }, broker) { error("x") }
        assertThrows(IllegalStateException::class.java) { broken.acquire(10, ElementType.INT8) }
        broker.assertSettled()
    }

    @Test fun `estresse nunca empresta o mesmo buffer duas vezes`() {
        val raw = Collections.synchronizedMap(IdentityHashMap<ByteBuffer, Boolean>())
        val shared = TensorPool({ 500 }, broker) { ByteBuffer.allocateDirect(it).also { b -> raw[b] = true } }
        val broken = AtomicInteger()
        val done = AtomicInteger()
        List(8) { t ->
            thread {
                val random = Random(77 + t)
                repeat(5_000) {
                    if (random.nextInt(50) == 0) shared.release(MemoryLevel.ELEVATED, 200)
                    val lease = (shared.acquire(8 * random.nextInt(1, 4), ElementType.INT64) as TensorResult.Ready).lease
                    if (lease.data.getLong(0) != 0L) broken.incrementAndGet()
                    val mark = t * 1_000_000L + it + 1
                    lease.data.putLong(0, mark)
                    if (random.nextInt(8) == 0) Thread.yield()
                    if (lease.data.getLong(0) != mark) broken.incrementAndGet()
                    lease.close()
                    if (random.nextInt(4) == 0) lease.close()
                }
                done.incrementAndGet()
            }
        }.forEach { it.join(60_000) }
        assertEquals(8, done.get())
        assertEquals(0, broken.get())
        assertNotEquals(0, raw.size)
        shared.close()
        broker.assertSettled()
    }
}
