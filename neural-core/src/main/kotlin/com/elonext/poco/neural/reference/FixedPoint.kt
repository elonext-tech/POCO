package com.elonext.poco.neural.reference

import com.elonext.poco.neural.tensor.roundAway

/** Aritmética de ponto fixo do TFLite: real = [value]/2^31 × 2^[shift]. */
internal class Multiplier(real: Double) {
    val value: Int
    val shift: Int

    init {
        require(real.isFinite() && real >= 0) { "multiplicador $real" }
        var exponent = if (real == 0.0) 0 else Math.getExponent(real) + 1
        var mantissa = roundAway(Math.scalb(real, -exponent) * (1L shl 31)).toLong()
        if (mantissa == 1L shl 31) {
            mantissa /= 2
            exponent++
        }
        require(exponent <= 30) { "multiplicador $real" }
        value = if (exponent < -31) 0 else mantissa.toInt()
        shift = if (exponent < -31) 0 else exponent
    }

    private val right = 31 - shift
    private val half = 1L shl (right - 1)

    /** Dois arredondamentos: núcleos oficiais de convolução, soma e multiplicação. */
    fun apply(x: Int): Int {
        val product = (x shl maxOf(shift, 0)).toLong() * value
        // Divisão que trunca, com o empurrão de meia unidade para o lado do sinal.
        val high = ((product + if (product >= 0) 1L shl 30 else 1 - (1L shl 30)) / (1L shl 31)).toInt()
        if (shift >= 0) return high
        val mask = ((1L shl -shift) - 1).toInt()
        val threshold = (mask ushr 1) + if (high < 0) 1 else 0
        return (high shr -shift) + if ((high and mask) > threshold) 1 else 0
    }

    /** Um só arredondamento, com empate para cima: núcleo oficial da camada densa com escala por canal. */
    fun applyOnce(x: Int): Int = ((x.toLong() * value + half) shr right).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
}
