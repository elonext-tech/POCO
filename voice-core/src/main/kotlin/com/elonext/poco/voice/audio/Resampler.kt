package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.VoiceAudio
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Converte a taxa do microfone para 16 kHz com filtro passa-baixas (FIR polifásico, janela de Kaiser). Sem o filtro, sons
 * acima de 8 kHz voltariam como ruído dentro da faixa da voz. Guarda o fim de cada bloco: a emenda entre blocos é contínua.
 */
public class Resampler(public val inputRate: Int, public val outputRate: Int = VoiceAudio.SAMPLE_RATE) {
    init { require(inputRate in 8_000..192_000 && outputRate in 8_000..192_000) { "Taxa sem conversão: $inputRate para $outputRate" } }

    private val up = outputRate / gcd(inputRate, outputRate)
    private val down = inputRate / gcd(inputRate, outputRate)
    private val taps = 128 * maxOf(1, (inputRate + outputRate * 3 - 1) / (outputRate * 3))
    private val filter = design()
    private val history = FloatArray(taps - 1)

    /** Posição da próxima saída, em amostras de entrada multiplicadas por [up], a partir do próximo bloco. */
    private var next = 0L

    /** Atraso fixo do filtro, em amostras de saída. */
    public val delaySamples: Int = ((taps / 2).toLong() * outputRate / inputRate).toInt()

    public fun process(input: FloatArray, count: Int = input.size): FloatArray {
        require(count in 0..input.size) { "count=$count" }
        val limit = count.toLong() * up
        val out = FloatArray(if (next >= limit) 0 else ((limit - next + down - 1) / down).toInt())
        for (n in out.indices) {
            val at = (next / up).toInt()
            val phase = (next % up).toInt()
            var sum = 0f
            for (k in 0 until taps) {
                val i = at - k
                val x = if (i >= 0) input[i] else history[history.size + i]
                sum += filter[phase + k * up] * Levels.clean(x)
            }
            out[n] = sum.coerceIn(-1f, 1f)
            next += down
        }
        next -= limit
        if (count >= history.size) input.copyInto(history, 0, count - history.size, count)
        else {
            history.copyInto(history, 0, count, history.size)
            input.copyInto(history, history.size - count, 0, count)
        }
        return out
    }

    private fun design(): FloatArray {
        val length = taps * up
        // Corte um pouco abaixo da metade da menor taxa, em ciclos por amostra da taxa intermediária.
        val cutoff = 0.5 * 0.98 * minOf(inputRate, outputRate) / (inputRate.toDouble() * up)
        val middle = (length - 1) / 2.0
        val h = DoubleArray(length) { i ->
            val t = i - middle
            val sinc = if (t == 0.0) 2 * cutoff else sin(2 * PI * cutoff * t) / (PI * t)
            val r = t / middle
            sinc * bessel(BETA * sqrt(maxOf(0.0, 1 - r * r))) / bessel(BETA)
        }
        return FloatArray(length) { i ->
            // Cada fase soma 1: um nível constante sai igual.
            var phaseSum = 0.0
            var k = i % up
            while (k < length) { phaseSum += h[k]; k += up }
            (h[i] / phaseSum).toFloat()
        }
    }

    private fun bessel(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        for (k in 1..30) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term }
        return sum
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    private companion object { const val BETA = 7.0 }
}
