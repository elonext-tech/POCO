@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.scenario

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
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
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import java.util.concurrent.atomic.AtomicBoolean

/** Aparelho falso e determinístico: conta consultas e ouvintes, e falha quando o teste manda. */
internal class FakeThermalPlatform(private val nowMs: () -> Long = { 0L }) : ThermalPlatform {
    private val lock = Any()
    private val active = ArrayList<(ThermalState) -> Unit>()
    private val registered = ArrayList<(ThermalState) -> Unit>()
    private val headroomTimes = ArrayList<Long>()

    @Volatile var state: ThermalState = ThermalState.NONE
        private set
    @Volatile var margin: Float? = 0.3f
    @Volatile var heat: BatteryHeat? = BatteryHeat(30.0, false)
    @Volatile var capability = ThermalCapabilities(36, Support.SUPPORTED, Support.UNPROVEN, Support.UNSUPPORTED, Support.SUPPORTED, Support.UNSUPPORTED)
    @Volatile var acceptsListener = true
    @Volatile var failListen = false
    @Volatile var failStatus = false
    @Volatile var failHeadroom = false
    @Volatile var failBattery = false
    @Volatile var failCapabilities = false
    @Volatile var statusReads = 0
        private set
    @Volatile var batteryReads = 0
        private set
    @Volatile var maxListeners = 0
        private set

    val listeners: Int get() = synchronized(lock) { active.size }
    val headroomAt: List<Long> get() = synchronized(lock) { headroomTimes.toList() }
    val queries: Int get() = synchronized(lock) { headroomTimes.size + statusReads + batteryReads }

    private fun failure(): Nothing = throw SecurityException("falha simulada")

    /** Muda o estado e avisa os ouvintes, como o Android. */
    fun emit(next: ThermalState) {
        state = next
        synchronized(lock) { active.toList() }.forEach { it(next) }
    }

    /** Muda o estado sem avisar ninguém. */
    fun silently(next: ThermalState) { state = next }

    /** Aviso atrasado, entregue até a quem já saiu. */
    fun emitLate(next: ThermalState) = synchronized(lock) { registered.toList() }.forEach { it(next) }

    override fun capabilities(): ThermalCapabilities = if (failCapabilities) failure() else capability
    override fun status(): ThermalState { synchronized(lock) { statusReads++ }; return if (failStatus) failure() else state }
    override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
    override fun headroom(forecastSeconds: Int): Float? {
        synchronized(lock) { headroomTimes += nowMs() }
        return if (failHeadroom) failure() else margin
    }
    override fun battery(): BatteryHeat? { synchronized(lock) { batteryReads++ }; return if (failBattery) failure() else heat }
    override fun listen(listener: (ThermalState) -> Unit): AutoCloseable? {
        if (failListen) failure()
        if (!acceptsListener) return null
        synchronized(lock) { active += listener; registered += listener; maxListeners = maxOf(maxListeners, active.size) }
        listener(state)
        val closed = AtomicBoolean()
        return AutoCloseable { if (closed.compareAndSet(false, true)) synchronized(lock) { active.remove(listener) } }
    }
}

/** Admissão real do pilar 01. Com [refuse], recusa tudo. */
internal class FakeEngineHost(initial: ResourcePolicy = policy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    @Volatile var refuse = false
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    override fun select(operation: Operation): Selection = error("não usado")
    override fun admit(request: WorkRequest): Admission = if (refuse) Admission.Refused("recusado pelo anfitrião") else governor.admit(request)
}

internal fun policy(
    memoryMb: Int = 512, concurrency: Int = 4, heavy: Int = 2, timeoutMs: Long = 10_000,
    backends: List<Backend> = Backend.entries - Backend.EXTERNAL, priorities: Set<WorkPriority> = WorkPriority.entries.toSet(),
) = ResourcePolicy(PerformanceProfile.PRO, memoryMb, concurrency, heavy, timeoutMs, backends, priorities, emptySet(), emptySet())

private fun hardware(memoryMb: Long, cores: Int, gpu: Boolean, vararg features: CpuFeature) = NeuralHardware(
    arch = CpuArch.ARM64, cores = cores, cpuFeatures = features.toSet(), physicalMemoryMb = memoryMb, androidApi = 36,
    openGlEs = if (gpu) GraphicsStage.OPERATION_VERIFIED else GraphicsStage.UNKNOWN,
)

