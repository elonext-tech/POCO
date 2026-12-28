package com.elonext.poco.voice.onnx

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.VoiceEngine
import com.elonext.poco.voice.VoiceParts
import com.elonext.poco.voice.audio.EchoDecision
import com.elonext.poco.voice.audio.EchoGuard
import com.elonext.poco.voice.audio.Resampler
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlanner
import com.elonext.poco.voice.language.SpokenLanguage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File

/** Pausa no meio da frase e a própria resposta voltando pelo microfone, com modelos reais. Só usa listas de ajuste. */
@Category(RealModel::class)
class ConversationModelTest {
    private fun list(name: String): List<JsonObject> = Json.parseToJsonElement(Lab.corpus.resolve("$name.json").toFile().readText()).jsonArray.map { it.jsonObject }
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun ear() = ZipformerRecognizer("kroko-pt", ZipformerFiles.of(Lab.models.resolve("kroko-pt")))
    private fun publish(name: String, json: String) { println("$name $json"); System.getProperty("poco.voice.report")?.let { File(it).mkdirs(); File(it, "$name.json").writeText("$json\n") } }

    private object Nothing : AppCatalog, ActionExecutor {
        override suspend fun installed() = emptyList<InstalledApp>()
        override fun observe(onChange: () -> Unit) = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action) = ActionResult(ActionState.CONFIRMED)
    }

    /** Silêncio com o ruído de fundo do próprio áudio, no ponto mais quieto do miolo da frase. */
    private fun withPause(voice: FloatArray, millis: Int): FloatArray {
        val window = 1_600
        val at = (voice.size * 3 / 10..voice.size * 7 / 10 - window step 160).minBy { from -> (from until from + window).sumOf { (voice[it] * voice[it]).toDouble() } } + window / 2
        val noise = java.util.Random(3)
        return voice.copyOfRange(0, at) + FloatArray(millis * 16) { (noise.nextGaussian() * 0.0003).toFloat() } + voice.copyOfRange(at, voice.size)
    }

    @Test fun `frase humana com pausa no meio chega inteira`() = runBlocking {
        val clips = list("ajuste").filterIndexed { i, _ -> i % 2 == 0 }
        val fast = VoiceModel("kroko-pt", "2025", VoiceModelRole.FAST_RECOGNIZER, emptyList(), "CC-BY-SA", "", "", 300L shl 20, 3_000)
        val lines = ArrayList<String>()
        VoiceModels(RoomyHost(), VoiceMemoryPolicy(FreeBroker)).use { models ->
            suspend fun hear(audio: FloatArray): String {
                val engine = VoiceEngine(
                    VoiceParts(
                        { CaptureStart.Open(FileSession(audio, 8.0)) }, { SileroDetector(Lab.models.resolve("silero/silero_vad.onnx")) }, models, { listOf(fast) },
                        { VoicePlanner.plan(RoomyHost().policy.value, EnergyLevel.NORMAL, false, listOf(fast), 2) }, { m, t -> ZipformerRecognizer(m.id, ZipformerFiles.of(Lab.models.resolve("kroko-pt")), OnnxTuning(t)) },
                        VoiceCommandRouter(InstantEngine(InstantPlatform(RoomyHost(), Nothing, Nothing, 36), InstantConfig()), SpokenLanguage()),
                    ),
                )
                return engine.listen().heard.orEmpty()
            }
            for (pause in listOf(0, 500, 800, 1_100)) {
                val errors = Lab.Errors()
                var cut = 0
                for (clip in clips) {
                    val sound = Lab.wav(Lab.corpus.resolve(clip.text("file")))
                    val heard = hear(if (pause == 0) sound else withPause(sound, pause))
                    errors.add(clip.text("text"), heard)
                    if (Lab.words(heard).size < Lab.words(clip.text("text")).size * 0.7) cut++
                }
                lines += "{\"pauseMs\":$pause,\"clips\":${clips.size},\"wordErrors\":${errors.wrong},\"words\":${errors.total},\"cutSentences\":$cut}"
                println(lines.last())
                if (pause == 800) assertTrue("cortadas com 800 ms: $cut de ${clips.size}", cut <= clips.size / 20)
            }
        }
        publish("pausas", "[\n ${lines.joinToString(",\n ")}\n]")
    }

    @Test fun `a propria resposta nao vira comando e a pessoa depois dela e ouvida`() {
        val answers = listOf(
            "Pronto, abri o WhatsApp.", "Aumentei o volume.", "Lanterna ligada.", "São quatorze horas e trinta minutos.", "Quer que eu abra o Free Fire?", "Você pode dizer: abre o WhatsApp.",
            "Diga o pedido completo, por exemplo: abre o WhatsApp.", "Não entendi. Quer aumentar o volume ou abaixar o volume?", "Desliga a lanterna quando terminar.", "Abre o jogo FF ou o Free Fire Max?",
            "Volume em cinquenta por cento.", "Hoje é quinta-feira, vinte e quatro de dezembro.",
        )
        var echo = 0; var doubt = 0; var user = 0
        ear().use { ear ->
            SupertonicSynthesizer("supertonic", Lab.models.resolve("tts")).use { voice ->
                for (answer in answers) for (volume in listOf(1f, 0.1f)) {
                    val pieces = ArrayList<FloatArray>()
                    assertTrue(voice.synthesize(answer) { pieces += it; true })
                    val sound = Resampler(voice.sampleRate).process(pieces.flatMap { it.asIterable() }.toFloatArray()).also { for (i in it.indices) it[i] *= volume }
                    val heard = ear.open().use { it.accept(sound); it.finish().text }
                    val long = VoiceAudio.millis(sound.size.toLong())
                    val guard = EchoGuard().apply { started(answer, 1_000); ended(1_000 + long) }
                    when (guard.judge(heard, 1_150, 1_150 + long).decision) { EchoDecision.ECHO -> echo++; EchoDecision.DOUBTFUL -> { doubt++; println("dúvida: $answer | $heard") }; EchoDecision.USER -> { user++; println("passou: $answer | $heard") } }
                }
            }
            var lost = 0; var asked = 0
            val people = list("comandos-ajuste").filter { it["expect"]?.jsonObject?.text("kind") == "command" }
            for (clip in people) {
                val sound = Lab.wav(Lab.corpus.resolve(clip.text("file")))
                val heard = ear.open().use { it.accept(sound); it.finish().text }
                val guard = EchoGuard().apply { started("Pronto, abri o WhatsApp.", 1_000); ended(3_000) }
                when (guard.judge(heard, 3_200, 3_200 + VoiceAudio.millis(sound.size.toLong())).decision) { EchoDecision.ECHO -> { lost++; println("perdido: $heard") }; EchoDecision.DOUBTFUL -> asked++; EchoDecision.USER -> Unit }
            }
            publish("eco", "{\"answers\":${answers.size * 2},\"echo\":$echo,\"doubtful\":$doubt,\"becameCommand\":$user,\"peopleAfter\":${people.size},\"peopleLost\":$lost,\"peopleAsked\":$asked}")
            assertEquals("resposta própria tratada como pessoa", 0, user)
            assertEquals("pessoa descartada como eco", 0, lost)
        }
    }
}
