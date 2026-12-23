@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory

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
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.RamProfile
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.Support
import com.elonext.poco.memory.profile.RamProfiles
import com.elonext.poco.memory.recovery.StateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope

internal const val MB = 1L shl 20
internal const val PHYSICAL_MB = 8_000L
internal const val THRESHOLD_MB = 400L

internal class SchedulerClock(private val scheduler: TestCoroutineScheduler) : EngineClock {
    override fun wallMs() = 1_000_000 + scheduler.currentTime
    override fun monotonicNs() = scheduler.currentTime * 1_000_000
}

/** Aparelho fictício: os números daqui servem só para exercitar as regras. */
internal class Bench(private val clock: EngineClock, var availableMb: Long? = 5_000) : MemoryPlatform {
    private val listeners = LinkedHashSet<(MemorySignal) -> Unit>()
    var samples = 0
    var closed = 0
    var broken = false
    var onSample: () -> Unit = {}
    var known: List<ProcessExit> = emptyList()
    val active: Int get() = listeners.size
    override fun capabilities() = MemoryCapabilities(36, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED)
    override fun sample(depth: SampleDepth): MemorySample {
        samples++
        onSample()
        if (broken) throw IllegalStateException("serviço do fabricante")
        val available = availableMb ?: return MemorySample(clock.monotonicNs())
        return MemorySample(
            clock.monotonicNs(), PHYSICAL_MB * MB, available * MB, THRESHOLD_MB * MB, available <= THRESHOLD_MB, false,
            javaUsedBytes = 40 * MB, javaMaxBytes = 512 * MB, rssBytes = (100 * MB).takeIf { depth == SampleDepth.PROCESS },
        )
    }
    override fun listen(listener: (MemorySignal) -> Unit): AutoCloseable { listeners += listener; return AutoCloseable { listeners -= listener } }
    override fun exits(): List<ProcessExit> = known
    override fun close() { closed++ }
    fun emit(signal: MemorySignal) = listeners.toList().forEach { it(signal) }
}

internal class Shelf(override val stage: ReleaseStage, var bytes: Long, private val log: MutableList<String> = mutableListOf(), private val onRelease: () -> Unit = {}) : MemoryConsumer {
    override val name = stage.name
    var limits: MemoryLimits? = null
    override fun heldBytes() = bytes
    override fun release(level: MemoryLevel, bytes: Long): Long { log += stage.name; onRelease(); return minOf(bytes, this.bytes).also { this.bytes -= it } }
    override fun limits(limits: MemoryLimits) { this.limits = limits }
}

internal class MemoryStore(var bytes: ByteArray? = null) : StateStore {
    override fun load() = bytes
    override fun save(bytes: ByteArray) { this.bytes = bytes }
    override fun clear() { bytes = null }
}

internal class GovernedHost(initial: ResourcePolicy = roomy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    override fun select(operation: Operation) = Selection(listOf(Backend.GPU, Backend.CPU_BASIC), emptyList(), "teste")
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal fun roomy(memoryMb: Int = 1_024, concurrency: Int = 4, heavy: Int = 2) = ResourcePolicy(
    PerformanceProfile.PRO, memoryMb, concurrency, heavy, 10_000, Backend.entries - Backend.EXTERNAL, WorkPriority.entries.toSet(), emptySet(), emptySet(),
)

internal val PROFILE: RamProfile = RamProfiles.of(MemorySample(0, PHYSICAL_MB * MB, 5_000 * MB, THRESHOLD_MB * MB, false, false), 512)

internal class Lab(scope: TestScope, availableMb: Long? = 5_000, store: StateStore? = null, config: MemoryConfig = MemoryConfig()) {
    val clock = SchedulerClock(scope.testScheduler)
    val phone = Bench(clock, availableMb)
    val ram = MemoryController(phone, PROFILE, clock, scope.backgroundScope.coroutineContext, config, store)
    fun memory(availableMb: Long?) { phone.availableMb = availableMb; ram.refresh() }
}
