package com.elonext.poco.neural.reference

import com.elonext.poco.neural.tensor.roundAway

/** Aritmética de ponto fixo do TFLite: real = [value]/2^31 × 2^[shift]. Reproduz os dois arredondamentos do runtime oficial. */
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

    fun apply(x: Int): Int = multiply(x, value, shift)

    companion object {
        fun multiply(x: Int, value: Int, shift: Int): Int {
            val a = x shl maxOf(shift, 0)
            val product = a.toLong() * value
            // Divisão que trunca, com o empurrão de meia unidade para o lado do sinal.
            val high = ((product + if (product >= 0) 1L shl 30 else 1 - (1L shl 30)) / (1L shl 31)).toInt()
            val right = maxOf(-shift, 0)
            if (right == 0) return high
            val mask = ((1L shl right) - 1).toInt()
            val threshold = (mask ushr 1) + if (high < 0) 1 else 0
            return (high shr right) + if ((high and mask) > threshold) 1 else 0
        }
    }
}
