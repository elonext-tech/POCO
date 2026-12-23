@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.EngineClock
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
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** Aparelho fictício: os números daqui servem só para exercitar as regras. */
internal class Bench(private var current: ThermalState = ThermalState.NONE, var margin: Float? = 0.3f) : ThermalPlatform {
    private val listeners = LinkedHashSet<(ThermalState) -> Unit>()
    val active: Int get() = listeners.size
    var statusReads = 0
    var headroomReads = 0
    override fun capabilities() = ThermalCapabilities(36, Support.SUPPORTED, if (margin == null) Support.UNSUPPORTED else Support.SUPPORTED, batteryTemperature = Support.SUPPORTED)
    override fun status(): ThermalState { statusReads++; return current }
    override fun listen(listener: (ThermalState) -> Unit): AutoCloseable { listeners += listener; listener(current); return AutoCloseable { listeners -= listener } }
    override fun headroom(forecastSeconds: Int): Float? { headroomReads++; return margin }
    override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
    override fun battery() = BatteryHeat(31.0, false)
    fun emit(state: ThermalState) { current = state; listeners.toList().forEach { it(state) } }
}

internal class GovernedHost(initial: ResourcePolicy = roomy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    var selection = Selection(listOf(Backend.GPU, Backend.CPU_BASIC), emptyList(), "teste")
    override fun select(operation: Operation): Selection = selection
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal fun roomy(memoryMb: Int = 1_024, concurrency: Int = 4, heavy: Int = 2) = ResourcePolicy(
    PerformanceProfile.PRO, memoryMb, concurrency, heavy, 10_000, Backend.entries - Backend.EXTERNAL, WorkPriority.entries.toSet(), emptySet(), emptySet(),
)

internal fun TestScope.controller(platform: ThermalPlatform, profile: NeuralProfile = NeuralProfile.F) = ThermalController(
    platform, ThermalProfile.of(profile),
    object : EngineClock {
        override fun wallMs() = testScheduler.currentTime
        override fun monotonicNs() = testScheduler.currentTime * 1_000_000
    },
    StandardTestDispatcher(testScheduler),
)
