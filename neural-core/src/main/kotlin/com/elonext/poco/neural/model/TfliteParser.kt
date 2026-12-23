package com.elonext.poco.neural.model

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.GraphTensor
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.QuantizationParams
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.tensor.window
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun reject(detail: String, cause: Throwable? = null): Nothing = throw NeuralException(NeuralErrorCode.MODEL_REJECTED, detail, cause)

/**
 * Lê o grafo de um arquivo TFLite (flatbuffer, esquema 3) sem copiar os pesos. O arquivo é tratado como hostil: todo
 * deslocamento é conferido e o total lido é limitado pelo tamanho do arquivo. Qualquer defeito vira MODEL_REJECTED.
 */
public object TfliteParser {
    private const val SCHEMA = 3
    private const val MAX_TABLES = 20_000
    private const val MAX_NAME = 256

    public fun parse(bytes: ByteBuffer): ModelGraph = try {
        read(FlatReader(bytes)).also(::checkStructure)
    } catch (e: IllegalArgumentException) { // os contratos recusam dimensões e escalas inválidas
        reject(e.message ?: "conteúdo inválido", e)
    }

    private fun read(r: FlatReader): ModelGraph {
        if (r.size < 8 || r.u32(4) != 0x334C4654L) reject("não é um arquivo TFLite")
        val root = r.table(r.follow(0))
        val version = root.int(4)
        if (version != SCHEMA) reject("esquema $version; esperado $SCHEMA")
        val codes = root.tables(6, MAX_TABLES).map { op ->
            // Os códigos até 127 ficam no campo antigo de um byte; os novos, no campo de 32 bits.
            val code = maxOf(op.byte(4).toInt(), op.int(10))
            val name = BUILTIN_OPERATORS.getOrNull(code)?.takeIf { it != "?" } ?: reject("operador $code desconhecido")
            if (name == "CUSTOM") reject("operador personalizado não aceito: ${op.string(6, MAX_NAME)}")
            if (name == "DELEGATE") reject("operador DELEGATE não aceito")
            name to op.int(8, 1)
        }
        val graphs = root.tables(8, MAX_TABLES)
        if (graphs.size != 1) reject("${graphs.size} subgrafos; esperado 1")
        val buffers = root.tables(12, MAX_TABLES).map { b ->
            // Modelos grandes guardam os dados depois do flatbuffer, no mesmo arquivo; 0 e 1 indicam ausência.
            val offset = b.long(6)
            if (offset in 0..1) b.blob(4) else r.slice(offset, b.long(8))
        }
        if (root.vectorLength(22) > 0) reject("dados externos não são aceitos")
        val graph = graphs.single()
        val tensors = graph.tables(4, MAX_TABLES).map { tensor(it, buffers) }
        val operators = graph.tables(10, MAX_TABLES).map { op ->
            val (name, opVersion) = codes.getOrNull(op.int(4)) ?: reject("índice de operador inválido")
            if (op.table(28) != null) reject("$name: opções de formato não suportado")
            GraphOperator(name, opVersion, op.ints(6), op.ints(8), options(name, op))
        }
        return ModelGraph(version, tensors, operators, graph.ints(6), graph.ints(8))
    }

    private fun tensor(t: FlatTable, buffers: List<ByteBuffer?>): GraphTensor {
        val name = t.string(10, MAX_NAME)
        val type = when (val code = t.byte(6).toInt()) {
            0 -> ElementType.FLOAT32
            1 -> ElementType.FLOAT16
            2 -> ElementType.INT32
            3 -> ElementType.UINT8
            4 -> ElementType.INT64
            6 -> ElementType.BOOL
            7 -> ElementType.INT16
            9 -> ElementType.INT8
            17 -> ElementType.INT4
            else -> reject("$name: tipo $code não suportado")
        }
        if (t.byte(14).toInt() != 0) reject("$name: variáveis não são aceitas")
        if (t.table(16) != null) reject("$name: tensor esparso não é aceito")
        if (t.int(24) != 0) reject("$name: dados externos não são aceitos")
        val shape = t.ints(4)
        val spec = TensorSpec(name, type, shape, t.table(12)?.let { quantization(name, it, shape) })
        if (spec.elements.toLong() * type.bits / 8 > Int.MAX_VALUE) reject("$name: tensor grande demais")
        val buffer = t.int(8)
        if (buffer !in buffers.indices) reject("$name: índice de dados $buffer")
        return GraphTensor(spec, buffers[buffer])
    }

