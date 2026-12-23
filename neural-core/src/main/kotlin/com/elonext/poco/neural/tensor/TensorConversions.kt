package com.elonext.poco.neural.tensor

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.QuantizationParams
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor

private const val HALF_MAX = 65504f

/** Valores reais do tensor. Inteiros sem quantização são convertidos diretamente. */
public fun Tensor.toFloats(): FloatArray {
    val target = FloatArray(spec.elements)
    when (spec.type) {
        ElementType.FLOAT32 -> view().asFloatBuffer().get(target)
        ElementType.FLOAT16 -> for (i in target.indices) target[i] = halfToFloat(data.getShort(2 * i))
        else -> {
            val channels = Channels(spec)
            for (i in target.indices) {
                val c = channels.of(i)
                target[i] = (channels.scales[c].toDouble() * (readInteger(i) - channels.zeros[c])).toFloat()
            }
        }
    }
    return target
}

/**
 * Escreve valores reais no tipo do tensor. Valores fora da faixa ficam no extremo dela; o arredondamento é para o mais
 * próximo, com empate para longe do zero, como no TFLite. NaN não tem representação inteira e é recusado antes de qualquer escrita.
 */
public fun Tensor.writeFloats(values: FloatArray) {
    if (values.size != spec.elements) invalid("${spec.name}: ${values.size} valores, esperados ${spec.elements}")
    if (data.isReadOnly) invalid("${spec.name}: tensor somente leitura")
    when (spec.type) {
        ElementType.FLOAT32 -> view().asFloatBuffer().put(values)
        ElementType.FLOAT16 -> for (i in values.indices) {
            val v = values[i]
            data.putShort(2 * i, floatToHalf(if (v.isInfinite()) v else v.coerceIn(-HALF_MAX, HALF_MAX)))
        }
        else -> {
            for (v in values) if (v.isNaN()) invalid("${spec.name}: NaN não pode ser quantizado")
            val channels = Channels(spec)
            val range = integerRange(spec.type)
            val low = range.first.toDouble()
            val high = range.last.toDouble()
            for (i in values.indices) {
                val c = channels.of(i)
                val scaled = roundAway(values[i].toDouble() / channels.scales[c]) + channels.zeros[c]
                writeInteger(i, if (spec.type == ElementType.BOOL) (if (values[i] != 0f) 1L else 0L) else scaled.coerceIn(low, high).toLong())
            }
        }
    }
}

private fun invalid(detail: String): Nothing = throw NeuralException(NeuralErrorCode.INPUT_INVALID, detail)

/** O buffer inteiro, sem depender da posição do original nem alterá-la. */
internal fun Tensor.view(): ByteBuffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { window() }

/** Escala e ponto zero de cada elemento; o canal é a coordenada no eixo declarado. */
private class Channels(spec: TensorSpec) {
    private val q = spec.quantization ?: QuantizationParams(listOf(1f), listOf(0L))
    val scales = q.scales.toFloatArray()
    val zeros = q.zeroPoints.toLongArray()
    private val stride: Int

    init {
        if (scales.size > 1 && spec.shape.getOrNull(q.axis) != scales.size) invalid("${spec.name}: ${scales.size} escalas no eixo ${q.axis}")
        stride = if (scales.size == 1) 1 else spec.shape.drop(q.axis + 1).fold(1) { a, b -> a * b }
    }

    fun of(element: Int): Int = if (scales.size == 1) 0 else element / stride % scales.size
}

private fun integerRange(type: ElementType): LongRange = when (type) {
    ElementType.INT4 -> -8L..7L
    ElementType.INT8 -> -128L..127L
    ElementType.UINT8 -> 0L..255L
    ElementType.INT16 -> Short.MIN_VALUE.toLong()..Short.MAX_VALUE.toLong()
    ElementType.INT32 -> Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()
    ElementType.INT64 -> Long.MIN_VALUE..Long.MAX_VALUE
    ElementType.BOOL -> 0L..1L
    ElementType.FLOAT32, ElementType.FLOAT16 -> error("${type.name} não é inteiro")
}

private fun Tensor.readInteger(i: Int): Long = when (spec.type) {
    ElementType.INT4 -> int4(data.get(i shr 1), i).toLong()
    ElementType.INT8 -> data.get(i).toLong()
    ElementType.UINT8, ElementType.BOOL -> data.get(i).toLong() and 0xFF
    ElementType.INT16 -> data.getShort(2 * i).toLong()
    ElementType.INT32 -> data.getInt(4 * i).toLong()
    ElementType.INT64 -> data.getLong(8 * i)
    ElementType.FLOAT32, ElementType.FLOAT16 -> error("${spec.type} não é inteiro")
}

private fun Tensor.writeInteger(i: Int, value: Long) {
    when (spec.type) {
        ElementType.INT4 -> {
            val old = data.get(i shr 1).toInt()
            val nibble = value.toInt() and 0xF
            data.put(i shr 1, (if (i and 1 == 0) (old and 0xF0) or nibble else (old and 0x0F) or (nibble shl 4)).toByte())
        }
        ElementType.INT8, ElementType.UINT8, ElementType.BOOL -> data.put(i, value.toByte())
        ElementType.INT16 -> data.putShort(2 * i, value.toShort())
        ElementType.INT32 -> data.putInt(4 * i, value.toInt())
        ElementType.INT64 -> data.putLong(8 * i, value)
        ElementType.FLOAT32, ElementType.FLOAT16 -> error("${spec.type} não é inteiro")
    }
}

/** Valor com sinal do elemento [i] em um byte com dois elementos. */
internal fun int4(packed: Byte, i: Int): Int = if (i and 1 == 0) (packed.toInt() shl 28) shr 28 else packed.toInt() shr 4

/** Mais próximo, com empate para longe do zero (std::round). */
internal fun roundAway(v: Double): Double = if (v < 0) -floor(-v + 0.5) else floor(v + 0.5)

internal fun halfToFloat(half: Short): Float {
    val h = half.toInt() and 0xFFFF
    val sign = (h and 0x8000) shl 16
    val exponent = (h shr 10) and 0x1F
    val mantissa = h and 0x3FF
    return when (exponent) {
        0 -> (mantissa * (1f / (1 shl 24))).let { if (sign != 0) -it else it }
        31 -> Float.fromBits(sign or 0x7F800000 or (mantissa shl 13))
        else -> Float.fromBits(sign or ((exponent + 112) shl 23) or (mantissa shl 13))
    }
}

/** IEEE 754 binary16, arredondando para o mais próximo com empate para o par. */
internal fun floatToHalf(value: Float): Short {
    val bits = value.toRawBits()
    val sign = (bits ushr 16) and 0x8000
    val magnitude = abs(value)
    val half = when {
        value.isNaN() -> 0x7E00
        magnitude >= 65520f -> 0x7C00
        magnitude < 1f / (1 shl 14) -> Math.rint(magnitude.toDouble() * (1 shl 24)).toInt() // subnormal
        else -> {
            val base = (bits and 0x7FFFFFFF) - (112 shl 23)
            val rest = base and 0x1FFF
            val kept = base ushr 13
            if (rest > 0x1000 || (rest == 0x1000 && kept and 1 == 1)) kept + 1 else kept
        }
    }
    return (sign or half).toShort()
}
