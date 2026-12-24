package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.model.ModelDevice
import com.elonext.poco.voice.model.ModelState
import com.elonext.poco.voice.model.VoiceModelCatalog
import com.elonext.poco.voice.model.VoiceModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

@Category(RealModel::class)
class CatalogModelTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `cada modelo do catalogo instala dos arquivos reais e o reconhecedor carrega da pasta instalada`() {
        val folders = mapOf(
            VoiceModelCatalog.sileroVad to "silero", VoiceModelCatalog.krokoPortuguese to "kroko-pt", VoiceModelCatalog.parakeetV3 to "parakeet-v3",
            VoiceModelCatalog.campPlus to "spk", VoiceModelCatalog.supertonic3 to "tts",
        )
        assertEquals(VoiceModelCatalog.all.toSet(), folders.keys)
        val store = VoiceModelStore(tmp.root.toPath().resolve("m"), ModelDevice(8_000, setOf("x86_64")))
        for ((model, folder) in folders) {
            val from = Lab.models.resolve(folder)
            val state = store.install(model) { Files.newInputStream(from.resolve(if (it.name == "campplus.onnx") "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx" else it.name)) }
            assertTrue("${model.id}: $state", state is ModelState.Ready)
            println("${model.id}: ${model.bytes} bytes conferidos")
            if (model == VoiceModelCatalog.krokoPortuguese) ZipformerRecognizer(model.id, ZipformerFiles.of((state as ModelState.Ready).folder)).use { r ->
                val (name, expected) = Reference.of("kroko4").first()
                assertEquals(expected, r.open().use { it.accept(Reference.audio(name)); it.finish().text })
            }
            assertTrue(store.remove(model))
        }
    }
}
