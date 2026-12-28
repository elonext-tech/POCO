package com.elonext.poco.voice.onnx

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.VoiceEngine
import com.elonext.poco.voice.VoiceParts
import com.elonext.poco.voice.VoiceTurn
import com.elonext.poco.voice.benchmark.CommandScore
import com.elonext.poco.voice.benchmark.ErrorRate
import com.elonext.poco.voice.benchmark.Percentiles
import com.elonext.poco.voice.benchmark.VoiceMetrics
import com.elonext.poco.voice.command.ConfidenceScale
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlanner
import com.elonext.poco.voice.language.ContextualVocabulary
import com.elonext.poco.voice.language.PronunciationDictionary
import com.elonext.poco.voice.language.SpokenLanguage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Do áudio à ação: Silero, Kroko e Parakeet de verdade, motor de turnos e Instant Response reais. Só o microfone (arquivo) e o efeito no
 * aparelho são trocados. Mede e publica; quem julga a meta é o relatório, não este teste.
 */
class VoiceEvaluationTest {
    @Serializable
    private data class Row(
        val id: String, val group: Map<String, String>, val said: String, val heard: String, val expected: String?, val done: String?, val asked: String?, val outcome: String, val reason: String?,
        val confidence: Float?, val wordErrors: Long, val words: Long, val finalMs: Long?, val actionMs: Long?, val endWaitMs: Long?, val firstPartialMs: Long?,
    )

    @Serializable
    private data class Result(
        val list: String, val listSha256: String, val measuredOn: String, val models: Map<String, String>, val pace: Double, val clips: Int, val wer: ErrorRate, val cer: ErrorRate, val werPercent: Double?, val cerPercent: Double?,
        val commands: CommandScore, val accuracyPercent: Double?, /** Pergunta certa em vez de ação; já contada como rejeição. */ val askedRight: Int, val finalMs: Percentiles, val rows: List<Row>,
    )

    private val names = AliasDictionary.bundled()
    private val installed = names.apps.filter { app -> VARIANTS.none { it in app.id } }.map { InstalledApp(it.packages.first(), it.name) } + InstalledApp("org.mozilla.firefox", "Firefox")

