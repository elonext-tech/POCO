package com.elonext.poco.voice.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** Medidas de nível. Amostra inválida (NaN ou infinito) conta como zero. */
public object Levels {
    /** Menor nível distinguido: -100 dB em relação à escala cheia. */
    public const val FLOOR_RMS: Float = 1e-5f

    public fun rms(samples: FloatArray, from: Int = 0, to: Int = samples.size): Float {
        if (to <= from) return 0f
        var sum = 0.0
        for (i in from until to) { val x = clean(samples[i]); sum += (x * x).toDouble() }
        return sqrt(sum / (to - from)).toFloat()
    }

    public fun peak(samples: FloatArray): Float {
        var peak = 0f
        for (x in samples) peak = maxOf(peak, abs(clean(x)))
        return peak
    }

    public fun decibels(rms: Float): Float = 20f * log10(maxOf(rms, FLOOR_RMS))
    public fun linear(decibels: Float): Float = 10f.pow(decibels / 20f)

    internal fun clean(x: Float): Float = if (x.isFinite()) x else 0f
}
