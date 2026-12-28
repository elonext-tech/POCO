package com.elonext.poco.voice

import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.voice.audio.AdaptiveGain
import com.elonext.poco.voice.audio.Levels
import com.elonext.poco.voice.audio.RecognitionQuality
import com.elonext.poco.voice.audio.SuppressorTrial
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.EffectState
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.VoiceModelRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Um teste por erro do antigo JARVIS listado no pedido. O décimo, "falhas ocultadas por testes simulados", é conferido em
 * `tests/voice` sobre os relatórios medidos com modelo real e voz humana. Aqui o som e o texto do modelo são roteiros.
 */
class JarvisRegressionTest {
    private fun run(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, block) }
    private val phrase = quiet(3) + voiced(20) + quiet(60)

    @Test fun `01 FF nunca e descartado`() = run {
        for (heard in listOf("Abre o FF", "abre o efe efe", "Abra o EF", "Abra o F", "Abra o IFF", "Abreofef")) {
            val room = Room(listOf(heard), phrase)
            room.engine.listen()
            assertEquals(heard, listOf<Action>(Action.OpenApp(FREE_FIRE)), room.phone.executor.done.toList())
        }
    }

    @Test fun `02 WhatsApp abre em todas as formas comuns`() = run {
        for (heard in listOf("Abre o WhatsApp", "abre o zap", "abre o zap zap", "abre o Whats", "abre o What's", "abre o whats app", "abra o WhatsApp por favor", "Tá, bora abriu o zap")) {
            val room = Room(listOf(heard), phrase)
            val turn = room.engine.listen()
            assertEquals("$heard: ${turn.outcome}", listOf<Action>(Action.OpenApp(WHATSAPP)), room.phone.executor.done.toList())
        }
    }

    @Test fun `03 o microfone e solto depois de cada turno e de cada falha`() = run {
        val scripts = List(40) { i -> when (i % 4) { 0 -> phrase; 1 -> quiet(250); 2 -> voiced(10) + listOf<Any>(CaptureProblem.READ_ERROR); else -> listOf<Any>(CaptureProblem.SILENCED) } }
        val room = Room(listOf("que horas são"), *scripts.toTypedArray())
        repeat(40) { room.engine.listen() }
        assertEquals(40, room.mic.opened.get())
        assertEquals(40, room.mic.closed.get())
        assertEquals(VoiceState.IDLE, room.engine.state.value)
    }

    @Test fun `04 fala fraca de longe chega ao nivel do modelo`() {
        val gain = AdaptiveGain()
        val far = FloatArray(512) { (0.01 * sin(2 * PI * 220 * it / 16_000)).toFloat() }
        var out = far
        repeat(60) { out = gain.process(far, 1f) }
        assertTrue("${Levels.rms(out)}", Levels.rms(out) >= 4 * Levels.rms(far))
        assertTrue(Levels.peak(out) <= 1f)
    }

    @Test fun `05 a resposta falada nunca se desliga sozinha`() = run {
        val room = Room(listOf("que horas são"), *Array(12) { phrase })
        repeat(12) { assertEquals(null, room.engine.listen().metrics.voiceProblem) }
        assertEquals(12, room.voice!!.said.size)
        val broken = Room(listOf("que horas são"), phrase, voice = FakeVoice(problem = SpeechProblem.ENGINE_ERROR))
        val turn = broken.engine.listen()
        assertEquals("a falta de voz é informada, não escondida", SpeechProblem.ENGINE_ERROR, turn.metrics.voiceProblem)
        assertEquals(SpeechProblem.NO_LOCAL_VOICE, Room(listOf("que horas são"), phrase, voice = null).engine.listen().metrics.voiceProblem)
    }

    @Test fun `06 pausa no meio da frase nao corta o pedido`() = run {
        // "Abre o…" [1,1 s de pausa] "…WhatsApp"
        lateinit var room: Room
        val understood: suspend () -> Unit = { while (room.engine.partial.value == null) delay(1) }
        room = Room(listOf("abre o WhatsApp"), quiet(3) + voiced(24) + listOf<Any>(understood) + quiet(34) + voiced(20) + quiet(80), partials = { if (it < 60) "abre o" else "abre o WhatsApp" })
        val turn = room.engine.listen()
        assertTrue((turn.outcome as VoiceOutcome.Understood).done)
        assertTrue("fala inteira no modelo", room.recognizer.samples >= 44 * 512)
        assertEquals(1, room.mic.opened.get())
    }

    @Test fun `07 supressor so liga com ganho medido`() {
        assertFalse(CaptureRequest().noiseSuppressor)
        val worse = SuppressorTrial()
        repeat(20) { worse.record(RecognitionQuality(wordErrorRate = 0.05f), RecognitionQuality(wordErrorRate = 0.10f)) }
        assertFalse(worse.decision.enabled)
        val better = SuppressorTrial()
        repeat(20) { better.record(RecognitionQuality(wordErrorRate = 0.20f), RecognitionQuality(wordErrorRate = 0.05f)) }
        assertTrue(better.decision.enabled)
    }

    @Test fun `08 a propria voz nao vira comando`() = run {
        // Duplex: a sobra de eco passa pelo cancelador, corta a resposta em "WhatsApp…" e o modelo transcreve esse pedaço.
        val voice = FakeVoice(hold = true)
        val playing: suspend () -> Unit = { while (voice.said.isEmpty()) delay(2); delay(20) }
        val room = Room(listOf("abre o zap", "WhatsApp"), quiet(3) + voiced(20) + quiet(60) + listOf<Any>(playing) + quiet(11) + voiced(9) + quiet(60), effects = CaptureEffects(echoCanceller = EffectState.ON), voice = voice)
        val turn = room.engine.listen()
        assertEquals("${room.turns}: ${voice.said}", 1, room.phone.executor.done.size)
        assertEquals("$turn", VoiceReason.ECHO, turn.reason)
        assertEquals("não fala por cima do próprio eco", 1, voice.said.size)
    }

    @Test fun `09 so um reconhecedor fica na memoria e ele sai quando pedem`() = run {
        val room = Room(listOf("abre o zap"), phrase, phrase)
        room.engine.listen(); room.engine.listen()
        assertEquals(setOf(VoiceModelRole.FAST_RECOGNIZER), room.models.active)
        assertEquals(RECOGNIZER.memoryBytes, room.broker.held.get())
        assertEquals(RECOGNIZER.memoryBytes, room.models.release())
        assertEquals(0L, room.broker.held.get())
    }

    @Test fun `11 reconhecimento nao reinicia para sempre`() = run {
        val room = Room(listOf("x"), *Array(30) { listOf<Any>(CaptureProblem.SYSTEM_ERROR) })
        val turn = room.engine.listen()
        assertEquals(3, room.mic.opened.get())
        assertEquals(VoiceReason.MICROPHONE, turn.reason)
        val gate = CompletableDeferred<Unit>()
        val again = Room(listOf("x"), phrase, failures = Int.MAX_VALUE).engine.listen { gate.complete(Unit) }
        assertEquals(2, again.metrics.recognitionAttempts)
        delay(100)
        assertEquals("nada volta a ouvir sozinho", 3, room.mic.opened.get())
    }
}