    private inner class Phone : AppCatalog, ActionExecutor {
        var last: Action? = null
        override suspend fun installed() = this@VoiceEvaluationTest.installed
        override fun observe(onChange: () -> Unit) = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action): ActionResult { last = action; return ActionResult(ActionState.CONFIRMED) }
    }

    /** Reproduz só o roteamento. Não mede o áudio, as hipóteses alternativas nem a latência. */
    @Test fun replayTuningTranscripts() = runBlocking {
        for (list in listOf("comandos-ajuste", "variantes-comandos-ajuste")) {
            val file = File("../reports/voice/benchmark/$list.json")
            val report = Json.parseToJsonElement(file.readText()).jsonObject
            val rows = report.getValue("rows").jsonArray
            var score = CommandScore()
            for (item in rows) {
                val row = item.jsonObject
                val phone = Phone()
                val outcome = InstantEngine(InstantPlatform(RoomyHost(), phone, phone, 36), InstantConfig()).use { instant ->
                    val router = VoiceCommandRouter(instant, SpokenLanguage(dictionary = { OWN }), ConfidenceScale.KROKO_PT)
                    val confidence = row["confidence"]?.jsonPrimitive?.contentOrNull?.toFloat()
                    router.route(com.elonext.poco.voice.contracts.Transcript(row.text("heard"), confidence), row.text("id"))
                }
                val actual = (outcome as? VoiceOutcome.Understood)?.takeIf { it.done || it.commandId == "control.cancel" }
                    ?.let { describe(it.commandId!!, phone.last) }
                score = score.add(row["expected"]?.jsonPrimitive?.contentOrNull, actual)
            }
            val previous = report.getValue("commands").jsonObject
            assertTrue(score.expected > 0 && score.expected == previous.getValue("expected").jsonPrimitive.int)
            println("Roteamento de texto $list: $score")
            assertTrue(score.right >= previous.getValue("right").jsonPrimitive.int)
            assertTrue(score.falseAccepts <= (previous["falseAccepts"]?.jsonPrimitive?.int ?: 0))
        }
    }

    @Category(RealModel::class)
    @Test fun `mede a lista pedida do audio a acao`() = runBlocking {
        val models = File(System.getProperty("poco.voice.models") ?: error("falta -Ppoco.voice.models"))
        val corpus = File(System.getProperty("poco.voice.corpus") ?: error("falta -Ppoco.voice.corpus"))
        val list = System.getProperty("poco.voice.list") ?: "comandos-ajuste"
        val pace = System.getProperty("poco.voice.pace")?.toDouble() ?: 6.0
        val withContext = System.getProperty("poco.voice.context") != "nao"
        val file = File(corpus, "$list.json")
        val name = list + (if (pace == 1.0) "-tempo-real" else "") + (if (withContext) "" else "-sem-contexto")
        val items = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }.let { all -> System.getProperty("poco.voice.limit")?.toInt()?.let { n -> all.filterIndexed { i, _ -> i % maxOf(1, all.size / n) == 0 } } ?: all }
        val vocabulary = ContextualVocabulary().also { it.apps(installed); it.ownNames(PronunciationDictionary.DEFAULTS) }
        val fast = VoiceModel("kroko-pt", "2025", VoiceModelRole.FAST_RECOGNIZER, emptyList(), "CC-BY-SA", "", "", 300L shl 20, 3_000)
        val store = VoiceModels(RoomyHost(), VoiceMemoryPolicy(FreeBroker))
        var audio = FloatArray(0)
        // Cada áudio é uma conversa nova: a resposta de um não pode mudar o resultado do seguinte.
        fun conversation(phone: Phone) = VoiceEngine(
            VoiceParts(
                { CaptureStart.Open(FileSession(audio, pace)) }, { SileroDetector(File(models, "silero/silero_vad.onnx").toPath()) }, store, { listOf(fast) },
                { VoicePlanner.plan(RoomyHost().policy.value, EnergyLevel.NORMAL, false, listOf(fast), 2) },
                { model, threads -> ZipformerRecognizer(model.id, ZipformerFiles.of(File(models, "kroko-pt").toPath()), OnnxTuning(threads)) },
                VoiceCommandRouter(InstantEngine(InstantPlatform(RoomyHost(), phone, phone, 36), InstantConfig()), SpokenLanguage(dictionary = { OWN }), ConfidenceScale.KROKO_PT), context = { if (withContext) vocabulary.phrases() else emptyList() },
            ), clock = EngineClock.System,
        )
        val rows = items.map { item ->
            val phone = Phone()
            audio = wav(File(corpus, item.text("file")))
            val turn = conversation(phone).listen()
            row(item, turn, phone.last)
        }
        store.close()
        val wer = rows.fold(ErrorRate(0, 0)) { sum, r -> sum + ErrorRate(r.wordErrors, r.words) }
        val cer = rows.fold(ErrorRate(0, 0)) { sum, r -> sum + VoiceMetrics.characterErrors(r.said, r.heard) }
        val score = rows.fold(CommandScore()) { s, r -> s.add(r.expected, r.done) }
        val result = Result(
            list, sha(file), "computador x86, ${pace}x o tempo real; não é desempenho de POCO", mapOf("kroko-pt" to sha(File(models, "kroko-pt/encoder.onnx")), "silero" to sha(File(models, "silero/silero_vad.onnx"))), pace, rows.size, wer, cer, wer.percent, cer.percent,
            score, score.accuracyPercent, rows.count { it.expected != null && it.done == null && it.asked == it.expected }, Percentiles.of(rows.mapNotNull { it.finalMs?.toDouble() }), rows,
        )
        System.getProperty("poco.voice.report")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.json").writeText(JSON.encodeToString(Result.serializer(), result) + "\n") }
        println("AVALIACAO $list: ${rows.size} áudios, WER ${wer.percent}, CER ${cer.percent}, comandos $score, perguntou certo ${result.askedRight}, final ${result.finalMs}")
        assertTrue("todo áudio termina com resultado", rows.all { it.outcome.isNotEmpty() } && rows.size == items.size)
    }

    private fun row(item: JsonObject, turn: VoiceTurn, action: Action?): Row {
        val outcome = turn.outcome
        val said = item.text("text"); val heard = turn.heard.orEmpty()
        val errors = VoiceMetrics.wordErrors(said, heard)
        val done = (outcome as? VoiceOutcome.Understood)?.takeIf { it.done || it.commandId == "control.cancel" }?.let { describe(it.commandId!!, action) }
        val group = listOf("sexo", "sotaque", "categoria", "variante", "origem", "motivo", "parte", "brasileiroDeclarado", "validado", "condicao", "velocidade", "cvParte").mapNotNull { key -> item[key]?.jsonPrimitive?.contentOrNull?.let { key to it } }.toMap()
        return Row(
            item.text("id"), group, said, heard, expected(item), done, (outcome as? VoiceOutcome.Ambiguous)?.commandId, outcome.javaClass.simpleName, turn.reason?.name, turn.metrics.confidence, errors.errors, errors.total,
            turn.metrics.finalMs, turn.metrics.actionMs, turn.metrics.endWaitMs, turn.metrics.firstPartialMs,
        )
    }

    private fun expected(item: JsonObject): String? {
        val expect = item["expect"]?.jsonObject ?: return null
        if (expect.text("kind") != "command") return null
        val parameters = expect["parameters"]?.jsonObject ?: JsonObject(emptyMap())
        val id = expect.text("command")
        val detail = parameters["appId"]?.jsonPrimitive?.contentOrNull ?: parameters["app"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: if (id == "volume.set") parameters["percent"]?.jsonPrimitive?.int?.toString() else null
        return if (detail == null) id else "$id:$detail"
    }

    private fun describe(command: String, action: Action?): String = when {
        action is Action.OpenApp -> "$command:" + (names.apps.firstOrNull { action.app.packageName in it.packages }?.id ?: action.app.label.lowercase())
        command == "volume.set" && action is Action.Volume -> "$command:${(action.change as? VolumeChange.Percent)?.value}"
        else -> command
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private companion object {
        val VARIANTS = listOf("max", "business", "lite", "music", "kids")
        val OWN = PronunciationDictionary()
        val JSON = Json { prettyPrint = true }
        fun sha(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        fun wav(file: File): FloatArray {
            val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            var at = 12
            while (true) {
                val name = String(ByteArray(4) { bytes.get(at + it) }); val size = bytes.getInt(at + 4)
                if (name == "data") { val data = bytes.duplicate().order(ByteOrder.LITTLE_ENDIAN).position(at + 8).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); return FloatArray(size / 2) { data.get(it) / 32768f } }
                at += 8 + size + size % 2
            }
        }
    }
}
