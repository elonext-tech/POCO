package com.elonext.poco.neural.reference

import com.elonext.poco.neural.tensor.roundAway

/** Limites da ativação embutida, em valores reais. */
internal class Bounds(code: Int) {
    val low: Float = when (code) { 0 -> Float.NEGATIVE_INFINITY; 2 -> -1f; else -> 0f }
    val high: Float = when (code) { 2 -> 1f; 3 -> 6f; else -> Float.POSITIVE_INFINITY }

    fun quantizedLow(scale: Float, zero: Int): Int = if (low.isInfinite()) -128 else maxOf(-128.0, zero + roundAway(low.toDouble() / scale)).toInt()
    fun quantizedHigh(scale: Float, zero: Int): Int = if (high.isInfinite()) 127 else minOf(127.0, zero + roundAway(high.toDouble() / scale)).toInt()
}

/** Multiplica um trecho de [depth] valores por [units] linhas de pesos. Serve às convoluções e às camadas densas. */
internal abstract class Linear(val depth: Int, val units: Int) {
    /** Vetor de onde os trechos são lidos. */
    abstract val source: Any

    /** Prepara um lote e devolve o deslocamento dele em [source]. */
    open fun batch(from: Int, count: Int): Int = from
    abstract fun patch(): Any

    /** Preenche com o valor que representa zero. */
    abstract fun clear(patch: Any)
    abstract fun apply(from: Any, offset: Int, target: Int)
}

internal class FloatLinear(
    override val source: FloatArray, private val weights: FloatArray, private val bias: FloatArray, private val out: FloatArray,
    depth: Int, private val bounds: Bounds, private val cancel: CancelCheck,
) : Linear(depth, bias.size) {
    override fun patch(): Any = FloatArray(depth)
    override fun clear(patch: Any): Unit = (patch as FloatArray).fill(0f)

    override fun apply(from: Any, offset: Int, target: Int) {
        val x = from as FloatArray
        for (u in 0 until units) {
            cancel.check()
            var sum = 0f
            val row = u * depth
            for (i in 0 until depth) sum += weights[row + i] * x[offset + i]
            out[target + u] = (sum + bias[u]).coerceIn(bounds.low, bounds.high)
        }
    }
}

/** Soma dos pesos de cada linha: desconta o ponto zero da entrada sem repetir a multiplicação. */
private fun rowSums(weights: ByteArray, depth: Int, units: Int) = IntArray(units) { u ->
    var sum = 0
    for (i in 0 until depth) sum += weights[u * depth + i]
    sum
}

internal class Int8Linear(
    override val source: ByteArray, private val weights: ByteArray, bias: IntArray, private val out: ByteArray, depth: Int,
    private val inputZero: Int, private val outputZero: Int, private val multipliers: Array<Multiplier>,
    private val low: Int, private val high: Int, private val roundOnce: Boolean, private val kernel: DotKernel, private val cancel: CancelCheck,
) : Linear(depth, bias.size) {
    private val offsets = rowSums(weights, depth, units).also { for (u in it.indices) it[u] = bias[u] - inputZero * it[u] }

    override fun patch(): Any = ByteArray(depth)
    override fun clear(patch: Any): Unit = (patch as ByteArray).fill(inputZero.toByte())

    override fun apply(from: Any, offset: Int, target: Int) {
        val x = from as ByteArray
        for (u in 0 until units) {
            cancel.check()
            val sum = kernel.dot(weights, u * depth, x, offset, depth) + offsets[u]
            val scaled = if (roundOnce) multipliers[u].applyOnce(sum) else multipliers[u].apply(sum)
            out[target + u] = (scaled + outputZero).coerceIn(low, high).toByte()
        }
    }
}

/**
 * Pesos inteiros com ativações float: cada lote da entrada é quantizado para 8 bits assimétricos durante a execução, como faz o
 * XNNPACK. Ele ignora a opção asymmetric_quantize_inputs das camadas densas, que os outros núcleos oficiais respeitam; seguir o
 * XNNPACK mantém o mesmo resultado quando a execução volta para este motor.
 */
