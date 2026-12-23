@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.scenario

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import com.elonext.poco.memory.*
import com.elonext.poco.memory.cache.*
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.*
import com.elonext.poco.memory.model.*
import com.elonext.poco.memory.profile.*
import com.elonext.poco.memory.recovery.*
import com.elonext.poco.memory.resource.*
import com.elonext.poco.memory.tensor.*
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.Precision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val MB = 1L shl 20
internal const val GB = 1L shl 30

/** 8 GB e limite de 800 MB: cada faixa fica longe da vizinha, tanto pelo limite quanto pela fração da RAM. */
internal val RISING: List<Pair<Long, MemoryLevel>> = listOf(
    5 * GB to MemoryLevel.NORMAL, 1_900 * MB to MemoryLevel.MODERATE, 1_150 * MB to MemoryLevel.ELEVATED, 700 * MB to MemoryLevel.CRITICAL,
)

internal fun sampleOf(
    availableBytes: Long?, atNs: Long = 0, physicalBytes: Long? = 8 * GB, thresholdBytes: Long? = 800 * MB,
    lowRamDevice: Boolean? = false, swapBytes: Long? = null,
) = MemorySample(
    atNs = atNs, physicalBytes = physicalBytes, availableBytes = availableBytes, thresholdBytes = thresholdBytes,
    lowMemory = if (availableBytes == null || thresholdBytes == null) null else availableBytes <= thresholdBytes,
    lowRamDevice = lowRamDevice, swapTotalBytes = swapBytes, swapFreeBytes = swapBytes, javaUsedBytes = 50 * MB, javaMaxBytes = 512 * MB,
)

/** Aparelho falso e determinístico: conta leituras e ouvintes, e falha quando o teste manda. */
internal class FakeMemoryPlatform(private val clock: EngineClock) : MemoryPlatform {
    private val lock = Any()
    private val active = ArrayList<(MemorySignal) -> Unit>()

    @Volatile var available: Long? = 5 * GB
    @Volatile var physical: Long? = 8 * GB
    @Volatile var threshold: Long? = 800 * MB
    @Volatile var swap: Long? = null
    @Volatile var failSample = false
    @Volatile var failListen = false
    @Volatile var acceptsListener = true
    @Volatile var exitList: List<ProcessExit> = emptyList()
    private val reads = AtomicInteger()
    private val processReads = AtomicInteger()
    val samples: Int get() = reads.get()
    val processSamples: Int get() = processReads.get()
    val listeners: Int get() = synchronized(lock) { active.size }

    fun blind() { available = null; physical = null; threshold = null }
    fun emit(signal: MemorySignal) = synchronized(lock) { active.toList() }.forEach { it(signal) }

    override fun capabilities() = MemoryCapabilities(36, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED)
    override fun sample(depth: SampleDepth): MemorySample {
        reads.incrementAndGet()
        if (depth == SampleDepth.PROCESS) processReads.incrementAndGet()
        if (failSample) throw SecurityException("falha simulada")
        return sampleOf(available, clock.monotonicNs(), physical, threshold, swapBytes = swap)
    }
    override fun listen(listener: (MemorySignal) -> Unit): AutoCloseable? {
        if (failListen) throw SecurityException("falha simulada")
        if (!acceptsListener) return null
        synchronized(lock) { active += listener }
        val closed = AtomicBoolean()
        return AutoCloseable { if (closed.compareAndSet(false, true)) synchronized(lock) { active.remove(listener) } }
    }
    override fun exits(): List<ProcessExit> = exitList
    override fun close() {}
}

/** Admissão real do pilar 01; a política muda durante o teste, como faria o pilar 04 ao esquentar. */
internal class FakeHost(initial: ResourcePolicy = policy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    override fun select(operation: Operation): Selection = error("não usado")
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal fun policy(memoryMb: Int = 4_096, concurrency: Int = 8, heavy: Int = 8) = ResourcePolicy(
    PerformanceProfile.ULTRA, memoryMb, concurrency, heavy, 60_000, Backend.entries - Backend.EXTERNAL, WorkPriority.entries.toSet(), emptySet(), emptySet(),
)

internal class FakeStore(@Volatile var bytes: ByteArray? = null) : StateStore {
    @Volatile var failing = false
    override fun load(): ByteArray? = if (failing) throw java.io.IOException("falha simulada") else bytes
    override fun save(bytes: ByteArray) { this.bytes = bytes }
    override fun clear() { bytes = null }
}

/** Guarda memória descartável de mentira e anota a ordem em que foi chamado. */
internal class FakeConsumer(override val stage: ReleaseStage, private val events: MutableList<String>, private val onRelease: () -> Unit = {}) : MemoryConsumer {
    override val name: String = "falso-$stage"
    @Volatile var held = 10 * MB
    override fun heldBytes(): Long = held
    override fun release(level: MemoryLevel, bytes: Long): Long {
        events += stage.name
        onRelease()
        return minOf(held, bytes).also { held -= it }
    }
}

internal fun events(): MutableList<String> = Collections.synchronizedList(ArrayList())

internal class Lab(val scheduler: TestCoroutineScheduler, store: StateStore? = null) : AutoCloseable {
    val clock = object : EngineClock {
        override fun wallMs(): Long = 1_700_000_000_000 + scheduler.currentTime
        override fun monotonicNs(): Long = scheduler.currentTime * 1_000_000
    }
    val platform = FakeMemoryPlatform(clock)
    val parent: Job = SupervisorJob()
    val profile: RamProfile = RamProfiles.of(sampleOf(5 * GB), 512)
    val controller = MemoryController(platform, profile, clock, StandardTestDispatcher(scheduler) + parent, store = store)
    val snapshot: MemorySnapshot get() = controller.state.value
    val level: MemoryLevel get() = snapshot.level
    val limits: MemoryLimits get() = snapshot.limits

    fun start() { controller.start(); settle() }
    fun settle() = scheduler.runCurrent()
    fun advance(ms: Long) { scheduler.advanceTimeBy(ms); scheduler.runCurrent() }
    fun signal(signal: MemorySignal) { platform.emit(signal); settle() }

    /** Muda a memória livre e pede leitura nova. */
    fun available(bytes: Long?) { platform.available = bytes; controller.refresh(); settle() }

    /** Maior pedido que cabe agora, limitado para dois iguais nunca caberem juntos. */
    fun morethanHalf(): Long = minOf(limits.budgetBytes, limits.freeBytes ?: limits.budgetBytes) * 3 / 4
    override fun close() { controller.close(); settle() }
}

/** Monta, inicia, roda e fecha, tudo no relógio virtual. */
internal fun scenario(setup: FakeMemoryPlatform.() -> Unit = {}, body: suspend Lab.(CoroutineScope) -> Unit) = runTest {
    Lab(testScheduler).use { lab ->
        lab.platform.setup()
        lab.start()
        lab.body(this)
    }
}

/** O carregador escolhe o próprio despachante, então estes testes usam threads e tempo reais, com prazo. */
internal fun realTime(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30_000, body) }

