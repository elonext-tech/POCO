package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.Transcript
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.math.sqrt

/** Mede se reler com o Parakeet compensa, por corte de certeza, em voz humana limpa e com outra pessoa falando ao fundo. */
@Category(RealModel::class)
class TwoPassModelTest {
    private class Row(val text: String, val first: Transcript, val second: String, val firstMs: Double, val secondMs: Double)

    @Test fun `ganho e custo da segunda etapa em voz humana`() {
        val clips = Lab.dev(60)
        val sounds = clips.map { Lab.wav(it.file) }
        fun noisy(i: Int): FloatArray {
            val voice = sounds[i]
            val other = sounds[(i + 7) % sounds.size]
            val gain = 0.4f * sqrt(voice.sumOf { (it * it).toDouble() } / voice.size / (other.sumOf { (it * it).toDouble() } / other.size)).toFloat()
            return FloatArray(voice.size) { voice[it] + gain * other[it % other.size] }
        }
        val sets = mapOf("limpa" to sounds, "voz ao fundo (8 dB)" to sounds.indices.map(::noisy))
        fun ms(start: Long) = (System.nanoTime() - start) / 1e6
        val first = ZipformerRecognizer("kroko", ZipformerFiles.of(Lab.models.resolve("kroko-pt"))).use { r ->
            sets.mapValues { (_, s) -> s.map { a -> val t = System.nanoTime(); r.open().use { it.accept(a); it.finish() } to ms(t) } }
        }
        val started = System.nanoTime()
        ParakeetRecognizer("parakeet", ParakeetFiles.of(Lab.models.resolve("parakeet-v3"))).use { r ->
            println("carregar o Parakeet: %.0f ms".format(ms(started)))
            for ((name, s) in sets) {
                val rows = s.mapIndexed { i, a -> val t = System.nanoTime(); val x = r.open().use { it.accept(a); it.finish().text }; Row(clips[i].text, first.getValue(name)[i].first, x, first.getValue(name)[i].second, ms(t)) }
                for (cut in listOf(0f, 0.7f, 0.8f, 0.85f, 0.9f, 0.95f, 1.01f)) {
                    val errors = Lab.Errors()
                    val again = rows.filter { (it.first.confidence ?: 0f) < cut }
                    val base = Lab.Errors().also { e -> again.forEach { e.add(it.text, it.first.text) } }
                    val careful = Lab.Errors().also { e -> again.forEach { e.add(it.text, it.second) } }
                    rows.forEach { errors.add(it.text, if (it in again) it.second else it.first.text) }
                    println("$name corte=%.2f relidas=%d/%d WER total=%.2f%% nas relidas %.2f%% -> %.2f%% tempo extra médio %.0f ms (rápido %.0f ms)".format(
                        cut, again.size, rows.size, errors.rate, if (again.isEmpty()) 0.0 else base.rate, if (again.isEmpty()) 0.0 else careful.rate,
                        if (again.isEmpty()) 0.0 else again.map { it.secondMs }.average(), rows.map { it.firstMs }.average()))
                }
                assertTrue(rows.all { it.first.text.isNotEmpty() })
            }
        }
    }
}
