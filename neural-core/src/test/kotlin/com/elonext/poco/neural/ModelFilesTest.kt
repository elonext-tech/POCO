package com.elonext.poco.neural

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.model.TfliteParser
import com.elonext.poco.neural.quantization.QuantizationAnalyzer
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class ModelFilesTest {
    @Test
    fun `catalogo confere com os arquivos`() {
        val models = TestModels.catalog.models
        assertEquals(models.size, models.map { it.id }.toSet().size)
        for (m in models) {
            assertEquals(m.sha256, TestModels.sha256(File(TestModels.dir, m.file).readBytes()))
            assertEquals(m.referencesSha256, TestModels.sha256(File(TestModels.dir, m.references).readBytes()))
            val quality = checkNotNull(m.quality)
            assertEquals(450, quality.samples)
            assertTrue(quality.value > 0.95f)
            m.baseline?.let { b -> assertEquals(Precision.FLOAT32, models.single { it.id == b }.precision) }
        }
        assertEquals(Precision.entries.toSet(), models.map { it.precision }.toSet())
    }

    @Test
    fun `grafo lido tem tipos, formas e opcoes do arquivo`() {
        val graph = TestModels.load("digits-cnn-int4").graph
        assertEquals(3, graph.schemaVersion)
        assertEquals(listOf(1, 8, 8, 1), graph.inputSpecs.single().shape)
        assertEquals(listOf(1, 10), graph.outputSpecs.single().shape)
        assertEquals(setOf("CONV_2D", "DEPTHWISE_CONV_2D", "FULLY_CONNECTED", "MAX_POOL_2D", "RESHAPE", "SOFTMAX"), graph.operatorCodes)
        assertTrue(graph.tensors.any { it.spec.type == ElementType.INT4 && (it.spec.quantization?.scales?.size ?: 0) > 1 })
        val conv = graph.operators.first { it.code == "CONV_2D" }
        assertEquals(1.0, conv.options["stride_w"])
        assertEquals(1.0, conv.options["fused_activation_function"])
        assertEquals(1.0, graph.operators.single { it.code == "SOFTMAX" }.options["beta"])
        assertTrue(graph.tensors.mapNotNull { it.data }.all { it.isReadOnly })
    }

    @Test
    fun `manifesto divergente do arquivo e recusado`() {
        val m = TestModels.catalog.models.first { it.id == "digits-cnn-fp32" }
        val bytes = TestModels.direct(TestModels.bytes(m.id))
        for (wrong in listOf(m.copy(precision = Precision.INT8), m.copy(format = "onnx"), m.copy(sizeBytes = m.sizeBytes + 1), m.copy(memoryMb = 0))) {
            expectError(NeuralErrorCode.MODEL_REJECTED) { ModelValidator.validate(wrong, bytes) }
        }
        ModelValidator.validate(m, bytes)
    }

    @Test
    fun `conteudos sem relacao com o formato sao recusados`() {
        for (bytes in listOf(ByteArray(0), ByteArray(7), ByteArray(4096), ByteArray(4096) { -1 }, "xxxxTFL3".toByteArray(), "PK zip qualquer".toByteArray())) {
            expectError(NeuralErrorCode.MODEL_REJECTED) { TfliteParser.parse(ByteBuffer.wrap(bytes)) }
        }
    }

    /**
     * Mutações dirigidas aos bytes de estrutura e aleatórias, mais truncamentos. O que ainda for aceito também precisa executar
     * no motor de referência ou ser recusado por ele com erro tipado.
     */
    @Test(timeout = 60_000)
    fun `arquivos adulterados so produzem erro tipado`() {
        val random = Random(20260201)
        val seeds = listOf("digits-mlp-int8", "digits-cnn-int4").map { TestModels.bytes(it) }
        var rejected = 0
        var opened = 0
        val started = System.nanoTime()
        repeat(24_000) { round ->
            val original = seeds[round % seeds.size]
            val bytes = if (round % 5 == 0) original.copyOf(random.nextInt(original.size)) else original.copyOf()
            if (round % 5 != 0) {
                val word = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                repeat(1 + random.nextInt(4)) {
                    // A estrutura fica nas pontas do arquivo; os pesos ocupam o meio.
                    val zone = minOf(4096, bytes.size)
                    val near = random.nextInt(zone)
                    val at = when (random.nextInt(3)) { 0 -> near; 1 -> bytes.size - 1 - near; else -> random.nextInt(bytes.size) }
                    when (random.nextInt(3)) {
                        0 -> bytes[at] = random.nextInt().toByte()
                        1 -> bytes[at] = (bytes[at].toInt() xor (1 shl random.nextInt(8))).toByte()
                        else -> if (at + 4 <= bytes.size) word.putInt(at, EXTREMES[random.nextInt(EXTREMES.size)])
                    }
                }
            }
            try {
                val graph = TfliteParser.parse(ByteBuffer.wrap(bytes))
                if (graph.tensors.sumOf { it.spec.bytes.toLong() } < 1 shl 20) {
                    fun zeros(specs: List<TensorSpec>) = specs.map { Tensor(it, ByteBuffer.allocate(it.bytes)) }
                    ReferenceCpuBackend().open(TestModels.wrap(graph, bytes), SessionOptions()).use { it.run(zeros(graph.inputSpecs), zeros(graph.outputSpecs)) }
                    opened++
                }
            } catch (e: NeuralException) {
                assertTrue(e.message, e.error.code in setOf(NeuralErrorCode.MODEL_REJECTED, NeuralErrorCode.OPERATOR_UNSUPPORTED, NeuralErrorCode.BACKEND_FAILED))
                rejected++
            } catch (e: Throwable) {
                throw AssertionError("rodada $round: ${e.javaClass.name}: ${e.message}", e)
            }
        }
        val seconds = (System.nanoTime() - started) / 1e9
        println("adulteração: 24000 arquivos, $rejected recusados, $opened executados, ${"%.1f".format(seconds)} s")
        assertTrue("$rejected", rejected > 8_000)
        assertTrue("$seconds s", seconds < 15)
    }

    @Test
    fun `referencias truncadas, de outro modelo ou adulteradas sao recusadas`() {
        val graph = TestModels.load("digits-cnn-int8").graph
        val bytes = File(TestModels.dir, "digits-cnn-int8.ref").readBytes()
        assertEquals(24, ReferenceSets.parse(ByteBuffer.wrap(bytes), graph).size)
        val other = File(TestModels.dir, "digits-cnn-fp32.ref").readBytes()
        val broken = listOf(ByteArray(0), bytes.copyOf(bytes.size - 1), bytes + 0, bytes.copyOf(19), other) +
            listOf(0, 8, 11, 12, 16, 20, 24).map { at -> bytes.copyOf().also { it[at] = 0x7F } }
        broken.forEachIndexed { i, b ->
            try {
                ReferenceSets.parse(ByteBuffer.wrap(b), graph)
                fail("caso $i aceito")
            } catch (e: NeuralException) {
                assertEquals(NeuralErrorCode.MODEL_REJECTED, e.error.code)
            }
        }
    }

    @Test
    fun `variantes sao comparadas por medicao e perda desconhecida nao e aceita`() {
        val models = TestModels.catalog.models.map(TestModels::load)
        val reports = QuantizationAnalyzer.analyze(models).associateBy { it.id }
        assertEquals(setOf("digits-cnn-fp16", "digits-cnn-int8", "digits-cnn-int4", "digits-mlp-int8"), reports.keys)
        reports.values.forEach {
            assertTrue(it.id, it.sizeReduction > 0.4f)
            assertTrue(it.id, it.constantBytes < it.baselineConstantBytes)
            assertTrue(it.id, it.acceptable(0.005f))
        }
        assertTrue(reports.getValue("digits-cnn-int4").sizeBytes < reports.getValue("digits-cnn-int8").sizeBytes)
        val base = models.first { it.manifest.id == "digits-cnn-fp32" }
        val int8 = models.first { it.manifest.id == "digits-cnn-int8" }
        val quality = checkNotNull(int8.manifest.quality)
        fun drop(q: com.elonext.poco.neural.contracts.MeasuredQuality?) =
            QuantizationAnalyzer.compare(int8.manifest.copy(quality = q), int8.graph, base.manifest, base.graph)
        for (unknown in listOf(null, quality.copy(value = Float.NaN), quality.copy(samples = 10), quality.copy(metric = "outra"))) {
            assertNull(drop(unknown).qualityDrop)
            assertFalse(drop(unknown).acceptable(1f))
        }
        assertFalse(drop(quality.copy(value = 0.9f)).acceptable(0.05f))
    }

    /** O Android 8.1 não tem ByteBuffer.clear/position/limit/flip que devolvem ByteBuffer; o descritor denuncia o uso no bytecode. */
    @Test
    fun `leitor e tensores nao usam metodos de buffer ausentes no Android 8_1`() {
        val classes = listOf("model/FlatReader", "tensor/TensorManager", "tensor/TensorConversionsKt", "tensor/BuffersKt", "reference/Value")
        for (name in classes) {
            val code = checkNotNull(javaClass.getResourceAsStream("/com/elonext/poco/neural/$name.class")) { name }.use { it.readBytes() }.toString(Charsets.ISO_8859_1)
            assertFalse(name, Regex("(clear|flip|rewind|mark|reset).{3}\\(\\)Ljava/nio/ByteBuffer;", RegexOption.DOT_MATCHES_ALL).containsMatchIn(code))
            assertFalse(name, Regex("(position|limit).{3}\\(I\\)Ljava/nio/ByteBuffer;", RegexOption.DOT_MATCHES_ALL).containsMatchIn(code))
        }
    }

    private companion object {
        val EXTREMES = intArrayOf(0, -1, 1, Int.MAX_VALUE, Int.MIN_VALUE, 0x10000, 0x7FFF, 255, 4, 1 shl 28)
    }
}
