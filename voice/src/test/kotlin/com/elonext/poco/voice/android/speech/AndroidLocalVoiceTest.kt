package com.elonext.poco.voice.android.speech

import android.app.Application
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 30, 36])
class AndroidLocalVoiceTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val brazil = Locale.forLanguageTag("pt-BR")
    private fun voice(name: String, network: Boolean = false, features: Set<String> = emptySet(), locale: Locale = brazil, quality: Int = Voice.QUALITY_NORMAL) =
        Voice(name, locale, quality, Voice.LATENCY_NORMAL, network, features)

    private fun local(start: Long = 3_000) = AndroidLocalVoice(context, startTimeoutMillis = start)

    @After fun clean() = ShadowTextToSpeech.reset()

    private fun <T> later(block: suspend () -> T): Deferred<T> = CoroutineScope(Dispatchers.IO).async { block() }

    private fun shadow() = ShadowTextToSpeech.getLastTextToSpeechInstance()?.let { shadowOf(it) }

    /** Liga o motor e deixa o Android andar até a fala acabar; com [play] falso para assim que o texto chega ao motor. */
    private fun <T> pump(work: Deferred<T>, code: Int = TextToSpeech.SUCCESS, play: Boolean = true): T? {
        var answered = false
        val end = System.nanoTime() + 20_000_000_000
        while (!work.isCompleted && System.nanoTime() < end) {
            if (!answered) shadow()?.onInitListener?.let { answered = true; it.onInit(code) }
            if (!play && shadow()?.lastSpokenText != null) return null
            if (play) shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return runBlocking { work.await() }
    }

    @Test fun `fala com voz local pt-BR e avisa o comeco`() {
        ShadowTextToSpeech.addVoice(voice("rede", network = true, quality = Voice.QUALITY_VERY_HIGH))
        ShadowTextToSpeech.addVoice(voice("falta", features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED), quality = Voice.QUALITY_VERY_HIGH))
        ShadowTextToSpeech.addVoice(voice("portugal", locale = Locale.forLanguageTag("pt-PT"), quality = Voice.QUALITY_VERY_HIGH))
        ShadowTextToSpeech.addVoice(voice("boa", quality = Voice.QUALITY_HIGH))
        ShadowTextToSpeech.addVoice(voice("comum"))
        val v = local()
        val started = AtomicInteger()
        assertEquals(SpeechEnd.Completed, pump(later { v.speak("São 14:30.", SpeechStyle(rate = 1.5f)) { started.incrementAndGet() } }))
        assertEquals(1, started.get())
        assertEquals("boa", shadow()!!.currentVoice.name)
        assertEquals("android-tts:boa", v.id)
        assertEquals("São quatorze e trinta.", shadow()!!.lastSpokenText)
        v.close()
        assertTrue(shadow()!!.isShutdown)
        assertTrue(runBlocking { v.speak("Oi") } is SpeechEnd.Failed)
    }

    @Test fun `voz so de rede e recusada, voz nao baixada e informada`() {
        ShadowTextToSpeech.addVoice(voice("rede", network = true))
        val v = local()
        assertEquals(SpeechProblem.NO_LOCAL_VOICE, (pump(later { v.speak("Oi") }) as SpeechEnd.Failed).problem)
        assertNull(shadow()!!.lastSpokenText)
        ShadowTextToSpeech.addVoice(voice("falta", features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)))
        assertEquals(SpeechProblem.NOT_INSTALLED, (pump(later { v.speak("Oi") }) as SpeechEnd.Failed).problem)
        assertNull(shadow()!!.lastSpokenText)
        // A pessoa instalou a voz: a mesma instância passa a falar.
        ShadowTextToSpeech.addVoice(voice("boa"))
        assertNull(pump(later { v.check() }))
        assertEquals(SpeechEnd.Completed, pump(later { v.speak("Oi") }))
    }

    @Test fun `motor ausente vira falha e solta a ligacao`() {
        val v = local()
        assertEquals(SpeechProblem.NO_LOCAL_VOICE, (pump(later { v.speak("Oi") }, code = TextToSpeech.ERROR) as SpeechEnd.Failed).problem)
        assertTrue(shadow()!!.isShutdown)
    }

    @Test fun `parar, prazo e fechar encerram a fala`() {
        ShadowTextToSpeech.addVoice(voice("boa"))
        val v = local(start = 600)
        val first = later { v.speak("Oi") }
        pump(first, play = false)
        v.stop()
        assertEquals(SpeechEnd.Interrupted, runBlocking { first.await() })
        assertTrue(shadow()!!.isStopped)
        shadow()!!.clearLastSpokenText()
        val second = later { v.speak("Oi") }
        assertEquals("motor mudo não trava", SpeechProblem.TIMEOUT, (runBlocking { second.await() } as SpeechEnd.Failed).problem)
        shadow()!!.clearLastSpokenText()
        val third = later { v.speak("Oi") }
        while (shadow()!!.lastSpokenText == null) Thread.sleep(2)
        v.close()
        assertEquals(SpeechEnd.Interrupted, runBlocking { third.await() })
        assertFalse(third.isActive)
    }
}
