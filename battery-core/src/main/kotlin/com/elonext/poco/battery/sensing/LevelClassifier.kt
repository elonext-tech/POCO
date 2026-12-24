package com.elonext.poco.battery.sensing

import com.elonext.poco.battery.contracts.Autonomy
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.Confidence
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyProfile
import com.elonext.poco.battery.contracts.EnergyReason

public data class LevelAssessment(val level: EnergyLevel, val reasons: List<EnergyReason>)

/** Nível de um instante, sem histerese. [margin] exige carga extra: usado para decidir se já dá para melhorar. */
internal class LevelClassifier(private val profile: EnergyProfile) {
    fun classify(sample: BatterySample?, phase: ChargePhase, powerSave: Boolean?, autonomy: Autonomy?, margin: Int = 0): LevelAssessment {
        val reasons = mutableListOf<EnergyReason>()
        var level = EnergyLevel.UNKNOWN
        val percent = sample?.percent
        if (percent == null) reasons += EnergyReason.NO_READING else {
            val base = when {
                percent <= profile.criticalPercent + margin -> EnergyLevel.CRITICAL
                percent <= profile.lowPercent + margin -> EnergyLevel.LOW
                percent <= profile.attentionPercent + margin -> EnergyLevel.ATTENTION
                else -> EnergyLevel.NORMAL
            }
            if (base != EnergyLevel.NORMAL) reasons += EnergyReason.PERCENT
            level = base
            if (phase == ChargePhase.CHARGING && base != EnergyLevel.NORMAL) {
                level = relieved(base)
                reasons += EnergyReason.CHARGING
            }
            if (phase == ChargePhase.FULL) { level = EnergyLevel.NORMAL; reasons += EnergyReason.FULL }
            if (sample.lowFlag == true && phase != ChargePhase.CHARGING && phase != ChargePhase.FULL) {
                level = worst(level, EnergyLevel.LOW)
                reasons += EnergyReason.ANDROID_LOW
            }
        }
        // Só medição de alta confiança eleva o cuidado, e nem a melhor medição o reduz.
        if (phase == ChargePhase.ON_BATTERY && autonomy != null && autonomy.confidence == Confidence.HIGH) {
            val short = when {
                autonomy.maxMinutes <= VERY_SHORT_MINUTES -> EnergyLevel.LOW
                autonomy.maxMinutes <= SHORT_MINUTES -> EnergyLevel.ATTENTION
                else -> null
            }
            if (short != null) { level = worst(level, short); reasons += EnergyReason.SHORT_AUTONOMY }
        }
        if (powerSave == true) { level = worst(level, EnergyLevel.LOW); reasons += EnergyReason.POWER_SAVE }
        return LevelAssessment(level, reasons)
    }

    private fun worst(a: EnergyLevel, b: EnergyLevel) = if (b.severity > a.severity) b else a

    companion object {
        const val SHORT_MINUTES = 60
        const val VERY_SHORT_MINUTES = 20

        fun relieved(level: EnergyLevel): EnergyLevel = when (level) {
            EnergyLevel.CRITICAL -> EnergyLevel.LOW
            EnergyLevel.LOW -> EnergyLevel.ATTENTION
            else -> EnergyLevel.NORMAL
        }
    }
}
