package com.elonext.poco.battery.sensing

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.PlugSource

/** Separa carregar de estar na tomada: carregador fraco perde para o consumo e a carga cai mesmo ligado. Não é seguro entre threads. */
internal class ChargeAnalyzer {
    private var plug: PlugSource? = null
    private var reference: Int? = null
    private var draining = false

    fun phase(sample: BatterySample?): ChargePhase {
        val now = sample?.plug
        val percent = sample?.percent
        val status = sample?.status
        if (sample == null || now == null || percent == null || status == null) return ChargePhase.UNKNOWN
        if (now != plug) { plug = now; reference = percent; draining = false }
        if (now == PlugSource.NONE) return if (status == ChargeStatus.CHARGING) ChargePhase.UNKNOWN else ChargePhase.ON_BATTERY
        val before = reference ?: percent
        // Perto do topo o carregador oscila de propósito para poupar a bateria.
        if (percent < before && percent < MAINTENANCE_FLOOR) draining = true
        if (percent > before || percent >= MAINTENANCE_FLOOR) draining = false
        reference = percent
        return when {
            draining || status == ChargeStatus.DISCHARGING -> ChargePhase.PLUGGED_DRAINING
            status == ChargeStatus.FULL -> if (percent >= MAINTENANCE_FLOOR) ChargePhase.FULL else ChargePhase.UNKNOWN
            status == ChargeStatus.CHARGING -> ChargePhase.CHARGING
            else -> ChargePhase.PLUGGED_NOT_CHARGING
        }
    }

    fun reset() { plug = null; reference = null; draining = false }

    private companion object { const val MAINTENANCE_FLOOR = 90 }
}
