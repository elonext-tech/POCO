package com.elonext.poco.neural.audit

import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.model.TfliteParser
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.ModelCatalog
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** Mutação com semente fixa: toda recusa precisa ser tipada, e nenhuma entrada pode travar ou reservar memória sem limite. */
class AuditFuzzTest {
    private val files = MODELS.listFiles()!!.filter { it.extension == "tflite" }.sorted()
    private val extreme = intArrayOf(0, 1, -1, 2, 4, 127, 128, 255, 256, 65535, Int.MAX_VALUE, Int.MIN_VALUE, 0x7FFFFFF0, 1 shl 28, 1 shl 20)

    private fun mutate(source: ByteArray, r: Random): ByteArray {
        val b = if (r.nextInt(8) == 0) source.copyOf(r.nextInt(source.size + 1)) else source.copyOf()
        if (b.size < 8) return b
        val view = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        // A estrutura ocupa pouco espaço perto do início e do fim; os pesos ficam no meio.
        fun position() = when (r.nextInt(3)) { 0 -> r.nextInt(minOf(b.size, 1024)); 1 -> b.size - 1 - r.nextInt(minOf(b.size, 6144)); else -> r.nextInt(b.size) }
        repeat(1 + r.nextInt(4)) {
            val p = position()
            when (r.nextInt(4)) {
                0 -> b[p] = r.nextInt().toByte()
                1 -> if (p + 4 <= b.size) view.putInt(p, extreme[r.nextInt(extreme.size)])
                2 -> if (p + 2 <= b.size) view.putShort(p, r.nextInt().toShort())
                else -> { val n = r.nextInt(1, 32); val q = position(); if (p + n <= b.size && q + n <= b.size) b.copyInto(b, p, q, q + n) }
            }
        }
        return b
    }

    private fun parse(b: ByteArray): ModelGraph? = try {
        TfliteParser.parse(ByteBuffer.wrap(b))
    } catch (e: NeuralException) {
        assertTrue(e.error.code == NeuralErrorCode.MODEL_REJECTED); null
    }

    @Test(timeout = 30_000) fun `parser recusa mutacoes sempre com erro tipado`() {
        val r = Random(20261223)
        val sources = files.map { it.readBytes() }
        var accepted = 0; var slowest = 0L
        repeat(30_000) { n ->
            val b = mutate(sources[n % sources.size], r)
            val t = System.nanoTime()
            try { if (parse(b) != null) accepted++ } catch (e: Throwable) { throw AssertionError("mutacao $n de ${files[n % files.size].name}: $e", e) }
            slowest = maxOf(slowest, System.nanoTime() - t)
        }
        println("AUDITORIA fuzz do parser: 30000 mutacoes, $accepted aceitas, mais lenta ${slowest / 1000} us")
        assertTrue(accepted in 1 until 30_000); assertTrue("$slowest ns", slowest < 1_000_000_000)
    }

