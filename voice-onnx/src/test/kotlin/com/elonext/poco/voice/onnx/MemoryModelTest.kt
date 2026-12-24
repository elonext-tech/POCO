package com.elonext.poco.voice.onnx

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File

/** Memória de cada modelo carregado e em uso, neste computador. Rode um método por vez: a memória de um atrapalha a conta do outro. */
@Category(RealModel::class)
class MemoryModelTest {
    private fun mb(key: String) = File("/proc/self/status").readLines().first { it.startsWith("$key:") }.filter { it.isDigit() }.toLong() / 1024

    private fun <T : AutoCloseable> measure(name: String, load: () -> T, use: (T) -> Unit) {
        Reference.audio(Reference.of("kroko1").first().first)
        ai.onnxruntime.OrtEnvironment.getEnvironment()
        System.gc()
        val anonymous = mb("RssAnon")
        val mapped = mb("RssFile")
        val start = System.nanoTime()
        load().use { m ->
            val loaded = (System.nanoTime() - start) / 1_000_000
            repeat(3) { use(m) }
            System.gc()
            println("$name: carga $loaded ms, memória própria +${mb("RssAnon") - anonymous} MB, mapeada do disco +${mb("RssFile") - mapped} MB, pico do processo ${mb("VmHWM")} MB")
            assertTrue(mb("RssAnon") >= anonymous)
        }
        println("$name: depois de fechar +${mb("RssAnon") - anonymous} MB")
    }

    private val audio by lazy { Reference.audio(Reference.of("kroko1").first().first) }

    private fun kroko(folder: String, tuning: OnnxTuning) =
        measure("$folder $tuning", { ZipformerRecognizer("k", ZipformerFiles.of(Lab.models.resolve(folder)), tuning) }) { r -> r.open().use { it.accept(audio); it.finish() } }

    @Test fun `carregar e fechar varias vezes devolve a memoria`() {
        val before = mb("RssAnon")
        val after = List(16) { ZipformerRecognizer("k", ZipformerFiles.of(Lab.models.resolve("kroko-pt"))).use { r -> r.open().use { it.accept(audio); it.finish() } }; System.gc(); mb("RssAnon") - before }
        println("memória própria depois de fechar, em cada volta: $after MB")
        // O próprio ONNX Runtime retém um tanto nas primeiras cargas e para de crescer; vazamento cresceria em toda volta.
        assertTrue("$after", after.last() - after[11] < 30 && after.last() < 238)
    }

    @Test fun kroko() = kroko("kroko-pt", OnnxTuning())
    @Test fun krokoCompacto() = kroko("kroko-pt", OnnxTuning(compact = true))
    @Test fun krokoMapeado() = kroko("kroko-pt-ext", OnnxTuning(compact = true))
    @Test fun parakeet() = measure("parakeet", { ParakeetRecognizer("p", ParakeetFiles.of(Lab.models.resolve("parakeet-v3"))) }) { r -> r.open().use { it.accept(audio); it.finish() } }
    @Test fun campplus() = measure("campplus", { CampPlusEncoder("c", Lab.models.resolve("spk/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")) }) { it.encode(audio) }
    @Test fun silero() = measure("silero", { SileroDetector(Lab.models.resolve("silero/silero_vad.onnx")) }) { v -> repeat(100) { v.probability(FloatArray(512)) } }
    @Test fun supertonic() = measure("supertonic", { SupertonicSynthesizer("s", Lab.models.resolve("tts")) }) { it.synthesize("Pronto, abri o aplicativo para você e reduzi o volume pela metade.") { true } }
}
