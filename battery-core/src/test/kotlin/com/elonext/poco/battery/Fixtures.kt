@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery

import com.elonext.poco.battery.contracts.BatteryCapabilities
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.Support
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.battery.governor.EnergyProfiles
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope

internal class VirtualClock(private val scope: TestScope) : EngineClock {
    override fun wallMs() = 1_000_000 + scope.testScheduler.currentTime
    override fun monotonicNs() = scope.testScheduler.currentTime * 1_000_000
}

/** Aparelho fictício: os números daqui servem só para exercitar as regras. */
internal class FakePhone(private val clock: EngineClock) : BatteryPlatform {
    var percent: Int? = 80
    var status: ChargeStatus? = ChargeStatus.DISCHARGING
    var plug: PlugSource? = PlugSource.NONE
    var millivolts: Int? = 4_000
    var chargeUah: Long? = null
    var energyNwh: Long? = null
    var low: Boolean? = null
    var remainingMs: Long? = null
    var power = PowerConditions(powerSave = false, deviceIdle = false)
    var virtual = false
    var broken = false
    var deaf = false
    var samples = 0
    var closed = 0
    val listeners = ArrayList<() -> Unit>()

    override fun capabilities() = BatteryCapabilities(36, virtual, Support.SUPPORTED, Support.SUPPORTED, events = Support.SUPPORTED)
    override fun sample(): BatterySample {
        samples++
        if (broken) throw IllegalStateException("serviço do fabricante")
        return BatterySample(clock.monotonicNs(), percent, status, plug, millivolts, chargeUah, energyNwh, 5, low, remainingMs)
    }
    override fun conditions(): PowerConditions { if (broken) throw SecurityException("texto do fabricante"); return power }
    override fun listen(listener: () -> Unit): AutoCloseable? { if (deaf) return null; listeners += listener; return AutoCloseable { listeners -= listener } }
    override fun close() { closed++ }

    fun emit() = listeners.toList().forEach { it() }
    fun plugIn(now: ChargeStatus = ChargeStatus.CHARGING, source: PlugSource = PlugSource.AC) { status = now; plug = source; emit() }
    fun unplug() { status = ChargeStatus.DISCHARGING; plug = PlugSource.NONE; emit() }
}

internal val STANDARD_HARDWARE = EnergyHardware(5_000, 8, 8_000)

internal class Lab(scope: TestScope, config: BatteryConfig = BatteryConfig(), percent: Int? = 80) {
    val clock = VirtualClock(scope)
    val phone = FakePhone(clock).also { it.percent = percent }
    val battery = BatteryController(phone, clock, scope.backgroundScope.coroutineContext, config, EnergyProfiles.of(STANDARD_HARDWARE))
    val level get() = battery.state.value.level
    fun percent(value: Int?) { phone.percent = value; battery.refresh() }
}

internal class CountedHost(initial: ResourcePolicy = roomy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities = MutableStateFlow(CapabilitySnapshot())
    var order = listOf(Backend.NPU_QUALCOMM, Backend.GPU, Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
    override fun select(operation: Operation) = Selection(order, emptyList(), "teste")
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal fun roomy(memoryMb: Int = 1_024, concurrency: Int = 6, heavy: Int = 2) = ResourcePolicy(
    PerformanceProfile.PRO, memoryMb, concurrency, heavy, 10_000, Backend.entries - Backend.EXTERNAL, WorkPriority.entries.toSet(), emptySet(), emptySet(),
)
