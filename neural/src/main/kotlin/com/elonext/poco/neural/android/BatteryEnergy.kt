package com.elonext.poco.neural.android

import com.elonext.poco.neural.benchmark.EnergyProbe

/** O que o medidor da bateria informa agora: energia (nWh) ou carga (µAh) restantes e a tensão (mV). */
internal data class BatteryReading(val energyNwh: Long?, val chargeUah: Long?, val millivolts: Int?)

/**
 * Consumo acumulado desde a primeira leitura. Sem contador de energia, soma cada queda de carga vezes a tensão média do
 * trecho: multiplicar a carga total pela tensão do momento contaria a queda de tensão sob carga como consumo.
 */
internal class BatteryEnergy(private val read: () -> BatteryReading) : EnergyProbe {
    private var previous: BatteryReading? = null
    private var total = 0.0

    @Synchronized
    override fun consumedMwh(): Double? {
        val now = read().takeIf { it.energyNwh != null || (it.chargeUah != null && it.millivolts != null) }
        val before = previous
        previous = now
        if (now == null) return null
        if (before != null) total += step(before, now) ?: return null
        return total
    }

    private fun step(a: BatteryReading, b: BatteryReading): Double? = when {
        a.energyNwh != null && b.energyNwh != null -> (a.energyNwh - b.energyNwh) / 1e6
        a.chargeUah != null && b.chargeUah != null && a.millivolts != null && b.millivolts != null ->
            (a.chargeUah - b.chargeUah) * ((a.millivolts + b.millivolts) / 2.0) / 1e6
        else -> null
    }
}
