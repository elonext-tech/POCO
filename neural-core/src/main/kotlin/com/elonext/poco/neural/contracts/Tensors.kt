package com.elonext.poco.neural.contracts

import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Serializable
public enum class ElementType(public val bits: Int) {
    FLOAT32(32), FLOAT16(16), INT64(64), INT32(32), INT16(16), INT8(8), UINT8(8), BOOL(8),

    /** Dois valores por byte, o primeiro nos 4 bits baixos (formato do TFLite). */
    INT4(4),
}

/** real = escala × (inteiro − ponto zero). Mais de uma escala significa quantização por canal em [axis]. */
@Serializable
public data class QuantizationParams(val scales: List<Float>, val zeroPoints: List<Long>, val axis: Int = 0) {
    init {
        require(scales.isNotEmpty() && scales.all { it.isFinite() && it > 0f }) { "Escalas inválidas" }
        require(zeroPoints.size == scales.size) { "Pontos zero em quantidade diferente das escalas" }
        require(axis >= 0) { "axis=$axis" }
    }
}

@Serializable
public data class TensorSpec(
    val name: String,
    val type: ElementType,
    val shape: List<Int>,
    val quantization: QuantizationParams? = null,
) {
    init {
        require(shape.size <= MAX_RANK) { "$name: ${shape.size} dimensões" }
        require(shape.all { it > 0 }) { "$name: dimensões $shape" }
        var total = 1L
        for (d in shape) {
            total *= d
            require(total <= MAX_ELEMENTS) { "$name: tensor acima de $MAX_ELEMENTS elementos" }
        }
        require((total * type.bits + 7) / 8 <= Int.MAX_VALUE) { "$name: tensor acima de 2 GB" }
    }

    val elements: Int get() = shape.fold(1) { a, b -> a * b }
    val bytes: Int get() = ((elements.toLong() * type.bits + 7) / 8).toInt()

    public companion object {
        public const val MAX_RANK: Int = 6
        public const val MAX_ELEMENTS: Long = 1L shl 28
    }
}

/** Buffer em little-endian com exatamente [TensorSpec.bytes]. A posição do buffer nunca é alterada pelos backends. */
public class Tensor(public val spec: TensorSpec, data: ByteBuffer) {
    public val data: ByteBuffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { clear() }

    init { require(data.capacity() == spec.bytes) { "${spec.name}: ${data.capacity()} bytes, esperados ${spec.bytes}" } }
}
