package com.elonext.poco.voice.onnx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.math.abs
import kotlin.math.sqrt

@Category(RealModel::class)
class OtherModelsTest {
    @Test fun sileroSilenceAndReset() {
        val silence = FloatArray(512)
        SileroDetector(Lab.models.resolve("silero/silero_vad.onnx")).use { vad ->
            val initial = vad.probability(silence)
            repeat(100) {
                org.junit.Assert.assertTrue(vad.probability(silence) in 0f..0.1f)
            }
            vad.reset()
            org.junit.Assert.assertEquals(initial, vad.probability(silence), 0.000005f)
        }
    }

    @Test fun `Silero igual ao onnxruntime de referencia e reinicia limpo`() {
        SileroDetector(Lab.models.resolve("silero/silero_vad.onnx")).use { vad ->
            for ((name, text) in Reference.of("silero")) {
                val expected = Reference.vector(text)
                val audio = Reference.audio(name)
                repeat(2) {
                    vad.reset()
                    val worst = expected.indices.maxOf { abs(vad.probability(audio.copyOfRange(it * 512, it * 512 + 512)) - expected[it]) }
                    println("Silero ${expected.size} quadros, maior diferença $worst, com fala ${expected.count { it > 0.5f }}")
                    assertTrue("diferença $worst", worst < 0.001)
                }
                assertTrue(expected.count { it > 0.5f } > expected.size / 3)
            }
            vad.reset()
            assertTrue(vad.probability(FloatArray(512)) < 0.1f)
            vad.close()
            vad.close()
            assertThrows(IllegalStateException::class.java) { vad.probability(FloatArray(512)) }
        }
    }

    @Test fun `CAM++ igual ao sherpa`() {
        CampPlusEncoder("campplus", Lab.models.resolve("spk/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")).use { e ->
            for ((name, text) in Reference.of("campplus")) {
                val expected = Reference.vector(text)
                val got = e.encode(Reference.audio(name))!!
                val cosine = expected.indices.sumOf { (expected[it] * got.values[it]).toDouble() }
                println("CAM++ cosseno com a referência %.6f".format(cosine))
                assertEquals(1.0, sqrt(got.values.sumOf { (it * it).toDouble() }), 1e-4)
                assertTrue("cosseno=$cosine", cosine > 0.999)
            }
            assertNull(e.encode(FloatArray(8_000) { 0.1f }))
            assertNull(e.encode(FloatArray(48_000)))
        }
    }

    @Test fun `Parakeet comparado ao sherpa em gravacoes reais`() {
        ParakeetRecognizer("parakeet", ParakeetFiles.of(Lab.models.resolve("parakeet-v3"))).use { r ->
            val texts = Lab.dev(30).associate { it.file.fileName.toString() to it.text }
            val ours = Lab.Errors()
            val theirs = Lab.Errors()
            var same = 0
            var nanos = 0L
            var samples = 0L
            val expected = Reference.of("parakeet")
            for ((name, text) in expected) {
                val audio = Reference.audio(name)
                val t = System.nanoTime()
                val got = r.open().use { s -> s.accept(audio); assertEquals("", s.partial().text); s.finish() }
                nanos += System.nanoTime() - t
                samples += audio.size
                if (got.text == text) same++ else println("nosso: ${got.text}\nsherpa: $text")
                ours.add(texts.getValue(name), got.text)
                theirs.add(texts.getValue(name), text)
                assertTrue(got.confidence!! in 0f..1f)
            }
            println("Parakeet: iguais=$same/${expected.size} WER nosso=%.2f%% sherpa=%.2f%% RTF=%.3f".format(ours.rate, theirs.rate, nanos / 1e9 / (samples / 16_000.0)))
            assertTrue(ours.rate <= theirs.rate + 0.5)
            r.open().use { assertEquals("", it.finish().text) }
            r.open().use { s -> assertThrows(IllegalArgumentException::class.java) { s.accept(FloatArray(16_000 * 31)) } }
        }
    }
}
