package com.elonext.poco.thermal.sensing

import com.elonext.poco.thermal.contracts.ThermalSignal
import com.elonext.poco.thermal.contracts.ThermalTrend

/**
 * Tendência por regressão linear sobre poucas amostras recentes. Custo constante, limitado por [capacity].
 * Só há alta quando ela persiste ao retirar qualquer amostra e a reta explica bem os pontos.
 */
public class TrendEstimator(private val capacity: Int = 12) {
    private class Sample(val atNs: Long, val value: Double)
    private class Line(val perSecond: Double, val atLast: Double, val fit: Double)

    private val headroom = ArrayDeque<Sample>()
    private val battery = ArrayDeque<Sample>()

    init { require(capacity >= MIN_SAMPLES) { "Janela menor que $MIN_SAMPLES amostras" } }

    /** Estado e previsão não entram: a tendência usa só medições do momento. */
    @Synchronized
    public fun add(signal: ThermalSignal) {
        when (signal) {
            is ThermalSignal.Headroom -> if (signal.forecastSeconds == 0 && validHeadroom(signal.value)) push(headroom, Sample(signal.atNs, signal.value.toDouble()))
            is ThermalSignal.Battery -> signal.batteryCelsius?.takeIf(::validBattery)?.let { push(battery, Sample(signal.atNs, it)) }
            is ThermalSignal.Status -> Unit
        }
    }

    @Synchronized
    public fun trend(nowNs: Long): ThermalTrend {
        val batterySlope = recent(battery, nowNs, BATTERY_WINDOW_NS, BATTERY_MAX_AGE_NS, BATTERY_MIN_SPAN_NS)?.let(::steadySlope)
        val samples = recent(headroom, nowNs, HEADROOM_WINDOW_NS, HEADROOM_MAX_AGE_NS, HEADROOM_MIN_SPAN_NS)
            ?: return ThermalTrend(batteryCelsiusPerMinute = batterySlope?.times(60))
        val line = fit(samples)
        val slope = steadySlope(samples)
        val span = seconds(samples.last().atNs - samples.first().atNs)
        val rising = slope * 60 >= MIN_RISE_PER_MINUTE && line.perSecond * span >= MIN_TOTAL_RISE && line.fit >= MIN_FIT
        val left = if (!rising) null else {
            val sinceLast = seconds(nowNs - samples.last().atNs).coerceAtLeast(0.0)
            // Entre a reta e a última medição vale a mais quente.
            val current = maxOf(line.atLast, samples.last().value) + line.perSecond * sinceLast
            ((RiskClassifier.SEVERE_HEADROOM - current) / line.perSecond).coerceAtLeast(0.0).toLong()
        }
        return ThermalTrend(slope * 60, batterySlope?.times(60), left, rising)
    }

    @Synchronized
    public fun reset() {
        headroom.clear()
        battery.clear()
    }

    private fun push(samples: ArrayDeque<Sample>, sample: Sample) {
        if (samples.isNotEmpty() && sample.atNs - samples.last().atNs <= 0) return
        if (samples.size == capacity) samples.removeFirst()
        samples.addLast(sample)
    }

    private fun recent(samples: ArrayDeque<Sample>, nowNs: Long, windowNs: Long, maxAgeNs: Long, minSpanNs: Long): List<Sample>? {
        val inWindow = samples.filter { nowNs - it.atNs <= windowNs }
        if (inWindow.size < MIN_SAMPLES || nowNs - inWindow.last().atNs > maxAgeNs) return null
        return inWindow.takeIf { it.last().atNs - it.first().atNs >= minSpanNs }
    }

    /** Menor inclinação obtida ao retirar uma amostra por vez; zero quando uma única leitura muda o sentido. */
    private fun steadySlope(samples: List<Sample>): Double {
        val slopes = samples.indices.map { skip -> fit(samples.filterIndexed { i, _ -> i != skip }).perSecond }
        return if (slopes.all { it > 0 }) slopes.min() else if (slopes.all { it < 0 }) slopes.max() else 0.0
    }

    private fun fit(samples: List<Sample>): Line {
        val last = samples.last().atNs
        val xs = samples.map { seconds(it.atNs - last) }
        val meanX = xs.average()
        val meanY = samples.sumOf { it.value } / samples.size
        var xx = 0.0
        var xy = 0.0
        var yy = 0.0
        samples.forEachIndexed { i, s ->
            val dx = xs[i] - meanX
            val dy = s.value - meanY
            xx += dx * dx
            xy += dx * dy
            yy += dy * dy
        }
        // Os instantes são estritamente crescentes, então xx nunca é zero.
        val slope = xy / xx
        return Line(slope, meanY - slope * meanX, if (yy == 0.0) 0.0 else xy * xy / (xx * yy))
    }

    private fun seconds(ns: Long): Double = ns / NS_PER_SECOND.toDouble()

    private companion object {
        const val MIN_SAMPLES = 4
        const val HEADROOM_WINDOW_NS = 300 * NS_PER_SECOND
        const val HEADROOM_MAX_AGE_NS = 60 * NS_PER_SECOND
        const val HEADROOM_MIN_SPAN_NS = 30 * NS_PER_SECOND
        const val BATTERY_WINDOW_NS = 600 * NS_PER_SECOND
        const val BATTERY_MAX_AGE_NS = 180 * NS_PER_SECOND
        const val BATTERY_MIN_SPAN_NS = 60 * NS_PER_SECOND
        const val MIN_RISE_PER_MINUTE = 0.02
        const val MIN_TOTAL_RISE = 0.03
        const val MIN_FIT = 0.7
    }
}
