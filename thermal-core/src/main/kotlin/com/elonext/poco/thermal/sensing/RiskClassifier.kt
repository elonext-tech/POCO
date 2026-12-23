package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.RiskAssessment
import com.elonext.poco.thermal.contracts.RiskReason
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalTrend
import com.elonext.poco.thermal.contracts.TrustedReadings

/**
 * O risco é o maior entre os sinais confiáveis; mais calor em qualquer um deles nunca o reduz.
 * [thresholds] são os limiares do fabricante por estado; onde faltam, valem o oficial 1,0 e os de cautela desta classe.
 */
public class RiskClassifier(thresholds: Map<ThermalState, Float> = emptyMap()) {
    /** Limite de margem a partir do qual cada nível vale. */
    private val limits: Map<ThermalRisk, Float> = buildMap {
        put(ThermalRisk.ATTENTION, ATTENTION_HEADROOM)
        put(ThermalRisk.MODERATE, MODERATE_HEADROOM)
        thresholds.filter { (state, value) -> state != ThermalState.UNKNOWN && state != ThermalState.NONE && value.isFinite() && value > 0 }
            .entries.groupBy({ ThermalRisk.of(it.key) }, { it.value })
            .forEach { (risk, values) -> put(risk, values.min()) }
        // O fabricante pode ser mais cauteloso que o limiar oficial, nunca menos.
        put(ThermalRisk.ELEVATED, minOf(get(ThermalRisk.ELEVATED) ?: SEVERE_HEADROOM, SEVERE_HEADROOM))
    }

    public fun classify(readings: TrustedReadings, trend: ThermalTrend): RiskAssessment {
        val found = mutableListOf<Pair<RiskReason, ThermalRisk>>()
        val status = readings.status?.takeIf { it != ThermalState.UNKNOWN }
        val headroom = readings.headroom?.takeIf(::validHeadroom)
        status?.let { found += RiskReason.ANDROID_STATUS to ThermalRisk.of(it) }
        headroom?.let { found += RiskReason.HEADROOM to ofHeadroom(it) }
        val reliable = found.isNotEmpty()

        if (reliable) {
            readings.forecast?.takeIf(::validHeadroom)?.let { found += RiskReason.HEADROOM_FORECAST to atMost(ofHeadroom(it), ThermalRisk.MODERATE) }
            if (trend.rising) {
                val soon = trend.secondsToSevere?.let { it <= SOON_SECONDS } == true
                found += RiskReason.RISING_TREND to if (soon) ThermalRisk.MODERATE else ThermalRisk.ATTENTION
            }
            // Graus nunca viram risco; só a velocidade da alta chama atenção.
            if ((trend.batteryCelsiusPerMinute ?: 0.0) >= FAST_BATTERY_RISE) found += RiskReason.BATTERY_RISING to ThermalRisk.ATTENTION
        }
        if (readings.batteryOverheated == true) found += RiskReason.BATTERY_OVERHEAT to ThermalRisk.ELEVATED

        val risk = found.maxByOrNull { it.second.severity }?.second ?: ThermalRisk.UNKNOWN
        val reasons = buildList {
            // Em risco normal, os motivos são as fontes que o comprovam.
            addAll(found.filter { risk == ThermalRisk.NORMAL || it.second != ThermalRisk.NORMAL }.sortedByDescending { it.second.severity }.map { it.first })
            if (!reliable) add(RiskReason.NO_RELIABLE_READING)
            if (SensorIssue.CONTRADICTION in readings.issues) add(RiskReason.CONTRADICTORY_SIGNALS)
        }
        return RiskAssessment(risk, reasons)
    }

    private fun ofHeadroom(value: Float): ThermalRisk =
        limits.filter { value >= it.value }.keys.maxByOrNull { it.severity } ?: ThermalRisk.NORMAL

    private fun atMost(risk: ThermalRisk, limit: ThermalRisk): ThermalRisk = if (risk.severity > limit.severity) limit else risk

    internal companion object {
        /** Limiar oficial: o Android define 1,0 como limitação severa. */
        const val SEVERE_HEADROOM = 1.0f
        /** Cautela nossa, não do Android: agir um pouco antes do limiar oficial. */
        const val MODERATE_HEADROOM = 0.95f
        /** Cautela nossa, não do Android: começar a observar de perto. */
        const val ATTENTION_HEADROOM = 0.85f
        /** Cautela nossa: alta que chegaria a 1,0 neste prazo já conta como moderada. */
        const val SOON_SECONDS = 60L
        /** Cautela nossa, em °C por minuto. */
        const val FAST_BATTERY_RISE = 1.0
    }
}
