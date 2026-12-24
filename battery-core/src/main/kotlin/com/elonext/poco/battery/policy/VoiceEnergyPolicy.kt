package com.elonext.poco.battery.policy

import com.elonext.poco.battery.contracts.EnergyLevel
import kotlinx.serialization.Serializable

/** Contrato para os pilares 07 e 08. [onDemand] é sempre verdadeiro: a pessoa que fala com o aparelho é atendida. */
@Serializable
public data class VoiceEnergyPlan(val continuousListening: Boolean, /** Parte do tempo com o detector ligado. */ val dutyPercent: Int, val largeModel: Boolean) {
    val onDemand: Boolean get() = true
}

public object VoiceEnergyPolicy {
    public fun plan(level: EnergyLevel): VoiceEnergyPlan = when (level) {
        EnergyLevel.NORMAL -> VoiceEnergyPlan(true, 100, true)
        EnergyLevel.ATTENTION, EnergyLevel.UNKNOWN -> VoiceEnergyPlan(true, 50, true)
        EnergyLevel.LOW -> VoiceEnergyPlan(true, 20, false)
        EnergyLevel.CRITICAL -> VoiceEnergyPlan(false, 0, false)
    }
}
