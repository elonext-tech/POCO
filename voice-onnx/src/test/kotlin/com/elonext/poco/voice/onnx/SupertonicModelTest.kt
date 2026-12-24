package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.speech.SpokenText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A voz é conferida pela volta: o que ela diz precisa ser entendido por um reconhecedor real. */
@Category(RealModel::class)
class SupertonicModelTest {
    private val folder get() = Lab.models.resolve("tts")

    /** Filtro sinc com janela; só para o teste. */
    private fun to16k(x: FloatArray, rate: Int): FloatArray {
        val ratio = rate / 16_000.0
        val half = 24
        return FloatArray((x.size / ratio).toInt()) { i ->
            val center = i * ratio
            var sum = 0.0
            for (k in (center - half * ratio).toInt()..(center + half * ratio).toInt()) {
                if (k !in x.indices) continue
                val d = (k - center) / ratio
                val s = if (abs(d) < 1e-9) 1.0 else sin(PI * d) / (PI * d)
                sum += x[k] * s * (0.5 + 0.5 * cos(PI * d / (half + 1)))
            }
            (sum / ratio).toFloat()
        }
    }

    private fun collect(voice: SupertonicSynthesizer, text: String, rate: Float = 1f): FloatArray {
        val all = ArrayList<FloatArray>()
        assertTrue(voice.synthesize(text, rate) { all += it; true })
        return FloatArray(all.sumOf { it.size }).also { out -> var at = 0; for (p in all) { p.copyInto(out, at); at += p.size } }
    }

    @Test fun `fala em portugues entendida por reconhecedor real`() {
        val spoken = SpokenText(mapOf("FF" to "Free Fire"))
        val common = listOf(
            "Pronto, abri o aplicativo para você.", "O volume foi reduzido pela metade.", "Não encontrei nenhum contato com esse nome.",
            "Amanhã vai chover durante a tarde, leve um guarda-chuva.", "A bateria está baixa e o celular não está carregando.",
            "Quer que eu ligue para sua mãe agora?", "Desculpe, não entendi. Pode repetir?", "A lanterna foi ligada.",
        )
        val hard = listOf(
            "Você tem 2 mensagens e 3 chamadas perdidas.", "O alarme toca às 14:30.", "A conta deu R$ 1.234,56.", "A reunião é dia 25/12.", "A bateria está em 87%.",
            "A temperatura é de 25°C.", "Faltam 12 km para chegar.", "O jogo ocupa 8 GB.", "Hoje é 01/05/2026.", "Custa R$ 0,50.",
        )
        SupertonicSynthesizer("supertonic", folder).use { voice -> ZipformerRecognizer("kroko", ZipformerFiles.of(Lab.models.resolve("kroko-pt"))).use { ear ->
            for ((name, texts) in listOf("comum" to common, "difícil" to hard)) {
                val errors = Lab.Errors()
                var nanos = 0L
                var seconds = 0.0
                for (t in texts) {
                    val written = spoken.normalize(t)
                    val start = System.nanoTime()
                    val sound = collect(voice, written)
                    nanos += System.nanoTime() - start
                    seconds += sound.size.toDouble() / voice.sampleRate
                    val heard = ear.open().use { it.accept(to16k(sound, voice.sampleRate)); it.finish().text }
                    if (Lab.words(heard) != Lab.words(written)) println("$written | $heard")
                    errors.add(written, heard)
                }
                println("Supertonic texto $name: WER da volta %.2f%% em ${errors.total} palavras, RTF %.3f".format(errors.rate, nanos / 1e9 / seconds))
                assertTrue("$name ${errors.rate}", errors.rate < 12)
            }
        } }
    }

    @Test fun `velocidade muda a duracao e cancelar para logo`() {
        val voice = SupertonicSynthesizer("supertonic", folder)
        val text = "Esta é uma frase para medir a duração da fala."
        val normal = collect(voice, text).size
        assertTrue(collect(voice, text, 1.5f).size < normal * 0.75)
        assertTrue(collect(voice, text, 0.75f).size > normal * 1.2)
        val long = "Esta é uma resposta longa, com várias frases seguidas, para dar tempo de parar. ".repeat(20)
        assertFalse(voice.synthesize(long) { false })
        val result = AtomicReference<Boolean>()
        val t = thread { result.set(voice.synthesize(long) { true }) }
        Thread.sleep(700)
        val start = System.nanoTime()
        voice.cancel()
        t.join(5_000)
        println("cancelou em ${(System.nanoTime() - start) / 1_000_000} ms")
        assertFalse(t.isAlive || result.get())
        assertTrue("volta a falar depois de cancelar", collect(voice, "Oi.").isNotEmpty())
        val last = thread { runCatching { voice.synthesize(long) { true } } }
        Thread.sleep(300)
        voice.close(); voice.close()
        last.join(5_000)
        assertFalse(last.isAlive)
        assertThrows(IllegalStateException::class.java) { voice.synthesize("Oi.") { true } }
    }
}