    private fun quantization(name: String, q: FlatTable, shape: List<Int>): QuantizationParams? {
        if (q.byte(12).toInt() != 0) reject("$name: quantização em formato não suportado")
        val scales = q.floats(8)
        if (scales.isEmpty()) return null
        val zeros = q.longs(10).ifEmpty { List(scales.size) { 0L } }
        val axis = q.int(16)
        if (scales.size > 1 && scales.size != shape.getOrNull(axis)) reject("$name: ${scales.size} escalas no eixo $axis de $shape")
        return QuantizationParams(scales, zeros, axis)
    }

    private class Field(val name: String, val slot: Int, val kind: Char, val default: Double = 0.0)

    private val window = listOf(Field("padding", 4, 'b'), Field("stride_w", 6, 'i'), Field("stride_h", 8, 'i'))
    private val fused = listOf(Field("fused_activation_function", 4, 'b'))
    private val pool = window + listOf(Field("filter_width", 10, 'i'), Field("filter_height", 12, 'i'), Field("fused_activation_function", 14, 'b'))

    /** Tipo da tabela de opções e campos usados, por operador. */
    private val fields: Map<String, Pair<Int, List<Field>>> = mapOf(
        "CONV_2D" to (1 to window + listOf(
            Field("fused_activation_function", 10, 'b'), Field("dilation_w_factor", 12, 'i', 1.0), Field("dilation_h_factor", 14, 'i', 1.0),
        )),
        "DEPTHWISE_CONV_2D" to (2 to window + listOf(
            Field("depth_multiplier", 10, 'i'), Field("fused_activation_function", 12, 'b'),
            Field("dilation_w_factor", 14, 'i', 1.0), Field("dilation_h_factor", 16, 'i', 1.0),
        )),
        "MAX_POOL_2D" to (5 to pool),
        "AVERAGE_POOL_2D" to (5 to pool),
        "FULLY_CONNECTED" to (8 to fused + listOf(
            Field("weights_format", 6, 'b'), Field("keep_num_dims", 8, 'b'), Field("asymmetric_quantize_inputs", 10, 'b'),
        )),
        "SOFTMAX" to (9 to listOf(Field("beta", 4, 'f'))),
        "ADD" to (11 to fused),
        "MUL" to (21 to fused),
        "MEAN" to (27 to listOf(Field("keep_dims", 4, 'b'))),
    )

    private fun options(name: String, op: FlatTable): Map<String, Double> {
        val (type, list) = fields[name] ?: return emptyMap()
        val table = op.table(12)
        if (table != null && op.byte(10).toInt() != type) reject("$name: opções de outro operador")
        return list.associate { f ->
            f.name to when {
                table == null -> f.default
                f.kind == 'b' -> table.byte(f.slot).toDouble()
                f.kind == 'f' -> table.float(f.slot).toDouble()
                else -> table.int(f.slot, f.default.toInt()).toDouble()
            }
        }
    }

    /** Índices válidos, ordem topológica e constantes com o tamanho exato: o que todo backend pode presumir. */
    internal fun checkStructure(graph: ModelGraph) {
        val tensors = graph.tensors
        if (graph.operators.isEmpty() || graph.inputs.isEmpty() || graph.outputs.isEmpty()) reject("grafo sem operadores, entradas ou saídas")
        val ready = BooleanArray(tensors.size) { tensors[it].data != null }
        tensors.forEach { t ->
            t.data?.let { if (it.remaining() != t.spec.bytes) reject("${t.spec.name}: ${it.remaining()} bytes de dados, esperados ${t.spec.bytes}") }
        }
        fun define(index: Int, role: String) {
            if (index !in tensors.indices) reject("$role: tensor $index não existe")
            if (ready[index]) reject("$role: tensor $index definido mais de uma vez")
            ready[index] = true
        }
        graph.inputs.forEach { define(it, "entrada") }
        graph.operators.forEachIndexed { n, op ->
            op.inputs.forEach {
                if (it != -1 && it !in tensors.indices) reject("${op.code} $n: tensor $it não existe")
                if (it != -1 && !ready[it]) reject("${op.code} $n: tensor $it usado antes de ser calculado")
            }
            if (op.outputs.isEmpty()) reject("${op.code} $n: sem saída")
            op.outputs.forEach { define(it, "${op.code} $n") }
        }
        graph.outputs.forEach { if (it !in tensors.indices || !ready[it]) reject("saída: tensor $it não é calculado") }
    }
}

