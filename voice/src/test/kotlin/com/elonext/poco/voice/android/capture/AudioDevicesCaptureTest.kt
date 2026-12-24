package com.elonext.poco.voice.android.capture

import android.Manifest
import android.app.Application
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.EffectState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.ReflectionHelpers

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 28, 29, 31, 33, 36])
class AudioDevicesCaptureTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = shadowOf(app.getSystemService(AudioManager::class.java))

    /** O simulador deixa nulas as listas que um aparelho real traz; aqui ficam vazias (não informadas) ou com [rates]. */
    private fun device(type: Int, vararg rates: Int): AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(type).build().also { info ->
        val port = ReflectionHelpers.getField<Any>(info, "mPort")
        for (name in listOf("mChannelMasks", "mChannelIndexMasks", "mFormats")) ReflectionHelpers.setField(port, name, IntArray(0))
        ReflectionHelpers.setField(port, "mSamplingRates", rates)
    }

    @Test fun `tipos de microfone sao distinguidos e o que nao e microfone fica de fora`() {
        val expected = mapOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC to InputKind.BUILT_IN, AudioDeviceInfo.TYPE_BLUETOOTH_SCO to InputKind.BLUETOOTH_CLASSIC,
            AudioDeviceInfo.TYPE_BLE_HEADSET to InputKind.BLUETOOTH_LE, AudioDeviceInfo.TYPE_WIRED_HEADSET to InputKind.WIRED,
            AudioDeviceInfo.TYPE_USB_HEADSET to InputKind.USB, AudioDeviceInfo.TYPE_USB_DEVICE to InputKind.USB, AudioDeviceInfo.TYPE_IP to InputKind.OTHER,
        )
        for ((type, kind) in expected) assertEquals(kind, AudioDevices.kind(type))
        assertEquals(null, AudioDevices.kind(AudioDeviceInfo.TYPE_REMOTE_SUBMIX))
        assertEquals(null, AudioDevices.kind(AudioDeviceInfo.TYPE_TELEPHONY))
    }

    @Test fun `capacidade nao informada e desconhecida, nunca suportada`() {
        audio.setInputDevices(listOf(device(AudioDeviceInfo.TYPE_BUILTIN_MIC)))
        val silent = AudioDevices(app).inputs().single()
        assertEquals(Support.UNKNOWN, silent.supportsRate(16_000)); assertEquals(Support.UNKNOWN, silent.supportsChannels(1)); assertEquals(Support.UNKNOWN, silent.supportsEncoding(AudioFormat.ENCODING_PCM_16BIT))
        audio.setInputDevices(listOf(device(AudioDeviceInfo.TYPE_USB_HEADSET, 48_000)))
        val known = AudioDevices(app).inputs().single()
        assertEquals(Support.YES, known.supportsRate(48_000)); assertEquals(Support.NO, known.supportsRate(16_000))
    }

    @Test fun `ligar e retirar um microfone avisa uma vez, e fechar silencia`() {
        val seen = ArrayList<List<InputKind>>()
        val watch = AudioDevices(app).watch { list -> seen += list.map { it.kind } }
        shadowOf(Looper.getMainLooper()).idle()
        val before = seen.size
        val headset = device(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        audio.addInputDevice(headset, true); shadowOf(Looper.getMainLooper()).idle()
        assertTrue(InputKind.WIRED in seen.last()); assertEquals(before + 1, seen.size)
        audio.removeInputDevice(headset, true); shadowOf(Looper.getMainLooper()).idle()
        assertFalse(InputKind.WIRED in seen.last()); assertEquals(before + 2, seen.size)
        watch.close()
        audio.addInputDevice(headset, true); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(before + 2, seen.size)
    }

    @Test fun `permissao e conferida em cada abertura e o AudioRecord simulado abre, le e fecha`() {
        val mic = AndroidMicrophone(app)
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertEquals(CaptureProblem.NO_PERMISSION, (mic.open(CaptureRequest()) as CaptureStart.Refused).problem)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val source = object : ShadowAudioRecord.AudioRecordSource {
            override fun readInFloatArray(audioData: FloatArray, offsetInFloats: Int, sizeInFloats: Int, isBlocking: Boolean): Int {
                Thread.sleep(5)
                audioData.fill(0.25f, offsetInFloats, offsetInFloats + sizeInFloats)
                return sizeInFloats
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
        repeat(3) {
            val session = (mic.open(CaptureRequest()) as CaptureStart.Open).session
            val first = runBlocking { session.next() }
            assertTrue("$first", first is Captured.Frame)
            assertEquals(EffectState.UNSUPPORTED, session.effects.echoCanceller)
            session.close()
            assertEquals(Captured.Ended(CaptureProblem.CLOSED), runBlocking { session.next() })
        }
    }

    @Test fun `capacidades vem do sistema`() {
        val c = AudioDevices(app).capabilities()
        assertTrue(c.formats.all { it.minBufferBytes > 0 }); assertFalse(c.echoCanceller)
    }
}
