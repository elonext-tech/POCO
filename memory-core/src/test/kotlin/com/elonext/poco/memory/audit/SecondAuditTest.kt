@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.audit

import com.elonext.poco.memory.Lab
import com.elonext.poco.memory.cache.CostAwareCache
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.model.MappedModelRepository
import com.elonext.poco.memory.model.MappedSource
import com.elonext.poco.memory.tensor.TensorPool
import com.elonext.poco.memory.tensor.TensorResult
import com.elonext.poco.neural.contracts.*
import com.elonext.poco.neural.store.ModelRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

class SecondAuditTest {
    private val mb = 1L shl 20
    private val clock = object : com.elonext.poco.core.contracts.EngineClock {
        override fun wallMs() = 1L
        override fun monotonicNs() = System.nanoTime()
    }
    private fun budget(bytes: Long) = MemoryLimits(MemoryLevel.NORMAL, bytes, null, bytes, 1, TaskClass.entries.toSet(), 1_000, 100)

    // `copia em memoria direta e recusada` deixou de compilar: MappedSource agora entrega o arquivo, e o mapa é feito pelo repositório.
    // A garantia está em MappedModelRepositoryTest, `origem externa passa pela mesma conferencia`.

    @Test fun `reaproveitar buffer nao conta como ultrapassagem na fila`() = runTest {
        val broker = AllocationCoordinator({ budget(10 * mb) }, clock)
        val pool = TensorPool({ Long.MAX_VALUE }, broker)
        fun use() = (pool.acquire(1024, ElementType.INT8) as TensorResult.Ready).lease.close()
        use()
        assertTrue(broker.tryReserve(MemoryRequest("a", 6 * mb, TaskClass.CONVERSATION, MemoryKind.NATIVE)) is MemoryGrant.Lease)
        backgroundScope.launch { broker.reserve(MemoryRequest("grande", 8 * mb, TaskClass.CONVERSATION, MemoryKind.NATIVE), 60_000) }
        runCurrent()
        assertEquals(1, broker.queued)
        repeat(8) { use() }
        val small = broker.tryReserve(MemoryRequest("b", 1024, TaskClass.CONVERSATION, MemoryKind.NATIVE))
        assertTrue("$small", small is MemoryGrant.Lease)
    }

    @Test fun `falha de um consumidor nao o deixa sem limites para sempre`() = runTest {
        val lab = Lab(this)
        var fail = false
        var seen: MemoryLevel? = null
        lab.ram.start()
        lab.ram.register(object : MemoryConsumer {
            override val name = "x"
            override val stage = ReleaseStage.CACHE
            override fun heldBytes() = 0L
            override fun release(level: MemoryLevel, bytes: Long) = 0L
            override fun limits(limits: MemoryLimits) { if (fail) { fail = false; throw IOException("fechar arquivo") }; seen = limits.level }
        })
        fail = true
        advanceTimeBy(2_000)
        try { lab.memory(4_500) } catch (_: IOException) { }
        advanceTimeBy(2_000)
        lab.memory(300)
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        assertEquals(MemoryLevel.CRITICAL, seen)
    }

    @Test fun `buffer parado nao mantem o aparelho acordando`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val pool = TensorPool({ Long.MAX_VALUE }, lab.ram.broker)
        lab.ram.register(pool)
        (pool.acquire(1024, ElementType.INT8) as TensorResult.Ready).lease.close()
        advanceTimeBy(3_600_000)
        val before = lab.phone.samples
        advanceTimeBy(24 * 3_600_000L)
        assertEquals("leituras em 24 h ociosas por 1 KB parado", 0, lab.phone.samples - before)
    }

    @Test fun `regravar em paralelo nao descarta valor em uso`() {
        val value = Any()
        var dropped = 0
        lateinit var cache: CostAwareCache<String, Any>
        val real = AllocationCoordinator({ budget(10 * mb) }, clock)
        var calls = 0
        val broker = object : MemoryBroker by real {
            override fun tryReserve(request: MemoryRequest): MemoryGrant {
                // Outra thread regrava e fixa o mesmo valor enquanto a trava esta solta.
                if (++calls == 2) { assertTrue(cache.put("k", value, 10, 1)); cache.pin("k") }
                return real.tryReserve(request)
            }
        }
        cache = CostAwareCache("c", { mb }, clock, broker, onDropped = { dropped++ })
        assertTrue(cache.put("k", value, 10, 1))
        cache.put("k", value, 10, 2)
        assertSame(value, cache["k"])
        assertEquals(0, dropped)
    }
}
