package com.elonext.poco.voice.android.capture

import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectedMicrophoneTest {
    /** A preferência foi aceita, mas a rota efetiva pode mudar a cada leitura. */
    private class RouteSequence(private val routes: List<Int?>) : RecorderFactory, Recorder {
        override val format = CaptureFormat(16_000, true, 4_096)
        private var index = -1
        var releases = 0
        override fun formats() = listOf(format)
        override fun hasDevice(id: Int) = id == 7
        override fun echoCancellerAvailable() = false
        override fun create(format: CaptureFormat, forConversation: Boolean, deviceId: Int?) = this
        override fun effect(kind: Effect, recorder: Recorder): EffectControl? = null
        override fun start() = true
        override fun silenced() = false
        override fun routedDevice() = routes[index]
        override fun read(into: FloatArray): Int {
            if (++index >= routes.size) return -3
            into.fill(0.25f)
            return into.size
        }
        override fun stop() = Unit
        override fun release() { releases++ }
    }

    private fun checkRoute(vararg routes: Int?) = runBlocking {
        val recorder = RouteSequence(routes.toList())
        val mic = AndroidMicrophone(recorder) { true }
        val start = mic.open(CaptureRequest(deviceId = 7)) as CaptureStart.Open
        start.session.use { session ->
            repeat(routes.size - 1) { assertTrue(session.next() is Captured.Frame) }
            assertEquals(Captured.Ended(CaptureProblem.DISCONNECTED), session.next())
        }
        assertEquals(1, recorder.releases)
    }

    @Test fun `recusa outro microfone desde o primeiro quadro`() = checkRoute(3)
    @Test fun `recusa rota que o sistema nao pode confirmar`() = checkRoute(null)
    @Test fun `troca de rota entre dois quadros nao entrega audio do segundo microfone`() = checkRoute(7, 3)
}
