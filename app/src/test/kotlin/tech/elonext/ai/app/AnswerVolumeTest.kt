package tech.elonext.ai.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A resposta sai pelo volume de mídia, que as teclas mudam; e quando ninguém vai ouvir, isso é dito. */
@RunWith(RobolectricTestRunner::class)
class AnswerVolumeTest {
    private val am = RuntimeEnvironment.getApplication().getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Test fun `a voz usa o volume de midia`() = assertEquals(AudioAttributes.USAGE_MEDIA, AudioPlayer.attrs().usage)

    @Test fun `volume no zero e som recusado nao passam em silencio`() {
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        assertNull(AudioPlayer.unheard(am, true))
        assertEquals(AudioPlayer.REFUSED, AudioPlayer.unheard(am, false))
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        assertEquals(AudioPlayer.SILENT, AudioPlayer.unheard(am, true))
    }
}