/** Acesso conferido a um flatbuffer. O orçamento de leitura limita a releitura do mesmo trecho por muitas referências. */
internal class FlatReader(source: ByteBuffer) {
    private val data: ByteBuffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val size: Int = data.capacity()
    private var budget = 8L * size + 1024

    fun at(offset: Long, length: Long): Int {
        if (offset < 0 || length < 0 || offset > size || length > size - offset) reject("deslocamento fora do arquivo")
        return offset.toInt()
    }

    fun spend(units: Long) {
        budget -= units
        if (budget < 0) reject("estrutura repetida além do tamanho do arquivo")
    }

    fun byte(p: Long): Byte = data.get(at(p, 1))
    fun u16(p: Long): Int = data.getShort(at(p, 2)).toInt() and 0xFFFF
    fun int(p: Long): Int = data.getInt(at(p, 4))
    fun long(p: Long): Long = data.getLong(at(p, 8))
    fun u32(p: Long): Long = int(p).toLong() and 0xFFFFFFFFL
    fun follow(p: Long): Long = p + u32(p)
    fun table(p: Long): FlatTable = FlatTable(this, p)

    /** Trecho somente leitura, sem cópia. */
    fun slice(p: Long, length: Long): ByteBuffer {
        val start = at(p, length)
        val view = data.duplicate()
        view.window(start, length.toInt())
        return view.slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    }
}

internal class FlatTable(private val r: FlatReader, private val position: Long) {
    private val vtable = position - r.int(position)
    private val vtableSize = r.u16(vtable)
    private val tableSize = r.u16(vtable + 2)

    init {
        r.spend(4)
        if (vtableSize < 4 || tableSize < 4) reject("tabela inválida")
        r.at(vtable, vtableSize.toLong())
        r.at(position, tableSize.toLong())
    }

    private fun field(slot: Int, length: Int): Long? {
        if (slot + 2 > vtableSize) return null
        val offset = r.u16(vtable + slot)
        if (offset == 0) return null
        if (offset + length > tableSize) reject("campo fora da tabela")
        return position + offset
    }

    fun byte(slot: Int): Byte = field(slot, 1)?.let(r::byte) ?: 0
    fun int(slot: Int, default: Int = 0): Int = field(slot, 4)?.let(r::int) ?: default
    fun long(slot: Int): Long = field(slot, 8)?.let(r::long) ?: 0
    fun float(slot: Int): Float = Float.fromBits(int(slot))
    fun table(slot: Int): FlatTable? = field(slot, 4)?.let { r.table(r.follow(it)) }
    fun vectorLength(slot: Int): Long = field(slot, 4)?.let { r.u32(r.follow(it)) } ?: 0

    /** Início dos elementos e quantidade; confere os limites antes de qualquer alocação. */
    private fun vector(slot: Int, width: Int): Pair<Long, Int>? {
        val start = r.follow(field(slot, 4) ?: return null)
        val count = r.u32(start)
        r.at(start + 4, count * width)
        return start + 4 to count.toInt()
    }

    private inline fun <T> list(slot: Int, width: Int, read: (Long) -> T): List<T> {
        val (start, count) = vector(slot, width) ?: return emptyList()
        r.spend(count.toLong())
        return List(count) { read(start + it.toLong() * width) }
    }

    fun ints(slot: Int): List<Int> = list(slot, 4) { r.int(it) }
    fun longs(slot: Int): List<Long> = list(slot, 8) { r.long(it) }
    fun floats(slot: Int): List<Float> = list(slot, 4) { Float.fromBits(r.int(it)) }

    fun tables(slot: Int, max: Int): List<FlatTable> {
        if (vectorLength(slot) > max) reject("mais de $max elementos em uma lista")
        return list(slot, 4) { r.table(r.follow(it)) }
    }

    fun string(slot: Int, max: Int): String {
        val (start, count) = vector(slot, 1) ?: return ""
        val length = minOf(count, max)
        r.spend(length.toLong())
        val raw = ByteArray(length)
        r.slice(start, length.toLong()).get(raw)
        return String(raw, Charsets.UTF_8)
    }

    /** null quando ausente ou vazio: no TFLite, dados vazios indicam tensor calculado. */
    fun blob(slot: Int): ByteBuffer? = vector(slot, 1)?.takeIf { it.second > 0 }?.let { (start, count) -> r.slice(start, count.toLong()) }
}
