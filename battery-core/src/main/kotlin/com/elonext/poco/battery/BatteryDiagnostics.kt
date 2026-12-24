package com.elonext.poco.battery

import com.elonext.poco.battery.contracts.Autonomy
import com.elonext.poco.battery.contracts.BatteryCapabilities
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.Consumption
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.EnergyReason
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.ProfileSize
import com.elonext.poco.battery.contracts.ReadingIssue
import com.elonext.poco.core.contracts.EngineClock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Mudança de nível. O horário é o do relógio do aparelho. */
@Serializable
public data class EnergyEvent(val atMs: Long, val from: EnergyLevel, val to: EnergyLevel, val reasons: List<EnergyReason>)

@Serializable
public data class BatteryReport(
    val level: EnergyLevel,
    val reasons: List<EnergyReason>,
    val issues: Set<ReadingIssue>,
    val phase: ChargePhase,
    val sample: BatterySample?,
    val conditions: PowerConditions,
    val consumption: Consumption,
    val autonomy: Autonomy?,
    val profile: ProfileSize,
    val calibrated: Boolean,
    val limits: EnergyLimits,
    /** Só a quantidade: o nome dado por quem pediu pode conter texto da pessoa. */
    val deferred: Int,
    val taskRecords: Int,
    val capabilities: BatteryCapabilities,
    val history: List<EnergyEvent>,
)

/** Fica só na memória deste processo; nada é gravado nem enviado. Sem texto de pedido nem identificador do aparelho. */
public class BatteryDiagnostics internal constructor(
    private val capacity: Int,
    private val clock: EngineClock,
    private val current: (List<EnergyEvent>) -> BatteryReport,
) {
    private val events = ArrayDeque<EnergyEvent>()

    internal fun record(from: EnergyLevel, to: EnergyLevel, reasons: List<EnergyReason>): Unit = synchronized(events) {
        if (events.size == capacity) events.removeFirst()
        events += EnergyEvent(clock.wallMs(), from, to, reasons)
    }

    public fun history(): List<EnergyEvent> = synchronized(events) { events.toList() }
    public fun clear() { synchronized(events) { events.clear() } }
    public fun report(): BatteryReport = current(history())
    public fun export(): String = JSON.encodeToString(BatteryReport.serializer(), report())

    private companion object { val JSON = Json { prettyPrint = true; encodeDefaults = true } }
}
