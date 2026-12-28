package com.elonext.poco.voice.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SuppressorAndCalibrationTest {
    private fun wer(x: Float) = RecognitionQuality(wordErrorRate = x)
    private fun sure(x: Float) = RecognitionQuality(confidence = x)

    @Test fun `supressor comeca desligado e so liga com ganho medido`() {
        val t = SuppressorTrial()
        assertEquals(SuppressorDecision(false, SuppressorReason.NOT_MEASURED, 0, null), t.decision)
        repeat(7) { assertFalse(t.record(wer(0.3f), wer(0.2f)).enabled) }
        assertEquals(SuppressorReason.PROVEN_GAIN, t.record(wer(0.3f), wer(0.2f)).reason)
        val none = SuppressorTrial()
        repeat(30) { none.record(wer(0.2f), wer(0.19f)) }
        assertEquals(SuppressorReason.NO_PROVEN_GAIN, none.decision.reason); assertFalse(none.decision.enabled)
    }

    @Test fun `supressor que piora a transcricao se desliga sozinho e guarda o motivo`() {
        val t = SuppressorTrial(SuppressorDecision(true, SuppressorReason.PROVEN_GAIN, 8, 0.1f))
        t.record(sure(0.8f), sure(0.7f)); t.record(sure(0.8f), sure(0.79f))
        val off = t.record(sure(0.9f), sure(0.8f))
        assertFalse(off.enabled); assertEquals(SuppressorReason.GOT_WORSE, off.reason); assertTrue(off.meanGain!! < 0)
        repeat(30) { assertFalse("não religa sozinho", t.record(sure(0.5f), sure(0.9f)).enabled) }
        t.reset(); assertEquals(SuppressorReason.NOT_MEASURED, t.decision.reason)
    }

    @Test fun `erro de palavras vale mais que confianca, e sem dado nada muda`() {
        val t = SuppressorTrial()
        repeat(8) { t.record(RecognitionQuality(0.5f, 0.1f), RecognitionQuality(0.99f, 0.3f)) }
        assertFalse(t.decision.enabled)
        val before = t.decision
        assertSame(before, t.record(sure(0.4f), wer(0.1f)))
        assertEquals(SuppressorReason.UNAVAILABLE, t.unavailable().reason)
    }

    /** Alterna fala e pausa; devolve amostra e trechos. */
    private fun sample(phrases: Int = 5, speechMs: Int = 1_200, pauseMs: Int = 400, voice: Float = 0.05f, noise: Float = 0.001f): Pair<FloatArray, List<SpeechSpan>> {
        val s = speechMs * 16; val p = pauseMs * 16
        val x = Sounds.noise(p + phrases * (s + p), noise)
        val spans = List(phrases) { SpeechSpan(p + it * (s + p), p + it * (s + p) + s) }
        for (span in spans) Sounds.vowel(s, voice).forEachIndexed { i, v -> x[span.start + i] += v }
        return x to spans
    }
    private fun accepted(o: CalibrationOutcome) = o as CalibrationOutcome.Accepted
    private fun problem(o: CalibrationOutcome) = (o as CalibrationOutcome.Refused).problem

    @Test fun `medidas mudam ganho, fim de fala e deteccao dentro dos limites`() {
        val low = sample(voice = 0.01f, noise = 0.0005f).let { (x, s) -> accepted(VoiceCalibration.measure(x, s)).profile }
        val loud = sample(voice = 0.2f, noise = 0.02f).let { (x, s) -> accepted(VoiceCalibration.measure(x, s)).profile }
        assertTrue(low.gain.initialGain > 8f); assertTrue(loud.gain.initialGain < 1f)
        assertTrue(loud.gain.maxGain < low.gain.maxGain)
        assertTrue(loud.gate.noiseRms > low.gate.noiseRms); assertTrue(loud.gate.enter > low.gate.enter)
        val slow = sample(pauseMs = 900).let { (x, s) -> accepted(VoiceCalibration.measure(x, s)).profile }
        val fast = sample(pauseMs = 300).let { (x, s) -> accepted(VoiceCalibration.measure(x, s)).profile }
        assertEquals(EndOfSpeechSettings.MAX_PACE, slow.endOfSpeech.pace, 0f); assertEquals(EndOfSpeechSettings.MIN_PACE, fast.endOfSpeech.pace, 0f)
        assertTrue(EndOfSpeech(slow.endOfSpeech).waitMs(PhraseCompleteness.UNKNOWN) > EndOfSpeech(fast.endOfSpeech).waitMs(PhraseCompleteness.UNKNOWN))
    }

    @Test fun `amostra ruim e recusada com motivo e o padrao continua`() {
        val c = VoiceCalibration()
        fun refuse(expected: CalibrationProblem, s: Pair<FloatArray, List<SpeechSpan>>) { assertEquals(expected, problem(c.calibrate(s.first, s.second))); assertEquals(CalibrationProfile.DEFAULT, c.profile) }
        refuse(CalibrationProblem.TOO_SHORT, sample(phrases = 2))
        refuse(CalibrationProblem.TOO_SHORT, FloatArray(16_000) to emptyList())
        refuse(CalibrationProblem.TOO_NOISY, sample(voice = 0.05f, noise = 0.03f))
        refuse(CalibrationProblem.TOO_QUIET, sample(voice = 0.0004f, noise = 0.00001f))
        refuse(CalibrationProblem.SATURATED, sample().let { (x, s) -> FloatArray(x.size) { (x[it] * 40).coerceIn(-1f, 1f) } to s })
        refuse(CalibrationProblem.NO_NOISE_SAMPLE, Sounds.vowel(80_000, 0.05f) to listOf(SpeechSpan(0, 80_000)))
    }

    @Test fun `calibracao pode ser desfeita e se declara ajuste, nao treinamento`() {
        val c = VoiceCalibration()
        val (x, s) = sample(voice = 0.01f)
        accepted(c.calibrate(x, s, consent = CalibrationConsent(timbre = true)))
        assertTrue(c.profile != CalibrationProfile.DEFAULT && c.profile.consent.timbre)
        assertEquals(CalibrationProfile.DEFAULT, c.undo()); assertEquals(CalibrationProfile.DEFAULT, c.profile)
        assertTrue(VoiceCalibration.DESCRIPTION.contains("não treina"))
    }

    @Test fun `timbre e pronuncia so seguem adiante com autorizacao`() {
        val (x, s) = sample()
        val words = listOf(PronunciationSample("POCO", "pouco"))
        val denied = accepted(VoiceCalibration.measure(x, s, pronunciation = words))
        assertNull(denied.timbre); assertNull(denied.pronunciation)
        val allowed = accepted(VoiceCalibration.measure(x, s, consent = CalibrationConsent(timbre = true, pronunciation = true), pronunciation = words))
        assertEquals(5, allowed.timbre!!.size); assertEquals("POCO", allowed.pronunciation!!.single().expected)
        assertFalse(words.toString().contains("POCO"))
    }

    @Test fun `perfil guardado volta igual, e estragado ou fora dos limites e ignorado`() {
        val profile = sample().let { (x, s) -> accepted(VoiceCalibration.measure(x, s, words = 15)).profile }
        assertEquals(profile, CalibrationProfile.decode(profile.encode())); assertNotNull(profile.wordsPerSecond)
        assertNull(CalibrationProfile.decode("{")); assertNull(CalibrationProfile.decode("""{"gain":{"maxGain":500}}""")); assertNull(CalibrationProfile.decode("""{"version":9}"""))
    }
}
