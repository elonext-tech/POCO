package com.elonext.poco.voice.android

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.elonext.poco.battery.BatteryController
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.VoiceEngine
import com.elonext.poco.voice.VoiceEngineConfig
import com.elonext.poco.voice.VoiceParts
import com.elonext.poco.voice.android.capture.AndroidMicrophone
import com.elonext.poco.voice.android.capture.AudioDevices
import com.elonext.poco.voice.android.speech.AndroidLocalVoice
import com.elonext.poco.voice.android.vault.KeystoreVault
import com.elonext.poco.voice.audio.CalibrationProfile
import com.elonext.poco.voice.audio.EnergyVoiceDetector
import com.elonext.poco.voice.benchmark.MeasuredOn
import com.elonext.poco.voice.benchmark.VoiceDiagnostics
import com.elonext.poco.voice.command.ConfidenceScale
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.contracts.SpeechVoice
import com.elonext.poco.voice.contracts.VoiceDetector
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.ModelUse
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoiceResourceGovernor
import com.elonext.poco.voice.language.ContextualVocabulary
import com.elonext.poco.voice.language.FileVoiceStorage
import com.elonext.poco.voice.language.PronunciationDictionary
import com.elonext.poco.voice.language.SpokenLanguage
import com.elonext.poco.voice.model.ModelDevice
import com.elonext.poco.voice.model.ModelState
import com.elonext.poco.voice.model.TwoPassPolicy
import com.elonext.poco.voice.model.TwoPassRecognition
import com.elonext.poco.voice.model.VoiceModelCatalog
import com.elonext.poco.voice.model.VoiceModelStore
import com.elonext.poco.voice.onnx.CampPlusEncoder
import com.elonext.poco.voice.onnx.OnnxTuning
import com.elonext.poco.voice.onnx.ParakeetFiles
import com.elonext.poco.voice.onnx.ParakeetRecognizer
import com.elonext.poco.voice.onnx.SileroDetector
import com.elonext.poco.voice.onnx.ZipformerFiles
import com.elonext.poco.voice.onnx.ZipformerRecognizer
import com.elonext.poco.voice.speaker.SpeakerProfiles
import com.elonext.poco.voice.speech.SpokenText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.nio.file.Path

/** O que o aplicativo escolhe. O padrão não liga nada opcional. */
public class VoiceOptions(
    public val engine: VoiceEngineConfig = VoiceEngineConfig(),
    /** Do reconhecedor do catálogo; outro modelo exige outra medida. */
    public val scale: ConfidenceScale = ConfidenceScale.KROKO_PT,
    /** Desligada até haver ganho medido no aparelho. */
    public val secondPass: TwoPassPolicy = TwoPassPolicy(),
    /** Outra voz no lugar da do Android; precisa funcionar sem rede. */
    public val voice: ((Context, prepare: (String) -> String) -> SpeechVoice)? = null,
)

/**
 * O Voice Engine montado para o Android. Cada [VoiceEngine.listen] é um pedido da pessoa; sem ele nada escuta. O aplicativo pede a
 * permissão do microfone e entrega os arquivos dos modelos a [store]; aqui nada é baixado.
 */
