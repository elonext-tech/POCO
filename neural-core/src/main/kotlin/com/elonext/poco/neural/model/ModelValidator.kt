package com.elonext.poco.neural.model

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision
import java.nio.ByteBuffer

/** Confere se o arquivo é o que o manifesto declara. A integridade (SHA-256) é conferida por quem carrega o arquivo. */
public object ModelValidator {
    public const val FORMAT: String = "tflite"

    public fun validate(manifest: ModelManifest, bytes: ByteBuffer): ModelGraph {
        if (manifest.format != FORMAT) reject("formato ${manifest.format}; esperado $FORMAT")
        if (bytes.capacity().toLong() != manifest.sizeBytes) reject("${bytes.capacity()} bytes; o manifesto declara ${manifest.sizeBytes}")
        val graph = TfliteParser.parse(bytes)
        val found = weightPrecision(graph)
        if (found != manifest.precision) reject("pesos em $found; o manifesto declara ${manifest.precision}")
        val needed = (memoryBytes(graph) + (1 shl 20) - 1) shr 20
        if (needed > manifest.memoryMb) reject("exige $needed MB; o manifesto declara ${manifest.memoryMb} MB")
        return graph
    }

    /** Precisão que ocupa mais bytes entre os pesos; vieses e formas (uma dimensão ou INT32/INT64) não contam. */
    internal fun weightPrecision(graph: ModelGraph): Precision? = graph.tensors
        .filter { it.data != null && it.spec.shape.size >= 2 }
        .mapNotNull { t ->
            when (t.spec.type) {
                ElementType.FLOAT32 -> Precision.FLOAT32
                ElementType.FLOAT16 -> Precision.FLOAT16
                ElementType.INT8, ElementType.UINT8 -> Precision.INT8
                ElementType.INT4 -> Precision.INT4
                else -> null
            }?.let { it to t.spec.bytes.toLong() }
        }
        .groupingBy { it.first }.fold(0L) { sum, item -> sum + item.second }
        .maxByOrNull { it.value }?.key

    /** Constantes mais ativações, sem reaproveitamento. */
    internal fun memoryBytes(graph: ModelGraph): Long = graph.tensors.sumOf { it.spec.bytes.toLong() }
}
