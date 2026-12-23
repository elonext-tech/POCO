@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.audit

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.memory.Lab
import com.elonext.poco.memory.cache.CostAwareCache
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.model.*
import com.elonext.poco.memory.resource.NativeResources
import com.elonext.poco.memory.resource.NativeSlot
import com.elonext.poco.memory.tensor.TensorPool
import com.elonext.poco.memory.tensor.TensorResult
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.Precision
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ResourcesAuditTest {
    private val mb = 1L shl 20
    private fun entry(id: String, bytes: Long = mb, precision: Precision = Precision.FLOAT32, quality: Float? = null, baseline: String? = null) = ModelEntry(
        id, "1", "tflite", 1, "0".repeat(64), bytes, backends = setOf(Backend.CPU_BASIC), task = "t", precision = precision,
        quality = quality?.let { MeasuredQuality("acc", it, 100, "d") }, baseline = baseline,
    )

    @Test fun `modelo ocioso vence sozinho no nivel normal`() = runTest {
        val lab = Lab(this)
        val loader = SmartModelLoader(ModelRegistry(listOf(entry("a"))), lab.ram.broker, lab.clock, 1_000) { AutoCloseable { } }
        lab.ram.start()
        lab.ram.register(loader)
        (loader.acquire("a", TaskClass.CONVERSATION) as LoadResult.Ready).lease.close()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        advanceTimeBy(24 * 3_600_000L)
        assertEquals("prazo ${lab.ram.limits().idleModelMs} ms", 0L, loader.heldBytes())
    }

    @Test fun `limite antigo nao substitui o mais novo no consumidor`() = runTest {
        val lab = Lab(this)
        val cache = CostAwareCache<String, String>("c", { Long.MAX_VALUE }, lab.clock)
        val entered = CountDownLatch(1); val go = CountDownLatch(1)
        var armed = false
        val slow = object : MemoryConsumer {
            override val name = "lento"
            override val stage = ReleaseStage.CACHE
            override fun heldBytes() = 0L
            override fun release(level: MemoryLevel, bytes: Long) = 0L
            override fun limits(limits: MemoryLimits) { if (armed && limits.level == MemoryLevel.NORMAL) { entered.countDown(); go.await(5, TimeUnit.SECONDS) } }
        }
        lab.ram.start(); lab.ram.register(slow); lab.ram.register(cache)
        armed = true
        advanceTimeBy(2_000)
        val old = thread { lab.memory(4_500) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        advanceTimeBy(2_000)
        lab.memory(300)
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        assertFalse("antes da entrega atrasada o teto e zero", cache.put("x", "x", mb, 1))
        go.countDown(); old.join()
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        assertFalse("teto de cache em CRITICAL e zero", cache.put("x", "x", mb, 1))
    }

    private fun budget(bytes: Long, tasks: Set<TaskClass> = TaskClass.entries.toSet()) = MemoryLimits(MemoryLevel.ELEVATED, bytes, null, bytes, 1, tasks, 1_000, 100)

    @Test fun `buffer parado de comando local nao tira a vaga dos comandos`() {
        val clock = AuditClock()
        val broker = AllocationCoordinator({ budget(64 * mb) }, clock)
        val pool = TensorPool({ Long.MAX_VALUE }, broker)
        val all = (1..8).map { (pool.acquire(it * 1024, ElementType.INT8, task = TaskClass.LOCAL_COMMAND) as TensorResult.Ready).lease }
        all.forEach { it.close() }
        assertTrue(broker.tryReserve(MemoryRequest("m", 64 * mb, TaskClass.VOICE, MemoryKind.MODEL)) is MemoryGrant.Lease)
        val local = broker.tryReserve(MemoryRequest("cmd", 1024, TaskClass.LOCAL_COMMAND, MemoryKind.NATIVE))
        assertTrue("$local", local is MemoryGrant.Lease)
    }

    @Test fun `buffer de comando local reaproveitado por conversa conta no orcamento`() {
        val broker = AllocationCoordinator({ budget(mb) }, AuditClock())
        val pool = TensorPool({ Long.MAX_VALUE }, broker)
        val bytes = (4 * mb).toInt()
        (pool.acquire(bytes, ElementType.INT8, task = TaskClass.LOCAL_COMMAND) as TensorResult.Ready).lease.close()
        val r = pool.acquire(bytes, ElementType.INT8, task = TaskClass.CONVERSATION)
        assertTrue("4 MB entregues com orcamento de 1 MB; contado=${broker.heldBytes}", r is TensorResult.Refused)
    }

    @Test fun `tarefa suspensa nao recebe buffer reaproveitado`() {
        val broker = AllocationCoordinator({ budget(64 * mb, setOf(TaskClass.LOCAL_COMMAND, TaskClass.VOICE, TaskClass.CONVERSATION)) }, AuditClock())
        val pool = TensorPool({ Long.MAX_VALUE }, broker)
        assertTrue(pool.acquire(1024, ElementType.INT8, task = TaskClass.VISION) is TensorResult.Refused)
        (pool.acquire(1024, ElementType.INT8) as TensorResult.Ready).lease.close()
        assertTrue(pool.acquire(1024, ElementType.INT8, task = TaskClass.VISION) is TensorResult.Refused)
    }

    @Test fun `guardar de novo o mesmo valor nao o fecha`() {
        var closed = 0
        val value = Any()
        val cache = CostAwareCache<String, Any>("c", { mb }, AuditClock(), onDropped = { closed++ })
        assertTrue(cache.put("k", value, 10, 1))
        assertTrue(cache.put("k", value, 10, 5))
        assertSame(value, cache["k"])
        assertEquals("o valor ainda guardado foi descartado", 0, closed)
    }

    @Test fun `perda acumulada na cadeia de variantes respeita o limite`() {
        val c = listOf(entry("f32", 40, quality = 0.90f), entry("f16", 20, Precision.FLOAT16, 0.86f, "f32"), entry("i8", 10, Precision.INT8, 0.82f, "f16"))
        val chosen = VariantSelector.select(c, 100, setOf(Backend.CPU_BASIC), 0.05f) as VariantChoice.Chosen
        assertEquals("i8 perde 0,08 do original", "f16", chosen.entry.id)
    }

    /** Com o anterior em uso os dois convivem; a correção foi dizer isso no KDoc e provar que ambos contam no orçamento. */
    @Test fun `troca com o anterior em uso conta os dois no orcamento`() = runTest {
        val broker = AllocationCoordinator({ budget(64 * mb) }, AuditClock())
        val slot = NativeSlot<String>(NativeResources(broker))
        var alive = 0; var peak = 0
        suspend fun put(n: String) = slot.replace(n, mb, TaskClass.VOICE, { peak = maxOf(peak, ++alive); n }, { alive-- })
        val a = put("a")
        val inside = CountDownLatch(1); val go = CountDownLatch(1)
        val t = thread { a.use { inside.countDown(); go.await(5, TimeUnit.SECONDS) } }
        inside.await()
        put("b")
        assertEquals(2, peak)
        assertEquals(2 * mb, broker.heldBytes)
        go.countDown(); t.join()
        assertEquals(1, alive)
        assertEquals(mb, broker.heldBytes)
    }
}

private class AuditClock : com.elonext.poco.core.contracts.EngineClock {
    override fun wallMs() = 1L
    override fun monotonicNs() = System.nanoTime()
}