internal suspend fun eventually(what: String, condition: () -> Boolean) {
    repeat(500) { if (condition()) return; delay(10) }
    assertTrue("não aconteceu em 5 s: $what", condition())
}

internal fun limitsOf(
    budgetBytes: Long = 100 * MB, level: MemoryLevel = MemoryLevel.NORMAL, freeBytes: Long? = 16 * GB, cacheBytes: Long = budgetBytes,
    tasks: Set<TaskClass> = TaskClass.entries.toSet(), idleModelMs: Long = 600_000,
) = MemoryLimits(level, budgetBytes, freeBytes, cacheBytes, 64, tasks, idleModelMs, 100)

internal fun request(bytes: Long, task: TaskClass = TaskClass.CONVERSATION, kind: MemoryKind = MemoryKind.TENSOR, owner: String = "teste") = MemoryRequest(owner, bytes, task, kind)

internal fun MemoryGrant.lease(): MemoryGrant.Lease = this as? MemoryGrant.Lease ?: throw AssertionError("esperava reserva, veio $this")
internal fun MemoryGrant.refusal(): RefusalReason = (this as? MemoryGrant.Refused)?.reason ?: throw AssertionError("esperava recusa, veio $this").also { (this as? AutoCloseable)?.close() }

/** Recurso que conta fechamentos: zero é vazamento, dois é liberação dupla. */
internal class FakeModel(val id: String) : AutoCloseable {
    val closes = AtomicInteger()
    override fun close() { closes.incrementAndGet() }
}

internal fun entry(
    id: String, estimatedBytes: Long = 40 * MB, peak: Long? = null, dependencies: List<String> = emptyList(), backends: Set<Backend> = setOf(Backend.CPU_BASIC),
    precision: Precision = Precision.FLOAT32, quality: MeasuredQuality? = null, baseline: String? = null, sha256: String = "a".repeat(64),
) = ModelEntry(
    id = id, version = "1.0", format = "tflite", sizeBytes = estimatedBytes / 2, sha256 = sha256, estimatedBytes = estimatedBytes, measuredPeakBytes = peak,
    measuredLoadMs = null, backends = backends, dependencies = dependencies, task = "teste", precision = precision, quality = quality, baseline = baseline,
)

// Assinaturas que o contrato combinado não detalha ficam só aqui, para um ajuste valer para todos os testes.
internal fun <K : Any, V : Any> CostAwareCache<K, V>.store(key: K, value: V, bytes: Long, cost: Long = 1, priority: TaskClass = TaskClass.CONVERSATION) { put(key, value, bytes, cost, priority) }
private fun Number.size(): Int = toInt()
internal fun poolOf(maxIdleBytes: () -> Long, broker: MemoryBroker, allocations: AtomicInteger) =
    TensorPool(maxIdleBytes, broker) { bytes -> allocations.incrementAndGet(); ByteBuffer.allocateDirect(bytes.size()) }
internal class Borrowed(val buffer: ByteBuffer, private val lease: AutoCloseable) : AutoCloseable { override fun close() = lease.close() }
internal fun TensorPool.borrow(bytes: Int, type: ElementType = ElementType.FLOAT32, alignment: Int = 64): Borrowed = when (val r = acquire(bytes, type, alignment)) {
    is com.elonext.poco.memory.tensor.TensorResult.Ready -> Borrowed(r.lease.data, r.lease)
    is com.elonext.poco.memory.tensor.TensorResult.Refused -> error(r.grant.toString())
}
internal suspend fun <R : Any> NativeSlot<R>.swap(owner: String, bytes: Long, create: () -> R, destroy: (R) -> Unit) { replace(owner, bytes, TaskClass.CONVERSATION, create, destroy) }
