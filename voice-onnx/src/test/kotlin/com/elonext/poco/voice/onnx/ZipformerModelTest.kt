package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.Transcript
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.abs

@Category(RealModel::class)
class ZipformerModelTest {
    private fun hear(r: ZipformerRecognizer, audio: FloatArray, context: List<ContextPhrase> = emptyList(), piece: Int = 1600): Transcript = r.open(context).use { s ->
        for (at in audio.indices step piece) s.accept(audio.copyOfRange(at, minOf(at + piece, audio.size)))
        s.finish()
    }

    @Test fun `texto igual ao do sherpa em gravacoes reais`() {
        for (width in listOf(1, 4)) ZipformerRecognizer("kroko", files, beam = width).use { r ->
            val expected = Reference.of("kroko$width")
            var same = 0
            val errors = Lab.Errors()
            for ((name, text) in expected) { val got = hear(r, Reference.audio(name)).text.trim(); if (got == text) same++ else println("feixe $width: $got | $text"); errors.add(text, got) }
            println("feixe=$width iguais=$same/${expected.size} diferença de palavras=%.2f%%".format(errors.rate))
            assertTrue("iguais=$same", same >= expected.size * 0.85)
            assertTrue("diferença=${errors.rate}", errors.rate < 1.0)
        }
    }

    @Test fun `erro em voz humana, parcial crescente e estavel`() {
        val errors = Lab.Errors()
        var nanos = 0L
        var samples = 0L
        for (clip in Lab.dev(30)) {
            val audio = Lab.wav(clip.file)
            fast.open().use { s ->
                var stable = ""
                var seen = 0
                val t = System.nanoTime()
                for (at in audio.indices step 512) {
                    s.accept(audio.copyOfRange(at, minOf(at + 512, audio.size)))
                    val p = s.partial()
                    assertTrue("trecho estável mudou", p.text.startsWith(stable))
                    stable = p.text.substring(0, p.stableChars)
                    if (p.text.isNotEmpty()) seen++
                }
                val end = s.finish()
                nanos += System.nanoTime() - t
                assertTrue(end.text.startsWith(stable))
                assertEquals(end.text.length, end.stableChars)
                assertTrue(seen > 0 && end.confidence!! in 0f..1f && end.alternatives.none { it == end.text })
                errors.add(clip.text, end.text)
            }
            samples += audio.size
        }
        println("kroko-pt feixe 4, FLEURS dev 30: WER=%.2f%% RTF=%.3f".format(errors.rate, nanos / 1e9 / (samples / 16_000.0)))
        assertTrue("WER=${errors.rate}", errors.rate < 6.0)
    }

    /** O silêncio do fim é cortado em cada fala e o começo é deslocado, para o fim cair em todo ponto do bloco. */
    @Test fun `ultima palavra sai inteira onde quer que a fala acabe`() {
        val clips = Reference.of("kroko1").take(6).map { cut(Reference.audio(it.first)) }
        var lost = 0
        var total = 0
        for (audio in clips) for (lead in 0 until 8) {
            val x = FloatArray(lead * 2560) + audio
            val got = Lab.words(hear(fast, x).text)
            val whole = Lab.words(hear(fast, x + FloatArray(16_000 * 3)).text)
            total++
            if (got.size < whole.size || got.lastOrNull() != whole.lastOrNull()) { lost++; println("fim: ${got.takeLast(3)} | ${whole.takeLast(3)}") }
        }
        println("fins diferentes: $lost/$total")
        assertTrue("$lost de $total", lost <= total / 20)
    }

    private fun cut(a: FloatArray): FloatArray { val top = a.maxOf { abs(it) }; return a.copyOf(a.indexOfLast { abs(it) > top * 0.05f } + 1) }

    @Test fun `frase preferida muda a leitura e frase estranha nao estraga`() {
        val clips = Lab.dev(12)
        val plain = Lab.Errors()
        val biased = Lab.Errors()
        val apps = listOf("Free Fire", "WhatsApp", "FF", "Instagram", "abrir", "volume", "lanterna").map { ContextPhrase(it, 2f) }
        for (c in clips) { val a = Lab.wav(c.file); plain.add(c.text, hear(fast, a).text); biased.add(c.text, hear(fast, a, apps).text) }
        println("WER sem contexto %.2f%%, com vocabulário de aplicativos %.2f%%".format(plain.rate, biased.rate))
        assertTrue(biased.rate <= plain.rate + 1.0)
        // Nome próprio que o modelo erra sozinho passa a sair quando é esperado.
        val name = "16716922951912190447.wav"
        val before = hear(fast, Reference.audio(name)).text
        val after = hear(fast, Reference.audio(name), listOf(ContextPhrase("Shri Shyam", 3f))).text
        println("sem: $before\ncom: $after")
        assertTrue("Shri Shyam" !in before && "Shri Shyam" in after)
    }

    @Test fun `fechar durante a inferencia encerra sem travar e so ha uma fala por vez`() {
        val r = ZipformerRecognizer("kroko", files)
        val s = r.open()
        assertThrows(IllegalStateException::class.java) { r.open() }
        s.accept(FloatArray(4000))
        s.close(); s.close()
        assertThrows(IllegalStateException::class.java) { s.partial() }
        val other = r.open()
        assertEquals("", other.finish().text)
        other.close()
        val busy = r.open()
        val failure = AtomicReference<Throwable>()
        val t = thread { try { while (true) busy.accept(FloatArray(16_000)) } catch (e: Exception) { failure.set(e) } }
        Thread.sleep(400)
        r.close(); r.close()
        t.join(5_000)
        assertTrue(!t.isAlive)
        assertNotNull(failure.get())
        assertThrows(IllegalStateException::class.java) { r.open() }
    }

    @Test fun `abrir e fechar muitas falas nao acumula memoria nativa`() {
        val audio = Reference.audio(Reference.of("kroko1").first().first).copyOf(48_000)
        repeat(90) { hear(fast, audio) }
        val before = resident()
        repeat(60) { hear(fast, audio) }
        val grown = resident() - before
        println("memória: +$grown MB em 60 falas")
        assertTrue("+$grown MB", grown < 15)
    }

    private fun resident() = java.io.File("/proc/self/status").readLines().first { it.startsWith("RssAnon") }.filter { it.isDigit() }.toLong() / 1024

    companion object {
        private val files get() = ZipformerFiles.of(Lab.models.resolve("kroko-pt"))
        private val shared = lazy { ZipformerRecognizer("kroko", files) }
        private val fast by shared
        @AfterClass @JvmStatic fun end() { if (shared.isInitialized()) fast.close() }
    }
}
