package com.elonext.poco.neural.model

import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ReferenceCase
import java.nio.ByteBuffer

/** Lê os arquivos .ref (formato em models/README.md) sem copiar os dados. */
public object ReferenceSets {
    private const val MAGIC = 0x3146_4552_454EL // "NEREF1\0\0"
    private const val MAX_CASES = 4096

    public fun parse(bytes: ByteBuffer, graph: ModelGraph): List<ReferenceCase> {
        val r = FlatReader(bytes)
        if (r.size < 20 || r.long(0) != MAGIC) reject("referências: assinatura inválida")
        val cases = r.int(8)
        val inputs = graph.inputSpecs.map { it.bytes }
        val outputs = graph.outputSpecs.map { it.bytes }
        if (cases !in 1..MAX_CASES) reject("referências: $cases casos")
        if (r.int(12) != inputs.size || r.int(16) != outputs.size) reject("referências: quantidade de tensores diferente do modelo")
        val sizes = inputs + outputs
        sizes.forEachIndexed { i, size ->
            if (r.int(20L + 4 * i) != size) reject("referências: tensor $i com tamanho diferente do modelo")
        }
        var position = 20L + 4 * sizes.size
        if (position + cases * sizes.sumOf { it.toLong() } != r.size.toLong()) reject("referências: arquivo com tamanho inesperado")
        fun take(size: Int) = r.slice(position, size.toLong()).also { position += size }
        return List(cases) { ReferenceCase(inputs.map(::take), outputs.map(::take)) }
    }
}
