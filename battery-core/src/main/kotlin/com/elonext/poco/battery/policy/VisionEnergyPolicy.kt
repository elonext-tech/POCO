package com.elonext.poco.battery.policy

import com.elonext.poco.battery.contracts.EnergyLevel
import kotlinx.serialization.Serializable

/** Contrato para os pilares 09 e 10. Nada aqui abre câmera ou lê a tela. */
@Serializable
public data class VisionEnergyPlan(val continuous: Boolean, val maxFps: Int, val resolutionPercent: Int, /** Uma imagem pedida pela pessoa. */ val singleShot: Boolean)

public object VisionEnergyPolicy {
    public fun plan(level: EnergyLevel): VisionEnergyPlan = when (level) {
        EnergyLevel.NORMAL -> VisionEnergyPlan(true, 30, 100, true)
        EnergyLevel.ATTENTION, EnergyLevel.UNKNOWN -> VisionEnergyPlan(true, 10, 75, true)
        EnergyLevel.LOW -> VisionEnergyPlan(false, 0, 50, true)
        EnergyLevel.CRITICAL -> VisionEnergyPlan(false, 0, 25, false)
    }
}
