package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import kotlinx.serialization.Serializable

@Serializable
public enum class WindowFit { YES, NO, UNKNOWN }

/** Do que um trabalho de segundo plano precisa. */
@Serializable
public enum class EnergyNeed { BATTERY_OK, CHARGING }

/** Condições para o agendador do próprio Android. O pilar só as descreve: quem agenda é o aplicativo. */
@Serializable
public data class EnergyConstraints(val requiresCharging: Boolean, val requiresBatteryNotLow: Boolean, val requiresDeviceIdle: Boolean, val requiresUnmeteredNetwork: Boolean)

public object ChargingWindow {
    /** Sem previsão do Android para o fim da carga, a resposta é [WindowFit.UNKNOWN]. */
    public fun fits(durationMs: Long, phase: ChargePhase, sample: BatterySample?): WindowFit {
        require(durationMs > 0) { "durationMs=$durationMs" }
        return when (phase) {
            ChargePhase.FULL -> WindowFit.YES
            ChargePhase.CHARGING -> sample?.chargeRemainingMs?.let { if (it >= durationMs) WindowFit.YES else WindowFit.NO } ?: WindowFit.UNKNOWN
            ChargePhase.UNKNOWN -> WindowFit.UNKNOWN
            else -> WindowFit.NO
        }
    }

    public fun constraints(need: EnergyNeed, heavy: Boolean, usesNetwork: Boolean): EnergyConstraints = EnergyConstraints(
        requiresCharging = need == EnergyNeed.CHARGING,
        requiresBatteryNotLow = true,
        requiresDeviceIdle = need == EnergyNeed.CHARGING && heavy,
        requiresUnmeteredNetwork = usesNetwork,
    )
}
