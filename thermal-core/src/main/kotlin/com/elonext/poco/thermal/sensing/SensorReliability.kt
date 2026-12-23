package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.ThermalSignal
import com.elonext.poco.thermal.contracts.TrustedReadings

/**
 * Confere tempo, valor e coerência das leituras. O problema de uma fonte fica registrado até ela entregar uma leitura boa.
 */
public class SensorReliability(
    private val clock: EngineClock,
    private val headroomMaxAgeNs: Long = 30 * NS_PER_SECOND,
    private val batteryMaxAgeNs: Long = 120 * NS_PER_SECOND,
    private val statusMaxAgeNs: Long = 30 * NS_PER_SECOND,
) {
    private class Slot<T : ThermalSignal> {
        var last: T? = null
        var lastAtNs: Long? = null
        var issue: SensorIssue? = null
    }

    private var status = Slot<ThermalSignal.Status>()
    private var headroom = Slot<ThermalSignal.Headroom>()
    private var forecast = Slot<ThermalSignal.Headroom>()
    private var battery = Slot<ThermalSignal.Battery>()

    /** false: descartada por estar fora de ordem, no futuro ou inválida. */
    @Synchronized
    public fun accept(signal: ThermalSignal): Boolean = when (signal) {
        is ThermalSignal.Status -> {
            val valid = signal.state != ThermalState.UNKNOWN
            // O Android deixou de saber o estado: o anterior não pode continuar valendo.
            if (inOrder(status, signal) && !valid) { status.last = null; status.lastAtNs = signal.atNs }
            store(status, signal.takeIf { valid }, signal)
        }
        is ThermalSignal.Headroom -> store(if (signal.forecastSeconds == 0) headroom else forecast, signal.takeIf { validHeadroom(it.value) && it.forecastSeconds >= 0 }, signal)
        is ThermalSignal.Battery -> {
            val celsius = signal.batteryCelsius?.takeIf(::validBattery)
            val broken = signal.batteryCelsius != null && celsius == null
            store(battery, signal.copy(batteryCelsius = celsius).takeIf { celsius != null || signal.overheated != null }, signal)
                .also { if (it && broken) battery.issue = SensorIssue.INVALID_VALUE }
        }
    }

    /** [statusLive]: o ouvinte está ativo e avisaria uma mudança, então o estado não vence por idade. */
    @Synchronized
    public fun readings(statusLive: Boolean): TrustedReadings {
        val now = clock.monotonicNs()
        val issues = sortedSetOf<SensorIssue>()
        fun <T : ThermalSignal> fresh(slot: Slot<T>, maxAgeNs: Long): T? {
            slot.issue?.let(issues::add)
            val last = slot.last ?: return null
            if (now - last.atNs <= maxAgeNs) return last
            issues += SensorIssue.STALE
            return null
        }
        val state = fresh(status, if (statusLive) Long.MAX_VALUE else statusMaxAgeNs)?.state
        val margin = fresh(headroom, headroomMaxAgeNs)?.value
        // A previsão só é consultada no ritmo rápido; parar de pedi-la não é defeito do sensor.
        val ahead = forecast.last?.takeIf { now - it.atNs <= headroomMaxAgeNs }?.value
        if (ahead != null) forecast.issue?.let(issues::add)
        val heat = fresh(battery, batteryMaxAgeNs)
        val readings = TrustedReadings(state, margin, ahead, heat?.batteryCelsius, heat?.overheated)
        if (!readings.reliable) issues += SensorIssue.NO_READING
        if (contradictory(readings)) issues += SensorIssue.CONTRADICTION
        return readings.copy(issues = issues.toSet())
    }

    @Synchronized
    public fun reset() {
        status = Slot()
        headroom = Slot()
        forecast = Slot()
        battery = Slot()
    }

    private fun inOrder(slot: Slot<*>, signal: ThermalSignal): Boolean =
        signal.atNs - clock.monotonicNs() <= 0 && slot.lastAtNs.let { it == null || signal.atNs - it >= 0 }

    private fun <T : ThermalSignal> store(slot: Slot<T>, valid: T?, signal: ThermalSignal): Boolean {
        slot.issue = when {
            signal.atNs - clock.monotonicNs() > 0 -> SensorIssue.FUTURE_TIMESTAMP
            !inOrder(slot, signal) -> SensorIssue.OUT_OF_ORDER
            valid == null -> SensorIssue.INVALID_VALUE
            else -> null
        }
        if (slot.issue != null || valid == null) return false
        slot.last = valid
        slot.lastAtNs = valid.atNs
        return true
    }

    private fun contradictory(r: TrustedReadings): Boolean {
        val margin = r.headroom
        return when (r.status) {
            ThermalState.NONE -> r.batteryOverheated == true || (margin != null && margin >= RiskClassifier.SEVERE_HEADROOM)
            // Por definição do Android, estado severo corresponde a margem 1,0.
            ThermalState.SEVERE, ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN -> margin != null && margin < RiskClassifier.ATTENTION_HEADROOM
            else -> false
        }
    }
}

internal fun validHeadroom(value: Float): Boolean = value.isFinite() && value >= 0

/** Faixa física ampla, só para rejeitar sensor quebrado; não é limite de risco. */
internal fun validBattery(celsius: Double): Boolean = celsius in -40.0..120.0
