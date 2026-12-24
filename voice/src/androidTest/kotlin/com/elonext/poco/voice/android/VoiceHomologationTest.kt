package com.elonext.poco.voice.android

import android.Manifest
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.voice.android.capture.AndroidMicrophone
import com.elonext.poco.voice.android.capture.AudioDevices
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.sqrt

/** Fatos para `tools/homologation/voice_physical.py`. Nenhum som é gravado: saem contagens, níveis e tempos. */
@RunWith(AndroidJUnit4::class)
class VoiceHomologationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val seconds = InstrumentationRegistry.getArguments().getString("seconds")?.toInt() ?: 5

    @Before fun grant() = instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)

    private fun open(): CaptureSession = (AndroidMicrophone(context).open(CaptureRequest()) as? CaptureStart.Open ?: throw AssertionError("microfone recusado")).session

    private fun publish(kind: String, json: String) = json.chunked(3_000).forEachIndexed { i, part -> Log.i("PocoVoice", "$kind $i $part") }

    @Test fun capabilities() {
        val c = AudioDevices(context).capabilities()
        val inputs = c.inputs.joinToString(",") { "{\"kind\":\"${it.kind}\"}" }
        val formats = c.formats.joinToString(",") { "{\"rate\":${it.sampleRate},\"float\":${it.floatSamples},\"buffer\":${it.minBufferBytes}}" }
        val effects = open().use { it.effects }
        publish("CAPS", "{\"inputs\":[$inputs],\"formats\":[$formats],\"echoCanceller\":\"${effects.echoCanceller}\",\"noiseSuppressor\":\"${effects.noiseSuppressor}\",\"automaticGain\":\"${effects.automaticGain}\"}")
        assertTrue(c.inputs.isNotEmpty())
    }

    @Test fun continuousCaptureAndReopening() {
        var frames = 0; var lost = 0L; var energy = 0.0; var worstGapMs = 0L
        open().use { session ->
            runBlocking {
                val until = System.nanoTime() + seconds * 1_000_000_000L
                var last = System.nanoTime()
                while (System.nanoTime() < until) {
                    val got = withTimeout(10_000) { session.next() } as? Captured.Frame ?: throw AssertionError("captura terminou sozinha")
                    val now = System.nanoTime()
                    worstGapMs = maxOf(worstGapMs, (now - last) / 1_000_000); last = now
                    frames++; lost += got.frame.lostBefore
                    energy += got.frame.samples.sumOf { (it * it).toDouble() } / got.frame.samples.size
                }
            }
        }
        val cycles = 20
        val reopened = (1..cycles).count { open().use { s -> runBlocking { withTimeout(10_000) { s.next() } } is Captured.Frame } }
        val level = sqrt(energy / maxOf(frames, 1))
        publish("CAPTURE", "{\"seconds\":$seconds,\"frames\":$frames,\"lostSamples\":$lost,\"worstGapMs\":$worstGapMs,\"level\":${"%.6f".format(Locale.ROOT, level)},\"silent\":${level == 0.0},\"cycles\":$cycles,\"reopened\":$reopened}")
        assertTrue("$frames quadros em $seconds s", frames >= seconds * 1000 / 32 * 0.9)
        assertTrue("$reopened de $cycles", reopened == cycles)
    }
}
