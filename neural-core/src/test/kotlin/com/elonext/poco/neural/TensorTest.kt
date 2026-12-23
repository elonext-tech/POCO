package com.elonext.poco.neural

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.QuantizationParams
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.precision.PrecisionReport
import com.elonext.poco.neural.precision.PrecisionValidator
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.tensor.TensorManager
import com.elonext.poco.neural.tensor.floatToHalf
import com.elonext.poco.neural.tensor.halfToFloat
import com.elonext.poco.neural.tensor.toFloats
import com.elonext.poco.neural.tensor.writeFloats
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.abs

class TensorTest {
    private fun tensor(type: ElementType, shape: List<Int>, q: QuantizationParams? = null) =
        TensorSpec("t", type, shape, q).let { Tensor(it, ByteBuffer.allocateDirect(it.bytes)) }

    private fun roundTrip(type: ElementType, values: FloatArray, q: QuantizationParams? = null, shape: List<Int> = listOf(values.size)) =
        tensor(type, shape, q).apply { writeFloats(values) }.toFloats()

    @Test
    fun `conversao de meia precisao coincide com a do JDK em todos os valores`() {
        for (i in 0..0xFFFF) {
            val expected = java.lang.Float.float16ToFloat(i.toShort())
            val got = halfToFloat(i.toShort())
            if (expected.isNaN()) assertTrue(got.isNaN()) else assertEquals(expected.toRawBits(), got.toRawBits())
        }
        val random = Random(3)
        repeat(500_000) {
            // Metade em toda a faixa do float, metade perto da faixa da meia precisão.
            val v = if (it % 2 == 0) Float.fromBits(random.nextInt()) else (random.nextGaussian() * Math.scalb(1.0, random.nextInt(44) - 26)).toFloat()
            if (!v.isNaN()) assertEquals("$v", java.lang.Float.floatToFloat16(v), floatToHalf(v))
        }
    }

    @Test
    fun `quantizacao erra no maximo meio passo e satura nas pontas`() {
        val random = Random(5)
        for ((type, low, high) in listOf(Triple(ElementType.INT4, -8, 7), Triple(ElementType.INT8, -128, 127), Triple(ElementType.UINT8, 0, 255), Triple(ElementType.INT16, -32768, 32767))) {
            val scale = 0.03f
            val zero = if (type == ElementType.INT16) 0L else 3L
            val q = QuantizationParams(listOf(scale), listOf(zero))
            val min = scale * (low - zero)
            val max = scale * (high - zero)
            val values = FloatArray(999) { min + random.nextFloat() * (max - min) }
            roundTrip(type, values, q).zip(values.toList()) { a, b -> assertTrue("$type $a $b", abs(a - b) <= scale / 2 + 1e-3f * scale + 1e-5f * abs(b)) }
            val ends = roundTrip(type, floatArrayOf(-1e30f, 1e30f, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY), q)
            assertArrayEquals(floatArrayOf(min, max, min, max), ends, 1e-3f)
        }
    }

    @Test
    fun `cada canal usa a propria escala`() {
        val q = QuantizationParams(listOf(1f, 10f), listOf(0L, 5L), axis = 1)
        val t = tensor(ElementType.INT8, listOf(2, 2, 2), q)
        t.writeFloats(floatArrayOf(1f, 2f, 10f, 20f, 3f, 4f, 30f, 40f))
        assertArrayEquals(byteArrayOf(1, 2, 6, 7, 3, 4, 8, 9), ByteArray(8) { t.data.get(it) })
        assertArrayEquals(floatArrayOf(1f, 2f, 10f, 20f, 3f, 4f, 30f, 40f), t.toFloats(), 0f)
    }

    @Test
    fun `quatro bits ocupam meio byte com o primeiro valor na parte baixa`() {
        val t = tensor(ElementType.INT4, listOf(3))
        t.writeFloats(floatArrayOf(-1f, 7f, -8f))
        assertEquals(2, t.spec.bytes)
        assertEquals(0x7F.toByte(), t.data.get(0))
        assertEquals(0x08.toByte(), t.data.get(1))
        assertArrayEquals(floatArrayOf(-1f, 7f, -8f), t.toFloats(), 0f)
    }

    @Test
    fun `NaN e tamanhos errados sao recusados sem escrever nada`() {
        val t = tensor(ElementType.INT8, listOf(2))
        expectError(NeuralErrorCode.INPUT_INVALID) { t.writeFloats(floatArrayOf(5f, Float.NaN)) }
        assertEquals(0.toByte(), t.data.get(0))
        expectError(NeuralErrorCode.INPUT_INVALID) { t.writeFloats(FloatArray(3)) }
        expectError(NeuralErrorCode.INPUT_INVALID) { Tensor(t.spec, t.data.asReadOnlyBuffer()).writeFloats(FloatArray(2)) }
        assertTrue(roundTrip(ElementType.FLOAT16, floatArrayOf(Float.NaN))[0].isNaN())
        assertEquals(65504f, roundTrip(ElementType.FLOAT16, floatArrayOf(1e9f))[0])
        assertArrayEquals(floatArrayOf(-3f, 2f), roundTrip(ElementType.INT64, floatArrayOf(-2.5f, 2.4f)), 0f)
        assertArrayEquals(floatArrayOf(1f, 0f), roundTrip(ElementType.BOOL, floatArrayOf(0.2f, 0f)), 0f)
    }

