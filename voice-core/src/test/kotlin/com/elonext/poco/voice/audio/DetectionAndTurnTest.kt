package com.elonext.poco.voice.audio

import com.elonext.poco.voice.audio.PhraseCompleteness.COMPLETE
import com.elonext.poco.voice.audio.PhraseCompleteness.INCOMPLETE
import com.elonext.poco.voice.audio.PhraseCompleteness.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionAndTurnTest {
    // Detector por energia

    @Test fun `detector por energia separa vogal de silencio e de ruido constante`() {
        val vad = EnergyVoiceDetector()
        val noise = Sounds.noise(512 * 200, 0.01f)
        val quiet = Sounds.frames(noise).map(vad::probability)
        assertTrue("falso alarme", quiet.drop(100).count { it >= 0.5f } <= 2)
        val voice = Sounds.vowel(512 * 30, 0.06f)
        val mixed = FloatArray(voice.size) { voice[it] + noise[it] }
        assertTrue(Sounds.frames(mixed).map(vad::probability).all { it > 0.6f })
        assertEquals(0f, vad.probability(FloatArray(512)), 0f)
    }

    @Test fun `piso de ruido se adapta quando o ambiente fica barulhento`() {
        val vad = EnergyVoiceDetector()
        repeat(100) { vad.probability(Sounds.noise(512, 0.0005f, it)) }
        val louder = List(200) { vad.probability(Sounds.noise(512, 0.03f, it)) }
        assertTrue("logo depois da mudança pode errar; em 3 s o piso alcança", louder.drop(110).count { it >= 0.5f } <= 1)
        val voice = Sounds.vowel(512 * 20, 0.12f); val noise = Sounds.noise(512 * 20, 0.03f, 9)
        assertTrue(Sounds.frames(FloatArray(voice.size) { voice[it] + noise[it] }).all { vad.probability(it) > 0.5f })
    }

    @Test fun `detector por energia aguenta amostra invalida e se identifica`() {
        val vad = EnergyVoiceDetector()
        vad.probability(FloatArray(512) { Float.NaN })
        vad.reset()
        assertTrue(vad.probability(Sounds.vowel(512, 0.1f)) in 0f..1f)
        assertEquals("energy-v1", vad.id)
        assertTrue(EnergyVoiceDetector.LIMITATION.contains("Sem o modelo"))
    }

    // Porta de fala

    @Test fun `silencio e ruido nunca chegam ao reconhecedor`() {
        val gate = SpeechGate()
        repeat(500) {
            val loud = it % 2 == 0
            val r = gate.accept(Sounds.frame(it, if (loud) Sounds.noise(512, 0.05f, it) else FloatArray(512)), if (it % 5 == 0) 0.95f else 0.1f)
            assertTrue(r.frames.isEmpty())
            assertEquals(if (loud) SoundState.NOISE else SoundState.SILENCE, r.state)
        }
    }

    @Test fun `abertura devolve o audio de antes da fala, em ordem e sem repetir`() {
        val gate = SpeechGate()
        repeat(40) { gate.accept(Sounds.frame(it), 0.1f) }
        val sent = ArrayList<Long>()
        for (i in 40 until 60) sent += gate.accept(Sounds.frame(i), 0.9f).frames.map { it.position / 512 }
        assertEquals((30L..59L).toList(), sent)
    }

    @Test fun `histerese segura a fala com probabilidade oscilando`() {
        val gate = SpeechGate()
        repeat(3) { gate.accept(Sounds.frame(it), 0.8f) }
        repeat(50) { assertEquals(SoundState.SPEECH, gate.accept(Sounds.frame(it + 3), if (it % 2 == 0) 0.4f else 0.2f).state) }
    }

    @Test fun `frase com pausas chega inteira, contra frases cortadas por pausas`() {
        val gate = SpeechGate()
        val sent = ArrayList<Long>()
        // Fala, 600 ms de pausa, fala: a cauda e o áudio guardado cobrem a pausa toda.
        for (i in 0 until 60) sent += gate.accept(Sounds.frame(i), if (i in 20 until 39) 0.05f else 0.9f).frames.map { it.position / 512 }
        assertEquals((0L..59L).toList(), sent)
    }

    // Fim de fala

    private class Turn(val end: EndOfSpeech = EndOfSpeech()) {
        var ms = 0
        fun voice(ms: Int) = feed(ms, true, UNKNOWN)
        fun pause(ms: Int, c: PhraseCompleteness = UNKNOWN) = feed(ms, false, c)
        private fun feed(total: Int, voiced: Boolean, c: PhraseCompleteness): TurnEnd? {
            repeat(total / 32) { ms += 32; end.accept(voiced, c)?.let { return it } }
            return null
        }
    }

    @Test fun `pausas curtas, respiracao e hesitacao nao encerram, contra frases cortadas por pausas`() {
        val t = Turn()
        assertNull(t.voice(900)); assertNull(t.pause(400))
        assertNull(t.voice(600)); assertNull(t.pause(700))
        assertNull(t.voice(300)); assertNull(t.pause(1_400, INCOMPLETE))
        assertNull(t.voice(800))
        assertEquals(TurnEnd.SILENCE, t.pause(2_500))
    }

    @Test fun `espera cresce de frase completa para incompleta e tem limite`() {
        fun wait(c: PhraseCompleteness, s: EndOfSpeechSettings = EndOfSpeechSettings()): Int { val t = Turn(EndOfSpeech(s)); t.voice(960); val from = t.ms; assertNotNull(t.pause(5_000, c)); return t.ms - from }
        assertEquals(512, wait(COMPLETE)); assertTrue(wait(UNKNOWN) in 1_200..1_216); assertEquals(1_600, wait(INCOMPLETE))
        assertTrue(wait(INCOMPLETE, EndOfSpeechSettings(pace = 1.5f)) in 2_400..2_432)
        assertTrue(wait(COMPLETE, EndOfSpeechSettings(pace = 0.8f)) in 400..432)
    }

    @Test fun `quem pausou muito e continuou ganha mais espera, sem passar do limite`() {
        val end = EndOfSpeech()
        val t = Turn(end)
        t.voice(500); assertNull(t.pause(1_500, INCOMPLETE)); t.voice(500)
        assertTrue(end.waitMs(UNKNOWN) in 1_700..2_000)
        assertEquals(500, end.waitMs(COMPLETE))
        assertTrue(end.waitMs(INCOMPLETE) <= EndOfSpeechSettings.MAX_WAIT_MS)
    }

    @Test fun `estalo isolado nao reinicia a espera e voz retomada nao e cortada`() {
        val end = EndOfSpeech(EndOfSpeechSettings(unknownMs = 800))
        repeat(20) { end.accept(true) }
        repeat(22) { assertNull(end.accept(false)) }
        assertNull(end.accept(true)) // estalo de um quadro
        assertNull("com voz nunca encerra", end.accept(true))
        assertEquals(TurnEnd.SILENCE, end.accept(false))
    }

    @Test fun `cada fim tem motivo proprio e nao muda depois`() {
        val none = Turn(); assertEquals(TurnEnd.NO_SPEECH, none.pause(20_000)); assertTrue(none.ms in 6_000..6_032)
        val long = Turn(); assertEquals(TurnEnd.MAX_DURATION, long.voice(60_000)); assertTrue(long.ms in 30_000..30_032)
        val stopped = EndOfSpeech(); stopped.accept(true)
        assertEquals(TurnEnd.INTERRUPTED, stopped.interrupt()); assertEquals(TurnEnd.INTERRUPTED, stopped.accept(true))
        assertEquals(TurnEnd.NO_SPEECH, none.end.interrupt())
        none.end.reset(); assertNull(none.end.end); assertFalse(none.end.started)
    }
}
