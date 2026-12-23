package com.elonext.poco.neural.audit

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

/** Confere os seis modelos com leitura própria do .ref e do catálogo, sem o validador nem as conversões do engine. */
class AuditNumericTest {
    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test(timeout = 20_000) fun `os seis modelos reproduzem o gabarito oficial dentro da tolerancia`() {
        val catalog = Json.parseToJsonElement(File(MODELS, "catalog.json").readText()).jsonObject.getValue("models").jsonArray
        assertEquals(6, catalog.size)
        for (entry in catalog) {
            val m = entry.jsonObject
            fun text(k: String) = m.getValue(k).jsonPrimitive.content
            val limit = m.getValue("tolerance").jsonObject.mapValues { it.value.jsonPrimitive.float }
            val file = File(MODELS, text("references"))
            assertEquals(text("sha256"), sha(File(MODELS, text("file")))); assertEquals(text("referencesSha256"), sha(file))
            val ref = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("NEREF1", String(ByteArray(8).also { ref.get(it) }, Charsets.US_ASCII).trimEnd('\u0000'))
            val cases = ref.getInt(); assertEquals(24, cases); assertEquals(1, ref.getInt()); assertEquals(1, ref.getInt())
            val inSize = ref.getInt(); val outSize = ref.getInt()
            val model = loaded(text("id"))
            val inSpec = model.graph.inputSpecs.single(); val outSpec = model.graph.outputSpecs.single()
            val quantized = outSpec.type == ElementType.INT8
            // Softmax INT8 do TFLite tem quantização fixa; qualquer outra indica leitura errada do arquivo.
            if (quantized) { assertEquals(1f / 256, outSpec.quantization!!.scales.single(), 0f); assertEquals(-128L, outSpec.quantization.zeroPoints.single()) }
            fun real(b: ByteBuffer, i: Int) = if (quantized) (b.get(i) + 128) / 256f else b.getFloat(4 * i)
            var worst = 0f; var sum = 0.0; var same = 0; var identical = 0
            ReferenceCpuBackend().open(model, SessionOptions()).use { session ->
                repeat(cases) {
                    val x = ByteArray(inSize).also { ref.get(it) }; val y = ByteBuffer.wrap(ByteArray(outSize).also { ref.get(it) }).order(ByteOrder.LITTLE_ENDIAN)
                    val out = ByteBuffer.allocateDirect(outSize).order(ByteOrder.LITTLE_ENDIAN)
                    session.run(listOf(Tensor(inSpec, ByteBuffer.wrap(x))), listOf(Tensor(outSpec, out)))
                    for (i in 0 until 10) { val e = abs(real(out, i) - real(y, i)); assertTrue(e.isFinite()); worst = maxOf(worst, e); sum += e }
                    if ((0 until 10).maxBy { real(out, it) } == (0 until 10).maxBy { real(y, it) }) same++
                    if ((0 until outSize).all { out.get(it) == y.get(it) }) identical++
                }
            }
            println("AUDITORIA ${text("id")}: max=$worst medio=${sum / (cases * 10)} classe=$same/$cases bytes identicos=$identical/$cases")
            assertTrue("${text("id")} max $worst", worst <= limit.getValue("maxAbsoluteError"))
            assertTrue("${text("id")} medio", sum / (cases * 10) <= limit.getValue("maxMeanError"))
            assertTrue("${text("id")} classe $same", same.toFloat() / cases >= limit.getValue("minAgreement"))
        }
    }
}