internal class HybridLinear(
    private val input: FloatArray, private val weights: ByteArray, private val scales: FloatArray, private val bias: FloatArray,
    private val out: FloatArray, depth: Int, batchSize: Int, private val bounds: Bounds, private val kernel: DotKernel, private val cancel: CancelCheck,
) : Linear(depth, bias.size) {
    private val quantized = ByteArray(batchSize)
    private val sums = rowSums(weights, depth, units)
    private var scale = 1f
    private var zero = 0

    override val source: Any get() = quantized
    override fun patch(): Any = ByteArray(depth)
    override fun clear(patch: Any): Unit = (patch as ByteArray).fill(zero.toByte())

    override fun batch(from: Int, count: Int): Int {
        var min = 0f
        var max = 0f
        for (i in from until from + count) {
            val v = input[i]
            // Inteiros não representam NaN nem infinito; seguir em frente esconderia o defeito.
            if (!v.isFinite()) return poison()
            if (v < min) min = v
            if (v > max) max = v
        }
        if (min == max) {
            scale = 1f
            zero = 0
        } else {
            val s = (max.toDouble() - min) / 255
            val fromMin = -128 - min / s
            val fromMax = 127 - max / s
            val best = if (128 + Math.abs(min / s) < 127 + Math.abs(max / s)) fromMin else fromMax
            scale = s.toFloat()
            zero = roundAway(best).coerceIn(-128.0, 127.0).toInt()
        }
        for (i in 0 until count) quantized[i] = roundAway(zero + input[from + i].toDouble() / scale).coerceIn(-128.0, 127.0).toInt().toByte()
        return 0
    }

    private fun poison(): Int {
        scale = Float.NaN
        return 0
    }

    override fun apply(from: Any, offset: Int, target: Int) {
        val x = from as ByteArray
        for (u in 0 until units) {
            cancel.check()
            val sum = kernel.dot(weights, u * depth, x, offset, depth) - zero * sums[u]
            out[target + u] = (sum * (scale * scales[u]) + bias[u]).coerceIn(bounds.low, bounds.high)
        }
    }
}

/** Função de um valor real, sem criar objetos por elemento. */
internal fun interface Unary {
    fun of(x: Double): Double
}

/** Acumula, canal a canal, uma posição da convolução em profundidade. */
internal interface Channels {
    fun begin()
    fun add(from: Int, weight: Int)
    fun end(at: Int)
}

internal class FloatChannels(
    private val x: FloatArray, private val weights: FloatArray, private val bias: FloatArray, private val out: FloatArray,
    private val multiplier: Int, private val bounds: Bounds,
) : Channels {
    private val sums = FloatArray(bias.size)
    override fun begin(): Unit = sums.fill(0f)
    override fun add(from: Int, weight: Int) { for (o in sums.indices) sums[o] += x[from + o / multiplier] * weights[weight + o] }
    override fun end(at: Int) { for (o in sums.indices) out[at + o] = (sums[o] + bias[o]).coerceIn(bounds.low, bounds.high) }
}

internal class Int8Channels(
    private val x: ByteArray, private val weights: ByteArray, private val bias: IntArray, private val out: ByteArray, private val multiplier: Int,
    private val inputZero: Int, private val outputZero: Int, private val multipliers: Array<Multiplier>, private val low: Int, private val high: Int,
) : Channels {
    private val sums = IntArray(bias.size)
    override fun begin() { bias.copyInto(sums) }
    override fun add(from: Int, weight: Int) { for (o in sums.indices) sums[o] += (x[from + o / multiplier] - inputZero) * weights[weight + o] }
    override fun end(at: Int) { for (o in sums.indices) out[at + o] = (multipliers[o].apply(sums[o]) + outputZero).coerceIn(low, high).toByte() }
}
