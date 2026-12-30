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
        /** Each engine opened has its own voices; without this, the ones of the test above. */
        private val at = opened++
        @org.robolectric.annotation.Implementation override fun getVoices(): MutableSet<Voice> = if (byEngine.isEmpty()) super.getVoices() else byEngine[minOf(at, byEngine.size - 1)].toMutableSet()
        @org.robolectric.annotation.Implementation fun getDefaultVoice(): Voice? = usual
        @org.robolectric.annotation.Implementation fun getDefaultEngine(): String = "motor-1"
        @org.robolectric.annotation.Implementation fun getEngines(): List<TextToSpeech.EngineInfo> = (1..maxOf(1, byEngine.size)).map { n -> TextToSpeech.EngineInfo().apply { name = "motor-$n" } }
    }
    private val errors = ArrayList<String>(); private val speaking = ArrayList<Boolean>()
    private var network = false
    private val levels = ArrayList<Float>()
    private lateinit var out: UtteranceOutput

    private fun voice(name: String, country: String, quality: Int, net: Boolean = false, missing: Boolean = false) = ShadowTextToSpeech.addVoice(
        Voice(name, Locale.Builder().setLanguage("pt").setRegion(country).build(), quality, Voice.LATENCY_NORMAL, net, if (missing) setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) else emptySet()))
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun tts(): ShadowTextToSpeech = Shadow.extract(ShadowTextToSpeech.getLastTextToSpeechInstance())

    private fun say(text: String): Long {
        out = SystemVoice.create(RuntimeEnvironment.getApplication(), object : SpeechOutput.Listener {
            override fun onSpeaking(on: Boolean) { speaking += on }
            override fun onError(m: String) { errors += m }
        }, {}, {}, { VoiceManner.PLAIN }, { network }, { levels += it })
        val g = out.begin()
        for (c in SpeechPlanner(Pronunciation()).plan(text)) out.enqueue(g, c)
        tts().onInitListener.onInit(TextToSpeech.SUCCESS); idle()
        return g
    }
    @After fun close() { if (this::out.isInitialized) out.close(); ShadowTextToSpeech.reset(); spoken.clear(); ids.clear(); byEngine = emptyList(); opened = 0; usual = null }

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

    private fun made(name: String, country: String) = Voice(name, Locale.Builder().setLanguage("pt").setRegion(country).build(), Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet())
    private fun nextEngine() { repeat(3) { tts().onInitListener.onInit(TextToSpeech.SUCCESS); idle() } }

    @Test fun aBrazilianVoiceOfAnotherEngineComesBeforeThePortugueseOfTheFirst() {
        byEngine = listOf(setOf(made("pt-1", "PT")), setOf(made("br-2", "BR")))
        say("São oito horas."); nextEngine()
        assertEquals(listOf("br-2"), spoken.map { it.first }); assertTrue("$errors", errors.isEmpty())
    }

    @Test fun withoutBrazilianAnywhereTheOtherPortugueseStillAnswers() {
        byEngine = listOf(setOf(made("pt-1", "PT")), setOf(made("pt-2", "PT")))
        say("São oito horas."); nextEngine()
        assertEquals(1, spoken.size); assertTrue("$errors", errors.isEmpty())
    }

    @Test fun theVoiceTheOwnerChoseInAndroidIsKept() {
        voice("br-boa", "BR", Voice.QUALITY_HIGH); voice("br-escolhida", "BR", Voice.QUALITY_NORMAL); usual = made("br-escolhida", "BR")
        say("São oito horas.")
        assertEquals("br-escolhida", tts().currentVoice!!.name)
    }

    @Test fun theLevelIsTheOneOfTheSoundAndNothingIsMadeUp() {
        voice("br-1", "BR", Voice.QUALITY_HIGH); say("São oito horas.")
        val l = tts().utteranceProgressListener; val main = shadowOf(android.os.Looper.getMainLooper())
        l.onStart(ids[0]); main.idleFor(java.time.Duration.ofMillis(200))
        assertTrue("sem som medido não há nível: $levels", levels.isEmpty())
        l.onBeginSynthesis(ids[0], 16000, android.media.AudioFormat.ENCODING_PCM_16BIT, 1)
        val half = ByteArray(16000 * 2) { if (it % 2 == 0) 0 else 0x40 }     // 1 s at half of the scale
        l.onAudioAvailable(ids[0], half.copyOfRange(0, 1001)); l.onAudioAvailable(ids[0], half.copyOfRange(1001, half.size))
        main.idleFor(java.time.Duration.ofMillis(300))
        assertTrue("$levels", levels.isNotEmpty() && levels.all { Math.abs(it - .5f) < .01f })
        main.idleFor(java.time.Duration.ofSeconds(1)); assertEquals("o som medido acabou", 0f, levels.last())
        l.onDone(ids[0]); val n = levels.size; main.idleFor(java.time.Duration.ofSeconds(1)); assertEquals(n, levels.size)
    }

    private companion object { var byEngine: List<Set<Voice>> = emptyList(); var opened = 0; var usual: Voice? = null; val spoken = ArrayList<Pair<String, String>>(); val ids = ArrayList<String>() }
}
