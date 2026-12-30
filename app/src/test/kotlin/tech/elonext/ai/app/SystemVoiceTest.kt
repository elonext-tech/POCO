package tech.elonext.ai.app

import android.app.Application
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowTextToSpeech
import tech.elonext.ai.voice.Pronunciation
import tech.elonext.ai.voice.SpeechOutput
import tech.elonext.ai.voice.SpeechPlanner
import tech.elonext.ai.voice.UtteranceOutput
import tech.elonext.ai.voice.VoiceManner

/** A voz do celular com um TextToSpeech de teste: a melhor é escolhida, a que falha dá lugar à próxima e a frase é dita. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [SystemVoiceTest.QuietTts::class])
class SystemVoiceTest {
    /** O do Robolectric avisa sozinho que terminou; este só anota, e o teste diz o que aconteceu com cada frase. */
    @org.robolectric.annotation.Implements(TextToSpeech::class)
    class QuietTts : ShadowTextToSpeech() {
        @org.robolectric.annotation.Implementation
        override fun speak(text: CharSequence, queue: Int, params: android.os.Bundle?, id: String): Int { spoken += currentVoice!!.name to text.toString(); ids += id; return TextToSpeech.SUCCESS }
    }
    private val errors = ArrayList<String>(); private val speaking = ArrayList<Boolean>()
    private var network = false
    private lateinit var out: UtteranceOutput

    private fun voice(name: String, country: String, quality: Int, net: Boolean = false, missing: Boolean = false) = ShadowTextToSpeech.addVoice(
        Voice(name, Locale.Builder().setLanguage("pt").setRegion(country).build(), quality, Voice.LATENCY_NORMAL, net, if (missing) setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) else emptySet()))
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun tts(): ShadowTextToSpeech = Shadow.extract(ShadowTextToSpeech.getLastTextToSpeechInstance())

    private fun say(text: String): Long {
        out = SystemVoice.create(RuntimeEnvironment.getApplication(), object : SpeechOutput.Listener {
            override fun onSpeaking(on: Boolean) { speaking += on }
            override fun onError(m: String) { errors += m }
        }, {}, {}, { VoiceManner.PLAIN }, { network })
        val g = out.begin()
        for (c in SpeechPlanner(Pronunciation()).plan(text)) out.enqueue(g, c)
        tts().onInitListener.onInit(TextToSpeech.SUCCESS); idle()
        return g
    }
    @After fun close() { if (this::out.isInitialized) out.close(); ShadowTextToSpeech.reset(); spoken.clear(); ids.clear() }

    @Test fun theBestBrazilianVoiceOfThePhoneAnswers() {
        voice("pt-pt-otima", "PT", Voice.QUALITY_VERY_HIGH); voice("br-comum", "BR", Voice.QUALITY_NORMAL); voice("br-boa", "BR", Voice.QUALITY_HIGH)
        voice("br-rede", "BR", Voice.QUALITY_VERY_HIGH, net = true); voice("br-falta", "BR", Voice.QUALITY_VERY_HIGH, missing = true)
        say("São oito horas.")
        assertEquals("br-boa", tts().currentVoice!!.name)
        assertTrue("aceitar a frase ainda não é som", speaking.isEmpty())
        tts().utteranceProgressListener.onStart(ids[0]); idle()
        assertEquals(listOf(true), speaking); assertTrue("$errors", errors.isEmpty())
        assertTrue("$spoken", spoken.single().second.contains("oito"))
    }

    @Test fun aVoiceThatFailsGivesTheSentenceToTheNext() {
        voice("br-1", "BR", Voice.QUALITY_HIGH); voice("br-2", "BR", Voice.QUALITY_NORMAL)
        say("São oito horas.")
        val listener = tts().utteranceProgressListener
        listener.onStart(ids[0]); idle()
        listener.onError(ids[0], TextToSpeech.ERROR_SYNTHESIS); idle()
        assertEquals("br-2", tts().currentVoice!!.name)
        assertEquals("a mesma frase, de novo", listOf("br-1", "br-2"), spoken.map { it.first }); assertEquals(spoken[0].second, spoken[1].second)
        assertTrue("$errors", errors.isEmpty()); assertTrue("ainda falando", out.speaking())
        listener.onDone(ids[0]); idle()      // aviso atrasado da voz que falhou
        assertTrue(out.speaking())
        listener.onDone(ids[1]); idle()
        assertEquals(listOf(true, false), speaking)
    }

    @Test fun whenAllFailItIsSaidAndNothingHangs() {
        voice("br-1", "BR", Voice.QUALITY_HIGH)
        say("São oito horas.")
        tts().utteranceProgressListener.onError(ids[0], TextToSpeech.ERROR_SERVICE)
        repeat(3) { idle() }
        assertEquals(1, errors.size)
        assertEquals("nunca houve som, e o fim é avisado", listOf(false), speaking)
    }

    @Test fun aVoiceThatUsesTheNetworkNeedsTheOwnersYes() {
        voice("br-rede", "BR", Voice.QUALITY_VERY_HIGH, net = true)
        say("São oito horas."); idle()
        assertTrue("$errors", errors.single().contains("usa a internet"))
        out.close(); errors.clear(); speaking.clear(); network = true
        say("São oito horas."); idle()
        assertEquals("br-rede", tts().currentVoice!!.name)
        assertTrue("$errors", errors.isEmpty())
    }

    private companion object { val spoken = ArrayList<Pair<String, String>>(); val ids = ArrayList<String>() }
}