    @Test
    fun `buffers sao reaproveitados zerados e devolucao dupla e recusada`() {
        val manager = TensorManager(1000)
        val spec = TensorSpec("t", ElementType.INT8, listOf(600))
        val first = manager.acquire(spec)
        first.writeFloats(FloatArray(600) { 7f })
        assertEquals(600L, manager.inUseBytes)
        manager.release(first)
        assertEquals(0L, manager.inUseBytes)
        assertEquals(600L, manager.pooledBytes)
        expectError(NeuralErrorCode.INPUT_INVALID) { manager.release(first) }
        val second = manager.acquire(spec)
        assertEquals(0L, manager.pooledBytes)
        assertTrue("dados do pedido anterior", second.toFloats().all { it == 0f })
        val third = manager.acquire(spec)
        manager.release(second)
        manager.release(third)
        assertEquals("o limite de reserva vale", 600L, manager.pooledBytes)
        manager.trim()
        assertEquals(0L, manager.pooledBytes)
    }

    @Test
    fun `falta de memoria devolve as reservas, tenta de novo e so entao falha`() {
        var free = 1000
        // Simula o limite do aparelho: a reserva só volta quando o gerenciador solta os buffers.
        lateinit var manager: TensorManager
        manager = TensorManager(10_000) { size ->
            val held = manager.pooledBytes + manager.inUseBytes
            if (held + size > free) throw OutOfMemoryError("simulado")
            ByteBuffer.allocateDirect(size)
        }
        fun spec(n: Int) = TensorSpec("t", ElementType.INT8, listOf(n))
        manager.release(manager.acquire(spec(700)))
        assertEquals(700L, manager.pooledBytes)
        val big = manager.acquire(spec(900))
        assertEquals(0L, manager.pooledBytes)
        expectError(NeuralErrorCode.MEMORY_EXHAUSTED) { manager.acquire(spec(200)) }
        assertEquals("a falha não conta como uso", 900L, manager.inUseBytes)
        manager.release(big)
        free = 0
        assertEquals(900, manager.acquire(spec(900)).spec.bytes)
    }

    @Test
    fun `quantidade, tipo, forma e quantizacao sao conferidos`() {
        val manager = TensorManager(0)
        val q = QuantizationParams(listOf(1f), listOf(0L))
        val want = listOf(TensorSpec("x", ElementType.INT8, listOf(1, 4), q))
        manager.check(want, listOf(tensor(ElementType.INT8, listOf(1, 4), q)))
        val wrong = listOf(
            emptyList(),
            listOf(tensor(ElementType.UINT8, listOf(1, 4), q)),
            listOf(tensor(ElementType.INT8, listOf(4, 1), q)),
            listOf(tensor(ElementType.INT8, listOf(1, 4), QuantizationParams(listOf(2f), listOf(0L)))),
            listOf(tensor(ElementType.INT8, listOf(1, 4))),
        )
        wrong.forEach { expectError(NeuralErrorCode.INPUT_INVALID) { manager.check(want, it) } }
    }

    @Test
    fun `validacao recusa saida errada, vazia ou nao finita`() {
        val model = TestModels.load("digits-cnn-fp32")
        class Fake(val real: InferenceSession?, val edit: (FloatArray) -> Unit) : InferenceSession {
            override val placement: Placement get() = error("não usado")
            override fun cancel() = false
            override fun close() = Unit
            override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
                real?.run(inputs, outputs)
                outputs[0].writeFloats(outputs[0].toFloats().also(edit))
            }
        }
        val good = ReferenceCpuBackend().open(model, SessionOptions())
        fun check(real: InferenceSession?, edit: (FloatArray) -> Unit) = PrecisionValidator.evaluate(model, Fake(real, edit))
        assertTrue(check(good) {}.accepted)
        assertEquals(3, PrecisionValidator.evaluate(model, good, 3).cases)
        assertFalse("não escreveu a saída", check(null) {}.accepted)
        assertFalse(check(good) { it[0] += 0.01f }.accepted)
        assertFalse(check(good) { it.reverse() }.accepted)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY)) {
            val report = check(good) { it[3] = bad }
            assertFalse(report.accepted || report.finite)
            assertEquals(report, Json.decodeFromString<PrecisionReport>(Json.encodeToString(PrecisionReport.serializer(), report)))
        }
        val failed = PrecisionValidator.failed("motivo")
        assertEquals(failed, Json.decodeFromString<PrecisionReport>(Json.encodeToString(PrecisionReport.serializer(), failed)))
        assertFalse(failed.accepted)
    }
}
