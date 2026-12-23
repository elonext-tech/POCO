package com.elonext.poco.neural

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.precision.PrecisionValidator
import com.elonext.poco.neural.reference.BasicDotKernel
import com.elonext.poco.neural.reference.DotKernel
import com.elonext.poco.neural.reference.Multiplier
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.tensor.toFloats
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class ReferenceCpuBackendTest {
    private val backend = ReferenceCpuBackend()

    private fun LoadedModel.inputs(case: Int = 0) = graph.inputSpecs.zip(references[case].inputs) { spec, bytes -> Tensor(spec, bytes) }
    private fun LoadedModel.outputs() = graph.outputSpecs.map { Tensor(it, ByteBuffer.allocateDirect(it.bytes)) }

    @Test
    fun `todos os modelos do catalogo ficam dentro da tolerancia do runtime oficial`() {
        assertEquals(6, TestModels.catalog.models.size)
        for (manifest in TestModels.catalog.models) {
            val model = TestModels.load(manifest)
            backend.open(model, SessionOptions()).use { session ->
                val report = PrecisionValidator.evaluate(model, session)
                println("${manifest.id}: erro máximo ${report.maxAbsoluteError}, médio ${report.meanError}, concordância ${report.agreement}")
                assertTrue("${manifest.id}: ${report.reason}", report.accepted)
                assertEquals(24, report.cases)
                // Em ponto flutuante a referência precisa ser muito mais exata do que o limite geral do modelo.
                if (manifest.precision.name.startsWith("FLOAT")) assertTrue("${manifest.id}: ${report.maxAbsoluteError}", report.maxAbsoluteError < 1e-5f)
            }
        }
    }

    /** Em 8 bits a exigência é igualdade; só as funções que o runtime aproxima por ponto fixo podem diferir em um passo. */
    @Test
    fun `cada operador reproduz o interpretador oficial`() {
        val problems = ArrayList<String>()
        for (name in TestModels.operators) {
            val model = TestModels.operator(name)
            assertEquals(name, emptySet<String>(), backend.unsupported(model.graph))
            val approximate = listOf("softmax", "logistic", "mean").any { name.startsWith(it) }
            var worst = 0.0
            backend.open(model, SessionOptions()).use { session ->
                for (case in model.references.indices) {
                    val out = model.outputs()
                    session.run(model.inputs(case), out)
                    out.zip(model.references[case].outputs) { got, bytes ->
                        val want = Tensor(got.spec, bytes)
                        if (got.spec.type == ElementType.INT8) {
                            for (i in 0 until got.spec.bytes) worst = maxOf(worst, abs(got.data.get(i) - want.data.get(i)).toDouble())
                        } else {
                            got.toFloats().zip(want.toFloats()) { a, b -> worst = maxOf(worst, abs(a - b).toDouble()) }
                        }
                    }
                }
            }
            val step = model.graph.tensors.mapNotNull { t -> t.spec.quantization?.scales?.singleOrNull() }.maxOrNull() ?: 0f
            val limit = when {
                name.endsWith("int8") -> if (approximate) 1.0 else 0.0
                name.endsWith("float_io") -> if (approximate) step.toDouble() else 1e-6
                else -> 1e-5
            }
            if (worst > limit) problems += "$name: $worst > $limit"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `a prova de execucao lista cada operador e a rotina usada`() {
        val model = TestModels.load("digits-cnn-int8")
        val session = backend.open(model, SessionOptions())
        assertEquals(PlacementEvidence.NONE, session.placement.evidence)
        session.run(model.inputs(), model.outputs())
        val placement = session.placement
        assertEquals(PlacementEvidence.ENGINE_TRACE, placement.evidence)
        assertEquals(setOf(Backend.CPU_BASIC), placement.effective)
        assertEquals(model.graph.operators.map { it.code }, placement.operators?.map { it.operator })
        assertEquals(setOf("CONV_2D", "FULLY_CONNECTED"), placement.operators?.filter { it.kernel == "kotlin" }?.map { it.operator }?.toSet())
    }

    @Test
    fun `a rotina de produto escalar recebida e usada nos modelos inteiros e hibridos`() {
        var calls = 0
        val counting = object : DotKernel {
            override val name = "contador"
            override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int {
                calls++
                return BasicDotKernel.dot(a, aOffset, b, bOffset, length)
            }
        }
        for (id in listOf("digits-cnn-int8", "digits-cnn-int4", "digits-mlp-int8")) {
            calls = 0
            val model = TestModels.load(id)
            val session = ReferenceCpuBackend(counting).open(model, SessionOptions())
            session.run(model.inputs(), model.outputs())
            assertTrue(id, calls > 0)
            assertTrue(id, session.placement.operators.orEmpty().any { it.kernel == "contador" })
        }
    }

    @Test
    fun `cancelar interrompe no meio e a sessao continua utilizavel`() {
        val model = TestModels.load("digits-cnn-int8")
        lateinit var stop: () -> Unit
        var calls = 0
        val kernel = object : DotKernel {
            override val name = "cancela"
            override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int {
                if (++calls == 10) stop()
                return BasicDotKernel.dot(a, aOffset, b, bOffset, length)
            }
        }
        val session = ReferenceCpuBackend(kernel).open(model, SessionOptions())
        stop = { assertTrue(session.cancel()) }
        assertThrows(CancellationException::class.java) { session.run(model.inputs(), model.outputs()) }
        assertEquals("parou logo após o pedido", 10, calls)
        val out = model.outputs()
        session.run(model.inputs(), out)
        assertTrue(PrecisionValidator.evaluate(model, session).accepted)
    }

    @Test
    fun `entradas invalidas e sessao encerrada sao recusadas com erro tipado`() {
        val model = TestModels.load("digits-cnn-fp32")
        val other = TestModels.load("digits-cnn-int8")
        val session = backend.open(model, SessionOptions())
        expectError(NeuralErrorCode.INPUT_INVALID) { session.run(emptyList(), model.outputs()) }
        expectError(NeuralErrorCode.INPUT_INVALID) { session.run(other.inputs(), model.outputs()) }
        expectError(NeuralErrorCode.INPUT_INVALID) { session.run(model.inputs(), other.outputs()) }
        val readOnly = model.outputs().map { Tensor(it.spec, it.data.asReadOnlyBuffer()) }
        expectError(NeuralErrorCode.INPUT_INVALID) { session.run(model.inputs(), readOnly) }
        session.close()
        expectError(NeuralErrorCode.BACKEND_FAILED) { session.run(model.inputs(), model.outputs()) }
    }

    @Test
    fun `a posicao dos buffers do chamador nao muda`() {
        val model = TestModels.load("digits-mlp-fp32")
        val input = model.inputs()
        val output = model.outputs()
        input[0].data.position(3)
        output[0].data.position(5)
        backend.open(model, SessionOptions()).use { it.run(input, output) }
        assertEquals(3, input[0].data.position())
        assertEquals(5, output[0].data.position())
    }

    @Test
    fun `NaN na entrada aparece na saida e nunca vira um resultado normal`() {
        for (id in listOf("digits-mlp-fp32", "digits-cnn-int4")) {
            val model = TestModels.load(id)
            val spec = model.graph.inputSpecs[0]
            val data = ByteBuffer.allocateDirect(spec.bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until spec.elements) data.putFloat(4 * i, Float.NaN)
            val out = model.outputs()
            backend.open(model, SessionOptions()).use { it.run(listOf(Tensor(spec, data)), out) }
            assertTrue(id, out[0].toFloats().any { it.isNaN() })
        }
    }

    @Test
    fun `operador fora da lista e dimensoes incoerentes sao recusados na abertura`() {
        val model = TestModels.load("digits-cnn-fp32")
        fun change(edit: (GraphOperator) -> GraphOperator): LoadedModel {
            val g = model.graph
            return LoadedModel(model.manifest, model.bytes, ModelGraph(g.schemaVersion, g.tensors, g.operators.map(edit), g.inputs, g.outputs), model.references)
        }
        val unknown = change { if (it.code == "SOFTMAX") it.copy(code = "LSTM") else it }
        assertEquals(setOf("LSTM"), backend.unsupported(unknown.graph))
        expectError(NeuralErrorCode.OPERATOR_UNSUPPORTED) { backend.open(unknown, SessionOptions()) }
        for (stride in listOf(0.0, 3.0, 1e9)) {
            val broken = change { if (it.code == "CONV_2D") it.copy(options = it.options + ("stride_w" to stride)) else it }
            expectError(NeuralErrorCode.MODEL_REJECTED) { backend.open(broken, SessionOptions()) }
        }
    }

    @Test
    fun `duas sessoes do mesmo modelo nao compartilham estado`() {
        val model = TestModels.load("digits-cnn-int8")
        val a = backend.open(model, SessionOptions())
        val b = backend.open(model, SessionOptions())
        val expected = model.outputs()
        val again = model.outputs()
        a.run(model.inputs(0), expected)
        b.run(model.inputs(1), model.outputs())
        a.run(model.inputs(0), again)
        assertArrayEquals(expected[0].toFloats(), again[0].toFloats(), 0f)
        assertFalse(expected[0].toFloats().all { it == 0f })
    }

    @Test
    fun `multiplicador de ponto fixo fica a no maximo uma unidade do valor real`() {
        val random = java.util.Random(7)
        repeat(20_000) {
            val real = Math.scalb(0.5 + random.nextDouble() / 2, -random.nextInt(24))
            val x = random.nextInt(1 shl 24) - (1 shl 23)
            assertTrue(abs(Multiplier(real).apply(x) - real * x) <= 1.0)
            assertTrue(abs(Multiplier(real).applyOnce(x) - real * x) <= 0.51)
        }
        assertEquals(0, Multiplier(0.0).apply(1000))
        assertEquals(1000, Multiplier(1.0).apply(1000))
        assertEquals(-4000, Multiplier(4.0).apply(-1000))
    }
}