public class PocoVoice internal constructor(
    context: Context,
    host: AgentOrchestratorHost,
    memory: MemoryController,
    battery: BatteryController,
    instant: InstantEngine,
    private val catalog: List<VoiceModel>,
    options: VoiceOptions,
) : AutoCloseable {
    private val folder = File(context.noBackupFilesDir, "poco-voice")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val storage = FileVoiceStorage(File(folder, "ajustes"))

    public val devices: AudioDevices = AudioDevices(context)
    public val store: VoiceModelStore = VoiceModelStore(File(folder, "modelos").toPath(), device(context))
    public val dictionary: PronunciationDictionary = PronunciationDictionary(storage)
    public val vocabulary: ContextualVocabulary = ContextualVocabulary()
    public val diagnostics: VoiceDiagnostics = VoiceDiagnostics(if (emulator()) MeasuredOn.EMULATOR else if (Build.BRAND.equals("POCO", ignoreCase = true)) MeasuredOn.PHYSICAL_POCO else MeasuredOn.OTHER_DEVICE, "${Build.MODEL} Android ${Build.VERSION.SDK_INT}")
    public val models: VoiceModels = VoiceModels(host, VoiceMemoryPolicy(memory.broker))
    public val governor: VoiceResourceGovernor = VoiceResourceGovernor(host, models, ::installed, { battery.state.value.level }, { memory.state.value.level })

    /** Medida com a voz da pessoa, se ela quis calibrar. Sobrevive ao fechamento do aplicativo. */
    @Volatile public var calibration: CalibrationProfile = storage.read(CALIBRATION)?.let { CalibrationProfile.decode(String(it)) } ?: CalibrationProfile.DEFAULT
        set(value) { if (value == CalibrationProfile.DEFAULT) storage.delete(CALIBRATION) else storage.write(CALIBRATION, value.encode().toByteArray()); field = value }

    @Volatile public var style: SpeechStyle = SpeechStyle()

    private val spoken = { text: String -> SpokenText(dictionary.spoken()).normalize(text) }
    private val voice: SpeechVoice = options.voice?.invoke(context, spoken) ?: AndroidLocalVoice(context, prepare = spoken)
    private val watching = memory.register(governor)
    private val careful = catalog.firstOrNull { it.role == VoiceModelRole.CAREFUL_RECOGNIZER }

    public val engine: VoiceEngine = VoiceEngine(
        VoiceParts(
            microphone = AndroidMicrophone(context), detector = ::detector, models = models, installed = ::installed, plan = governor::plan,
            loadRecognizer = { model, threads -> ZipformerRecognizer(model.id, ZipformerFiles.of(ready(model)), OnnxTuning(threads)) },
            router = VoiceCommandRouter(instant, SpokenLanguage(dictionary = { dictionary }), options.scale),
            context = { vocabulary.ownNames(dictionary.all); vocabulary.phrases() },
            secondPass = careful?.let { model -> TwoPassRecognition(options.secondPass, models, model, scope, Dispatchers.Default) { loadCareful(model) } },
            voice = { voice }, calibration = { calibration }, style = { style }, processCpuMs = android.os.Process::getElapsedCpuTime, onMetrics = diagnostics::record,
        ),
        options.engine,
    )

    init { governor.watch(scope, battery.state) }

    private val vault = KeystoreVault(context)

    /**
     * Reconhecer quem fala é opcional e nunca autoriza nada. [block] recebe null sem o modelo instalado ou sem memória; cadastrar exige o
     * consentimento da pessoa, e apagar funciona sempre por [forgetSpeaker].
     */
    public suspend fun <T> speaker(block: suspend (SpeakerProfiles?) -> T): T {
        val model = installed().firstOrNull { it.role == VoiceModelRole.SPEAKER } ?: return block(null)
        val used = models.use(model, 1, 0, exclusive = false, load = { CampPlusEncoder(model.id, ready(model).resolve(model.files.first().name), OnnxTuning(1)) }) { encoder ->
            block(SpeakerProfiles(vault, encoder, SpeakerProfiles.CAMPPLUS_THRESHOLD))
        }
        return if (used is ModelUse.Done) used.value else block(null)
    }

    public fun forgetSpeaker(): Boolean = vault.erase()

    private fun loadCareful(model: VoiceModel): SpeechRecognizer = ParakeetRecognizer(model.id, ParakeetFiles.of(ready(model)), OnnxTuning())

    /** Só o que está completo e serve neste aparelho. */
    private fun installed(): List<VoiceModel> = catalog.filter { store.state(it) is ModelState.Ready }

    private fun ready(model: VoiceModel): Path = when (val state = store.verify(model)) {
        is ModelState.Ready -> state.folder
        is ModelState.Missing -> throw IllegalStateException("${model.id}: ${state.gap}")
    }

    /** Sem o modelo de voz, ou se ele falhar, o detector simples assume; ele erra mais com ruído. */
    private fun detector(): VoiceDetector {
        val model = catalog.firstOrNull { it.role == VoiceModelRole.VOICE_DETECTOR && store.state(it) is ModelState.Ready } ?: return EnergyVoiceDetector()
        return try { SileroDetector(ready(model).resolve(model.files.first().name)) } catch (_: Exception) { EnergyVoiceDetector() }
    }

    override fun close() {
        engine.close()
        scope.cancel()
        watching.close()
        models.close()
        voice.close()
    }

    private companion object {
        const val CALIBRATION = "calibracao"

        fun device(context: Context): ModelDevice {
            val info = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
            return ModelDevice((info.totalMem shr 20).toInt(), Build.SUPPORTED_ABIS.toSet())
        }

        fun emulator(): Boolean = Build.HARDWARE.lowercase().let { "ranchu" in it || "goldfish" in it || "robolectric" in it } || Build.FINGERPRINT.startsWith("generic")
    }
}

/** Monta o Voice Engine sobre os pilares já iniciados. [host] é o mais externo: `battery.guard(thermal.guard(ram.guard(engine)))`. */
public object VoiceEngineFactory {
    public fun create(
        context: Context, host: AgentOrchestratorHost, memory: MemoryController, battery: BatteryController, instant: InstantEngine,
        catalog: List<VoiceModel> = VoiceModelCatalog.all, options: VoiceOptions = VoiceOptions(),
    ): PocoVoice = PocoVoice(context.applicationContext ?: context, host, memory, battery, instant, catalog, options)
}