    @Test(timeout = 10_000) fun `bytes aleatorios com assinatura valida nunca escapam`() {
        val r = Random(7)
        repeat(30_000) {
            val b = r.nextBytes(r.nextInt(8, 400))
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 0x334C4654).putInt(0, r.nextInt(0, b.size))
            parse(b)
        }
    }

    /** O que passa pelo parser e pelo teto de memória precisa abrir e executar, ou falhar sem erro de índice. */
    @Test(timeout = 40_000) fun `grafo mutado aceito nao le fora dos limites na CPU de referencia`() {
        val r = Random(99); val backend = ReferenceCpuBackend(); val base = loaded("digits-mlp-fp32").manifest
        val problems = sortedMapOf<String, Int>(); var executed = 0
        val sources = files.map { it.readBytes() }
        val end = System.nanoTime() + 15_000_000_000
        var n = 0
        while (n < 12_000 && System.nanoTime() < end) {
            val b = mutate(sources[n++ % sources.size], r)
            val graph = parse(b) ?: continue
            if (ModelValidator.memoryBytes(graph) > 8 shl 20 || backend.unsupported(graph).isNotEmpty()) continue
            val stop = System.nanoTime()
            try {
                backend.open(LoadedModel(base, ByteBuffer.wrap(b), graph, emptyList()), SessionOptions()).use { s ->
                    fun tensors(specs: List<com.elonext.poco.neural.contracts.TensorSpec>) = specs.map { Tensor(it, ByteBuffer.allocateDirect(it.bytes)) }
                    s.run(tensors(graph.inputSpecs), tensors(graph.outputSpecs)); executed++
                }
            } catch (_: NeuralException) {
            } catch (e: Throwable) {
                val at = e.stackTrace.firstOrNull { "poco.neural" in it.className }
                if (e !is ArithmeticException || "NaN" !in e.message.orEmpty()) problems.merge("${e.javaClass.simpleName} em ${at?.fileName}:${at?.lineNumber} (${e.message?.take(60)})", 1, Int::plus)
            }
            if (System.nanoTime() - stop > 3_000_000_000) problems.merge("execucao acima de 3 s", 1, Int::plus)
        }
        println("AUDITORIA fuzz da execucao: $n mutacoes, $executed executadas, problemas $problems")
        assertTrue(problems.toString(), problems.isEmpty()); assertTrue(executed > 50)
    }

    @Test(timeout = 10_000) fun `referencias mutadas sao recusadas com erro tipado`() {
        val r = Random(5)
        for (f in files) {
            val graph = TfliteParser.parse(ByteBuffer.wrap(f.readBytes())); val ref = File(f.path.replace(".tflite", ".ref")).readBytes()
            repeat(2_000) {
                val b = ref.copyOf(if (it % 3 == 0) r.nextInt(ref.size) else ref.size)
                if (b.size >= 32) ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(r.nextInt(0, 28), extreme[r.nextInt(extreme.size)])
                try { ReferenceSets.parse(ByteBuffer.wrap(b), graph) } catch (e: NeuralException) { assertTrue(e.error.code == NeuralErrorCode.MODEL_REJECTED) }
            }
        }
    }

    @Test(timeout = 20_000) fun `catalogo mutado so passa com nomes simples e campos validos`() {
        val r = Random(11); val source = File(MODELS, "catalog.json").readText(); var accepted = 0
        val pieces = listOf("../", "/", "\\", "\u0000", "..", "1e999", "-1", "NaN", "null", "{", "[", "\"", "9".repeat(40), "\\u0000", "true", "")
        repeat(6_000) { n ->
            val p = r.nextInt(source.length); val cut = r.nextInt(0, 6)
            val text = source.substring(0, p) + pieces[r.nextInt(pieces.size)] + source.substring(minOf(source.length, p + cut))
            try {
                for (m in ModelCatalog.parse(text.toByteArray()).models) {
                    for (name in listOf(m.file, m.references)) assertTrue(name, '/' !in name && '\\' !in name && ".." !in name && '\u0000' !in name && name.isNotBlank())
                    assertTrue(m.sizeBytes > 0 && m.memoryMb > 0 && m.license.isNotBlank() && m.source.isNotBlank() && m.file.endsWith(".tflite"))
                }
                accepted++
            } catch (e: NeuralException) {
                assertTrue(e.error.code == NeuralErrorCode.MODEL_UNTRUSTED)
            } catch (e: Exception) { throw AssertionError("mutacao $n: $e", e) }
        }
        ModelCatalog.parse(source.toByteArray()); println("AUDITORIA fuzz do catalogo: 6000 mutacoes, $accepted aceitas")
        // Aninhamento profundo não pode estourar a pilha.
        try { ModelCatalog.parse("[".repeat(500_000).toByteArray()) } catch (_: NeuralException) { }
        try { ModelCatalog.parse(("{\"schemaVersion\":1,\"version\":\"1\",\"models\":" + "[".repeat(500_000)).toByteArray()) } catch (_: NeuralException) { }
    }
}
