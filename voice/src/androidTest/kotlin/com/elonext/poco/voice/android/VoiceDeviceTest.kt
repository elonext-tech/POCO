package com.elonext.poco.voice.android

import android.Manifest
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.battery.android.BatteryIntelligenceFactory
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.android.AndroidActionExecutor
import com.elonext.poco.instant.android.AndroidAppCatalog
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.memory.android.SmartRamFactory
import com.elonext.poco.thermal.android.ThermalControlFactory
import com.elonext.poco.voice.VoiceState
import com.elonext.poco.voice.android.speech.AndroidLocalVoice
import com.elonext.poco.voice.android.vault.KeystoreVault
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.model.VoiceModelCatalog
import com.elonext.poco.voice.onnx.OnnxTuning
import com.elonext.poco.voice.onnx.SileroDetector
import com.elonext.poco.voice.onnx.ZipformerFiles
import com.elonext.poco.voice.onnx.ZipformerRecognizer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore

/** Android de verdade: Keystore, biblioteca nativa, voz do sistema e os seis pilares juntos. Em emulador, nada disto é desempenho de POCO. */
@RunWith(AndroidJUnit4::class)
class VoiceDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before fun grant() = instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)

    @Test fun vaultUsesTheRealKeystoreAndEraseLeavesNothing() {
        val vault = KeystoreVault(context, "teste")
        val file = File(context.noBackupFilesDir, "poco-voice/teste.bin")
        val secret = ByteArray(700) { it.toByte() }
        vault.write(secret)
        assertArrayEquals(secret, KeystoreVault(context, "teste").read())
        assertFalse("conteúdo aberto no disco", String(file.readBytes(), Charsets.ISO_8859_1).contains(String(secret, 0, 16, Charsets.ISO_8859_1)))
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertNull("a chave não pode sair do Keystore", store.getKey("poco-voice-teste", null).encoded)
        assertTrue(vault.erase())
        assertFalse(file.exists()); assertNull(vault.read())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("poco-voice-teste"))
    }

    @Test fun systemVoiceSpeaksLocallyOrSaysWhy() {
        AndroidLocalVoice(context).use { voice ->
            val end = runBlocking { withTimeout(60_000) { voice.speak("Pronto.") } }
            Log.i("PocoVoice", "TTS 0 $end")
            assertTrue("$end", end is SpeechEnd.Completed || end is SpeechEnd.Failed)
        }
    }

    @Test fun sixPillarsTogetherWithoutModelsAnswerWithReason() = runBlocking {
        val engine = PocoEngineFactory.create(context)
        engine.initialize()
        val ram = SmartRamFactory.create(context).also { it.start() }
        val thermal = ThermalControlFactory.create(context, engine).also { it.start() }
        val battery = BatteryIntelligenceFactory.create(context, engine).also { it.start() }
        val host = battery.guard(thermal.guard(ram.guard(engine)))
        val executor = AndroidActionExecutor(context)
        val instant = InstantEngine(InstantPlatform(host, AndroidAppCatalog(context), executor, Build.VERSION.SDK_INT))
        val voice = VoiceEngineFactory.create(context, host, ram, battery, instant)
        try {
            repeat(3) {
                val turn = withTimeout(60_000) { voice.engine.listen() }
                assertTrue("$turn ${turn.reason}", turn.reason in setOf(VoiceReason.NO_SPEECH, VoiceReason.MODEL_MISSING, VoiceReason.NOT_ADMITTED))
                assertEquals(VoiceState.IDLE, voice.engine.state.value)
            }
            assertEquals(3, voice.diagnostics.report().turns)
            assertFalse(voice.forgetSpeaker())
        } finally { voice.close(); (executor as? AutoCloseable)?.close(); battery.close(); thermal.close(); ram.close() }
        assertEquals(VoiceState.CLOSED, voice.engine.state.value)
        // Texto continua funcionando depois que a voz foi encerrada.
        assertTrue(instant.handle(InstantRequest("quanto é dois mais dois")).response.isNotBlank())
    }

    /** Só roda com os modelos copiados por ADB para a pasta do argumento `models`; sem ela conta como pulado, nunca como aprovado. */
    @Test fun realModelsHearRealSpeech() {
        val folder = InstrumentationRegistry.getArguments().getString("models")?.let(::File)
        assumeTrue("sem modelos no aparelho", folder?.isDirectory == true)
        val samples = pcm(File(folder, "fala.wav"))
        SileroDetector(File(folder, "silero_vad.onnx").toPath()).use { vad ->
            val voiced = (0 until samples.size / VoiceAudio.FRAME_SAMPLES).count { vad.probability(samples.copyOfRange(it * VoiceAudio.FRAME_SAMPLES, (it + 1) * VoiceAudio.FRAME_SAMPLES)) > 0.5f }
            assertTrue("$voiced quadros com voz", voiced > 10)
        }
        val loading = System.nanoTime()
        ZipformerRecognizer(VoiceModelCatalog.krokoPortuguese.id, ZipformerFiles.of(folder!!.toPath()), OnnxTuning(2)).use { recognizer ->
            val loaded = System.nanoTime()
            val heard = recognizer.open().use { it.accept(samples); it.finish() }
            val done = System.nanoTime()
            Log.i("PocoVoice", "MODEL 0 {\"loadMs\":${(loaded - loading) / 1_000_000},\"decodeMs\":${(done - loaded) / 1_000_000},\"audioMs\":${samples.size / 16},\"words\":${heard.text.split(' ').size}}")
            assertEquals(File(folder, "fala.txt").readText().trim().lowercase(), heard.text.lowercase().trim(' ', '.', '?', '!'))
        }
    }

    private fun pcm(file: File): FloatArray {
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).position(44) as ByteBuffer
        return FloatArray(data.remaining() / 2) { data.getShort(44 + it * 2) / 32768f }
    }
}
