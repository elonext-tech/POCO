package com.elonext.poco.voice.android.capture

import android.Manifest
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.EffectState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** AudioRecord real. Em emulador confere a ligação com o Android; não diz nada sobre o microfone de um POCO. */
@RunWith(AndroidJUnit4::class)
class MicrophoneDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val microphone = AndroidMicrophone(context)

    @Before fun grant() = instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)

    private fun open(request: CaptureRequest = CaptureRequest()): CaptureSession = when (val start = microphone.open(request)) {
        is CaptureStart.Open -> start.session
        is CaptureStart.Refused -> throw AssertionError("Recusada: ${start.problem} ${start.detail}")
    }

    @Test fun openReadCloseTwentyTimes() {
        repeat(20) { round ->
            open(CaptureRequest(echoCanceller = round % 2 == 0)).use { session ->
                var expected = 0L
                repeat(8) {
                    val got = runBlocking { withTimeout(10_000) { session.next() } }
                    val frame = (got as? Captured.Frame ?: throw AssertionError("$round: $got")).frame
                    assertEquals(expected + frame.lostBefore, frame.position)
                    assertTrue(frame.samples.all { it in -1f..1f })
                    expected = frame.position + frame.samples.size
                }
            }
        }
    }

    @Test fun secondCaptureIsRefusedUntilFirstCloses() {
        val first = open()
        first.use { assertEquals(CaptureProblem.ALREADY_CAPTURING, (AndroidMicrophone(context).open(CaptureRequest()) as CaptureStart.Refused).problem) }
        assertEquals(Captured.Ended(CaptureProblem.CLOSED), runBlocking { first.next() })
        open().close()
    }

    /** O módulo confere a permissão pelo contexto que recebe; retirar a do processo de teste o encerraria. */
    @Test fun withoutPermissionIsRefused() {
        val denied = AndroidMicrophone(AndroidRecorderFactory(context), permitted = { false })
        assertEquals(CaptureProblem.NO_PERMISSION, (denied.open(CaptureRequest()) as CaptureStart.Refused).problem)
    }

    @Test fun capabilitiesAndRealEffects() {
        val capabilities = AudioDevices(context).capabilities()
        assertTrue(capabilities.hasMicrophone)
        assertTrue(capabilities.inputs.isNotEmpty())
        assertTrue(capabilities.formats.isNotEmpty())
        open().use { session ->
            val effects = session.effects
            Log.i("VoiceCapture", "$capabilities $effects")
            if (!capabilities.echoCanceller) assertEquals(EffectState.UNSUPPORTED, effects.echoCanceller) else assertNotEquals(EffectState.UNSUPPORTED, effects.echoCanceller)
            if (!capabilities.noiseSuppressor) assertEquals(EffectState.UNSUPPORTED, session.noiseSuppressor(true)) else assertEquals(session.noiseSuppressor(false), session.effects.noiseSuppressor)
        }
    }
}
