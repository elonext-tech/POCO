package com.elonext.poco.thermal

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.RiskReason
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalTrend
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Mudança de nível. O horário é o do relógio do aparelho. */
@Serializable
public data class ThermalEvent(val atMs: Long, val from: ThermalRisk, val to: ThermalRisk, val reasons: List<RiskReason>)

@Serializable
public data class ThermalReport(
    val level: ThermalRisk,
    val reasons: List<RiskReason>,
    val issues: Set<SensorIssue>,
    /** Último motor escolhido pelo [ThermalHost] ou informado pelo aplicativo. */
    val backend: Backend?,
    val limits: ThermalLimits,
    /** Só a quantidade: o nome dado por quem pediu pode conter texto da pessoa. */
    val deferred: Int,
    val recovery: Recovery,
    val trend: ThermalTrend,
    val headroom: Float?,
    /** Margem prevista para daqui a alguns segundos. */
    val headroomForecast: Float?,
    val batteryCelsius: Double?,
    val capabilities: ThermalCapabilities,
    val history: List<ThermalEvent>,
)

/** Fica só na memória deste processo; nada é gravado nem enviado. Sem texto de pedido nem identificador do aparelho. */
public class ThermalDiagnostics internal constructor(
    private val capacity: Int,
    private val clock: EngineClock,
    private val current: () -> Pair<ThermalSnapshot, List<String>>,
) {
    private val events = ArrayDeque<ThermalEvent>()
    @Volatile private var backend: Backend? = null

    internal fun record(from: ThermalRisk, to: ThermalRisk, reasons: List<RiskReason>): Unit = synchronized(events) {
        if (events.size == capacity) events.removeFirst()
        events += ThermalEvent(clock.wallMs(), from, to, reasons)
    }

    /** Informe aqui o motor que atendeu de fato, quando ele for diferente do escolhido. */
    public fun backend(used: Backend) { backend = used }

    public fun history(): List<ThermalEvent> = synchronized(events) { events.toList() }
    public fun clear() { synchronized(events) { events.clear() }; backend = null }

    public fun report(): ThermalReport {
        val (state, deferred) = current()
        return ThermalReport(
            state.level, state.assessment.reasons, state.readings.issues, backend, state.limits, deferred.size, state.recovery, state.trend,
            state.readings.headroom, state.readings.forecast, state.readings.batteryCelsius, state.capabilities, history(),
        )
    }

    public fun export(): String = JSON.encodeToString(ThermalReport.serializer(), report())

    private companion object { val JSON = Json { prettyPrint = true; encodeDefaults = true } }
}
