package com.elonext.poco.battery.meter

import com.elonext.poco.battery.contracts.Autonomy
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.Confidence
import com.elonext.poco.battery.contracts.Consumption
import com.elonext.poco.battery.contracts.MeterGap
import com.elonext.poco.battery.contracts.MeterSource

/**
 * Consumo do aparelho inteiro pelos contadores da bateria. O contador anda em degraus: a faixa informada é a de um degrau a
 * mais ou a menos. Não é seguro entre threads.
 */
internal class ConsumptionMeter(private val virtual: () -> Boolean) {
    private val window = ArrayDeque<BatterySample>()
    private var phase = ChargePhase.UNKNOWN

    fun add(sample: BatterySample?, now: ChargePhase) {
        if (now != phase) { window.clear(); phase = now }
        if (sample == null || now != ChargePhase.ON_BATTERY) return
        val last = window.lastOrNull()
        if (last != null) {
            if (sample.atNs <= last.atNs) return
            // Contador que sobe fora da tomada foi recalibrado: o que veio antes não serve mais.
            if (rose(last.chargeUah, sample.chargeUah) || rose(last.energyNwh, sample.energyNwh) || rose(last.percent?.toLong(), sample.percent?.toLong())) window.clear()
        }
        window += sample
        while (window.size > MAX_SAMPLES || sample.atNs - window.first().atNs > MAX_WINDOW_NS) window.removeFirst()
    }

    fun reset() { window.clear(); phase = ChargePhase.UNKNOWN }

    fun consumption(): Consumption {
        val gap = when {
            virtual() -> MeterGap.VIRTUAL_DEVICE
            phase != ChargePhase.ON_BATTERY -> MeterGap.NOT_ON_BATTERY
            else -> null
        }
        if (gap != null) return Consumption(gap = gap)
        val energy = series(MeterSource.ENERGY_COUNTER)
        val series = if (energy.size >= 2) energy else series(MeterSource.CHARGE_COUNTER)
        if (series.size < 2) return Consumption(gap = if (series.isEmpty() && window.isNotEmpty()) MeterGap.NO_COUNTER else MeterGap.SHORT_WINDOW)
        val source = if (energy.size >= 2) MeterSource.ENERGY_COUNTER else MeterSource.CHARGE_COUNTER
        val spanNs = series.last().first - series.first().first
        val windowMs = spanNs / 1_000_000
        if (spanNs < MIN_WINDOW_NS) return Consumption(windowMs = windowMs, gap = MeterGap.SHORT_WINDOW)
        val dropMwh = dropMwh(source)
        val steps = steps(source)
        if (dropMwh <= 0 || steps == 0) return Consumption(windowMs = windowMs, gap = MeterGap.NO_CHANGE)
        val milliwatts = dropMwh * NS_PER_HOUR / spanNs
        val error = 1.0 / steps
        return Consumption(
            milliwatts.toInt(), (milliwatts * (1 - error)).toInt(), (milliwatts * (1 + error)).toInt(), source,
            if (steps >= HIGH_STEPS && spanNs >= HIGH_WINDOW_NS) Confidence.HIGH else Confidence.LOW, windowMs,
        )
    }

    /** Energia restante dividida pelo ritmo; sem contador, a queda da porcentagem. null sem dado suficiente. */
    fun autonomy(): Autonomy? {
        val last = window.lastOrNull() ?: return null
        val c = consumption()
        val source = c.source
        if (c.gap == MeterGap.VIRTUAL_DEVICE || c.gap == MeterGap.NOT_ON_BATTERY) return null
        val leftMwh = source?.let { energyMwh(last, it) }
        val low = c.minMilliwatts
        val high = c.maxMilliwatts
        val confidence = c.confidence
        // Com um único degrau a faixa não teria máximo.
        if (leftMwh != null && low != null && high != null && low > 0 && confidence != null) {
            return Autonomy(minutes(leftMwh / high), minutes(leftMwh / low), source, confidence)
        }
        val first = window.first()
        val from = first.percent ?: return null
        val to = last.percent ?: return null
        val spanNs = last.atNs - first.atNs
        val drop = from - to
        if (drop < 2 || spanNs < MIN_WINDOW_NS) return null
        val hours = spanNs / NS_PER_HOUR
        return Autonomy(minutes(to * hours / (drop + 1)), minutes(to * hours / (drop - 1)), MeterSource.PERCENT, Confidence.LOW)
    }

    /** Com o contador de carga, vale a carga que saiu na tensão média: a tensão oscila com o uso e sozinha não é consumo. */
    private fun dropMwh(source: MeterSource): Double {
        if (source == MeterSource.ENERGY_COUNTER) return window.mapNotNull { it.energyNwh }.let { (it.first() - it.last()) / 1e6 }
        val usable = window.filter { it.chargeUah != null && it.millivolts != null }
        val milliampHours = (checkNotNull(usable.first().chargeUah) - checkNotNull(usable.last().chargeUah)) / 1000.0
        return milliampHours * usable.mapNotNull { it.millivolts }.average() / 1000.0
    }

    private fun series(source: MeterSource) = window.mapNotNull { s -> energyMwh(s, source)?.let { s.atNs to it } }

    private fun steps(source: MeterSource) =
        window.mapNotNull { if (source == MeterSource.ENERGY_COUNTER) it.energyNwh else it.chargeUah }.zipWithNext().count { (a, b) -> a != b }

    private fun rose(before: Long?, after: Long?) = before != null && after != null && after > before

    private fun minutes(hours: Double) = (hours * 60).coerceIn(0.0, MAX_MINUTES).toInt()

    internal companion object {
        const val MAX_SAMPLES = 128
        const val HIGH_STEPS = 5
        const val MIN_WINDOW_NS = 60_000_000_000
        const val HIGH_WINDOW_NS = 600_000_000_000
        const val MAX_WINDOW_NS = 1_800_000_000_000
        const val NS_PER_HOUR = 3_600_000_000_000.0
        const val MAX_MINUTES = 100_000.0

        fun energyMwh(s: BatterySample, source: MeterSource): Double? = when (source) {
            MeterSource.ENERGY_COUNTER -> s.energyNwh?.let { it / 1e6 }
            MeterSource.CHARGE_COUNTER -> { val uah = s.chargeUah; val mv = s.millivolts; if (uah != null && mv != null) uah / 1000.0 * mv / 1000.0 else null }
            MeterSource.PERCENT -> null
        }
    }
}