/** Aparelhos fictícios, um por perfil; servem só de entrada para os testes. */
internal val HARDWARE: Map<NeuralProfile, NeuralHardware> = mapOf(
    NeuralProfile.C to hardware(3_000, 4, false),
    NeuralProfile.M to hardware(6_000, 8, false, CpuFeature.NEON),
    NeuralProfile.X to hardware(6_000, 8, true, CpuFeature.NEON, CpuFeature.DOTPROD),
    NeuralProfile.F to hardware(11_000, 8, true, CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
)

/** Do mais frio ao mais quente. */
internal val RISING = listOf(
    ThermalState.NONE to ThermalRisk.NORMAL, ThermalState.LIGHT to ThermalRisk.ATTENTION, ThermalState.MODERATE to ThermalRisk.MODERATE,
    ThermalState.SEVERE to ThermalRisk.ELEVATED, ThermalState.CRITICAL to ThermalRisk.CRITICAL, ThermalState.EMERGENCY to ThermalRisk.EMERGENCY,
)

internal class Lab(val scheduler: TestCoroutineScheduler, profile: NeuralProfile = NeuralProfile.F) : AutoCloseable {
    val clock = object : EngineClock {
        override fun wallMs(): Long = scheduler.currentTime
        override fun monotonicNs(): Long = scheduler.currentTime * 1_000_000
    }
    val platform = FakeThermalPlatform { scheduler.currentTime }
    val parent: Job = SupervisorJob()
    val controller = ThermalController(platform, ThermalProfile.of(HARDWARE.getValue(profile)), clock, StandardTestDispatcher(scheduler) + parent)
    val snapshot get() = controller.state.value
    val level: ThermalRisk get() = snapshot.level

    fun start() { controller.start(); settle() }
    fun settle() = scheduler.runCurrent()
    fun advance(ms: Long) { scheduler.advanceTimeBy(ms); scheduler.runCurrent() }
    fun heat(state: ThermalState, margin: Float? = platform.margin) { platform.margin = margin; platform.emit(state); settle() }
    fun refresh() { controller.refresh(); settle() }
    override fun close() { controller.close(); settle() }
}

/** Monta, inicia, roda e fecha. O bloco recebe o escopo do teste para lançar corrotinas no relógio virtual. */
internal fun scenario(profile: NeuralProfile = NeuralProfile.F, setup: FakeThermalPlatform.() -> Unit = {}, body: suspend Lab.(CoroutineScope) -> Unit) = runTest {
    Lab(testScheduler, profile).use { lab ->
        lab.platform.setup()
        lab.start()
        lab.body(this)
    }
}

internal fun assertAtLeast(expected: ThermalRisk, actual: ThermalRisk) = assertTrue("esperado ao menos $expected, veio $actual", actual.severity >= expected.severity)

/** [hot] não permite nada além do que [cool] permite. */
internal fun assertNoWider(label: String, cool: ThermalLimits, hot: ThermalLimits) {
    val checks = mapOf(
        "memória" to (hot.memoryPercent <= cool.memoryPercent), "concorrência" to (hot.maxConcurrency <= cool.maxConcurrency),
        "trabalho custoso" to (hot.maxHeavy <= cool.maxHeavy), "threads" to (hot.maxThreads <= cool.maxThreads),
        "prazo" to (hot.timeoutPercent <= cool.timeoutPercent), "GPU" to (cool.gpuAllowed || !hot.gpuAllowed), "NPU" to (cool.npuAllowed || !hot.npuAllowed),
        "prioridades" to cool.priorities.containsAll(hot.priorities), "lote" to (hot.maxBatch <= cool.maxBatch),
        "contexto" to (hot.contextPercent <= cool.contextPercent), "geração" to (hot.generationPercent <= cool.generationPercent), "pausa" to (hot.pauseMs >= cool.pauseMs),
    )
    assertTrue("$label ampliou ${checks.filterValues { !it }.keys}: $cool -> $hot", checks.values.all { it })
}
