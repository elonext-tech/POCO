@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.model

import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.RefusalReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class KvCacheManagerTest {
    private val broker = FakeBroker()
    private val clock = TestClock()
    private val allocated = ArrayList<ByteBuffer>()
    private val shape = KvShape(layers = 2, heads = 2, headDim = 4, bytesPerValue = 2) // 64 bytes por posição
    private val key = KvKey("s1", "m", "1", "c")
    private var maxBytes = 1_000_000L
    private val kv = manager()

    private fun manager(proven: Set<KvQuantization> = emptySet()) =
        KvCacheManager(broker, 100, { maxBytes }, provenQuantization = proven, clock = clock) { ByteBuffer.allocateDirect(it).also(allocated::add) }

    private suspend fun open(k: KvKey = key, prompt: IntArray = intArrayOf(1, 2, 3), tokens: Int = 10, m: KvCacheManager = kv) = m.open(k, shape, prompt, tokens)
    private fun KvResult.ready() = this as KvResult.Ready
    private fun KvResult.reason() = (this as KvResult.Refused).reason
    private fun ByteBuffer.isZero() = (0 until capacity()).all { get(it) == 0.toByte() }

    private fun fill(lease: KvLease, vararg tokens: Int) {
        lease.buffers.forEach { b -> while (b.hasRemaining()) b.put(7) }
        lease.append(tokens)
    }

    @Test fun `limite em posicoes e em bytes reservado no coordenador`() = runTest {
        val lease = open(tokens = 500).ready().lease
        assertEquals(100, lease.capacityTokens)
        assertEquals(6_400L, lease.bytes)
        assertEquals(6_400L, broker.held)
        assertEquals(6_400, lease.buffers.sumOf { it.capacity() })
        assertEquals(MemoryKind.KV_CACHE, broker.requests.single().kind)
        assertThrows(IllegalArgumentException::class.java) { lease.append(IntArray(101)) }
        assertEquals(KvRefusal.CONTEXT, open(key.copy(sessionId = "s2"), IntArray(101), 500).reason())
        maxBytes = 6_400
        assertEquals(KvRefusal.BYTES, open(key.copy(sessionId = "s2")).reason())
        maxBytes = 1_000_000
        kv.limits(limits(context = 50))
        assertEquals(50, open(key.copy(sessionId = "s2"), tokens = 500).ready().lease.capacityTokens)
        broker.refusal = RefusalReason.LEVEL
        assertEquals(KvRefusal.MEMORY, open(key.copy(sessionId = "s3")).reason())
    }

    @Test fun `so o prefixo identico da mesma chave e reaproveitado`() = runTest {
        val first = open().ready()
        assertEquals(0, first.reusedTokens)
        fill(first.lease, 1, 2, 3, 4)
        first.lease.close()
        for (other in listOf(key.copy(sessionId = "s2"), key.copy(modelId = "n"), key.copy(modelVersion = "2"), key.copy(configuration = "d"))) {
            val r = open(other, intArrayOf(1, 2, 3, 4)).ready()
            assertEquals(0, r.reusedTokens)
            assertTrue(r.lease.buffers.all { it.isZero() })
        }
        val again = open(prompt = intArrayOf(1, 2, 9, 4)).ready()
        assertEquals(2, again.reusedTokens)
        assertEquals(2, again.lease.tokens)
        assertEquals("a mesma sessão não abre duas vezes", KvRefusal.IN_USE, open().reason())
        again.lease.append(intArrayOf(9, 4))
        again.lease.close()
        assertEquals(4, open(prompt = intArrayOf(1, 2, 9, 4, 5)).ready().reusedTokens)
    }

    @Test fun `sem prefixo comum o cache antigo e apagado antes de abrir outro`() = runTest {
        open().ready().lease.let { fill(it, 1, 2); it.close() }
        val old = allocated.toList()
        val fresh = open(prompt = intArrayOf(5)).ready()
        assertEquals(0, fresh.reusedTokens)
        assertTrue(old.all { it.isZero() })
        assertEquals(640L, broker.held)
    }

    @Test fun `conteudo e apagado ao sair da memoria por qualquer caminho`() = runTest {
        val exits = listOf<(KvLease) -> Unit>(
            { it.discard() }, { it.close(); kv.endSession("s1") }, { kv.endSession("s1"); it.close() },
            { it.close(); assertEquals(640L, kv.release(MemoryLevel.CRITICAL, 1)) },
        )
        for (exit in exits) {
            allocated.clear()
            val lease = open().ready().lease
            fill(lease, 1, 2)
            exit(lease)
            lease.close()
            lease.discard()
            assertTrue(allocated.isNotEmpty() && allocated.all { it.isZero() })
            assertThrows(IllegalStateException::class.java) { lease.buffers }
            broker.assertSettled()
        }
        val lease = open().ready().lease
        fill(lease, 1)
        assertEquals("em uso não sai", 0L, kv.release(MemoryLevel.CRITICAL, Long.MAX_VALUE))
        kv.close()
        lease.close()
        broker.assertSettled()
        assertEquals(KvRefusal.CLOSED, open().reason())
    }

    @Test fun `o ocioso mais antigo da lugar ao novo`() = runTest {
        maxBytes = 1_280
        for (s in listOf("s1", "s2", "s3")) open(key.copy(sessionId = s)).ready().lease.let { it.append(intArrayOf(1)); it.close() }
        assertEquals(1_280L, kv.heldBytes())
        assertEquals(1, open(key.copy(sessionId = "s2")).ready().reusedTokens)
        assertEquals(0, open(key.copy(sessionId = "s1")).ready().reusedTokens)
    }

    @Test fun `quantizacao so com suporte comprovado pelo motor`() = runTest {
        assertEquals(KvRefusal.UNPROVEN_QUANTIZATION, kv.open(key, shape, IntArray(0), 10, quantization = KvQuantization.INT4).reason())
        val proven = manager(setOf(KvQuantization.INT8))
        assertEquals(320L, proven.open(key, shape, IntArray(0), 10, quantization = KvQuantization.INT8).ready().lease.bytes)
        assertEquals(KvRefusal.UNPROVEN_QUANTIZATION, proven.open(key, shape, IntArray(0), 10, quantization = KvQuantization.INT4).reason())
        assertEquals(160L, shape.bytes(10, KvQuantization.INT4))
    }

    @Test fun `cancelamento falha de alocacao e fim da sessao durante a abertura devolvem a reserva`() = runTest {
        broker.queue = CompletableDeferred()
        val job = launch { open() }
        runCurrent()
        assertEquals(KvRefusal.IN_USE, open().reason())
        job.cancelAndJoin()
        val ended = async { open() }
        runCurrent()
        kv.endSession("s1")
        broker.queue!!.complete(Unit)
        assertEquals(KvRefusal.CLOSED, ended.await().reason())
        broker.queue = null
        val broken = KvCacheManager(broker, 100, { maxBytes }) { throw OutOfMemoryError() }
        assertEquals(KvRefusal.MEMORY, open(m = broken).reason())
        broker.assertSettled()
        open().ready()
    }

    @Test fun `sessao parada vence no prazo do nivel e e apagada`() = runTest {
        kv.limits(limits().copy(idleModelMs = 1_000))
        val lease = open().ready().lease
        fill(lease, 1, 2, 3)
        clock.advanceMs(5_000)
        kv.expire()
        assertEquals("em uso não vence", 640L, broker.held)
        lease.close()
        clock.advanceMs(999)
        kv.expire()
        assertEquals(640L, broker.held)
        clock.advanceMs(1)
        kv.expire()
        assertEquals(0L, broker.held)
        assertTrue(allocated.all { it.isZero() })
    }
}
