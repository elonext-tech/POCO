package com.elonext.poco.voice.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Voz humana real (FLEURS pt-BR). `ELONEXT_VOICE_AUDIO` aponta para uma pasta com `x.f32` (16 kHz) e `x.vad` (probabilidade do
 * Silero por quadro, no áudio limpo). Sem ela o teste é pulado, e pulado não é aprovado.
 */
class HumanVoiceAudioTest {
    private class Clip(val file: File, val samples: FloatArray, val reference: FloatArray)
    private class Errors { var speech = 0; var missed = 0; var silence = 0; var falseAlarms = 0; var sentSilence = 0; var lostSpeech = 0; var cut = 0; var clips = 0 }

    private fun floats(file: File): FloatArray { val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also(b::get) }
    private fun write(file: File, x: FloatArray) { val b = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN); b.asFloatBuffer().put(x); file.writeBytes(b.array()) }
    private fun clips(): List<Clip> {
        val folder = System.getenv("ELONEXT_VOICE_AUDIO")?.let(::File)
        assumeTrue("Sem corpus de voz humana", folder != null)
        return folder!!.listFiles { f -> f.extension == "vad" }!!.sorted().map { Clip(it, floats(File(folder, it.nameWithoutExtension + ".f32")), floats(it)) }
    }

    private fun measure(clips: List<Clip>, alter: (Clip) -> FloatArray, probability: ((Clip, Int) -> Float)?, pace: Float = 1f, phrase: PhraseCompleteness = PhraseCompleteness.UNKNOWN): Errors {
        val e = Errors()
        for (clip in clips) {
            val vad = EnergyVoiceDetector(); val gate = SpeechGate(); val end = EndOfSpeech(EndOfSpeechSettings(pace = pace))
            val x = alter(clip); val sent = HashSet<Long>(); var endedAt = Int.MAX_VALUE
            for (i in clip.reference.indices) {
                val frame = x.copyOfRange(i * 512, (i + 1) * 512)
                val p = probability?.invoke(clip, i) ?: vad.probability(frame)
                val r = gate.accept(Sounds.frame(i, frame), p)
                r.frames.forEach { sent += it.position / 512 }
                if (end.accept(r.voiced, phrase) == TurnEnd.SILENCE && endedAt == Int.MAX_VALUE) endedAt = i
                val truth = clip.reference[i] >= 0.5f
                if (truth) { e.speech++; if (p < 0.5f) e.missed++ } else { e.silence++; if (p >= 0.5f) e.falseAlarms++ }
            }
            for (i in clip.reference.indices) if (clip.reference[i] >= 0.5f) { if (i.toLong() !in sent) e.lostSpeech++ } else if (i.toLong() in sent) e.sentSilence++
            // Voz de pelo menos 3 quadros depois do fim decidido: a frase foi cortada.
            e.clips++
            if (endedAt < clip.reference.size && (endedAt until clip.reference.size - 2).any { i -> (0..2).all { clip.reference[i + it] >= 0.5f } }) e.cut++
        }
        return e
    }

    private fun Errors.line(name: String) = "$name: perda %.1f%%, falso alarme %.1f%%; pela porta: fala perdida %.2f%%, silêncio enviado %.1f%%; frases cortadas %d de %d"
        .format(100f * missed / speech, 100f * falseAlarms / silence, 100f * lostSpeech / speech, 100f * sentSilence / silence, cut, clips)

    @Test fun `erro do detector por energia contra o Silero em voz humana`() {
        val clips = clips()
        val noisy = { c: Clip -> val n = Sounds.noise(c.samples.size, Levels.rms(c.samples) / 3.16f, c.samples.size); FloatArray(n.size) { n[it] + c.samples[it] } }
        val silero = measure(clips, { it.samples }, { c, i -> c.reference[i] })
        val clean = measure(clips, { it.samples }, null)
        val noise = measure(clips, noisy, null)
        println("AUDIO " + silero.line("Silero"))
        println("AUDIO " + clean.line("Energia, limpo"))
        println("AUDIO " + noise.line("Energia, ruído branco a 10 dB"))
        for (phrase in listOf(PhraseCompleteness.UNKNOWN, PhraseCompleteness.INCOMPLETE)) for (pace in listOf(1f, 1.5f)) {
            println("AUDIO $phrase x$pace cortadas: Silero ${measure(clips, { it.samples }, { c, i -> c.reference[i] }, pace, phrase).cut}, " +
                "energia limpo ${measure(clips, { it.samples }, null, pace, phrase).cut}, energia com ruído ${measure(clips, noisy, null, pace, phrase).cut} de ${clips.size}")
        }
        assertTrue(silero.lostSpeech < silero.speech * 0.01f)
        assertTrue(clean.lostSpeech < clean.speech * 0.05f)
    }

    /** Grava as versões atenuada e corrigida para a comparação com um reconhecedor real. */
    @Test fun `ganho sobre voz humana atenuada em 34 dB`() {
        for (clip in clips()) {
            val noise = Sounds.noise(clip.samples.size, 0.0002f, 3)
            // Atenua, soma ruído de microfone e passa por 16 bits, como a captura.
            val far = FloatArray(clip.samples.size) { Math.round((clip.samples[it] * 0.02f + noise[it]) * 32_768f) / 32_768f }
            val vad = EnergyVoiceDetector(); val gain = AdaptiveGain(GainSettings(maxGain = 32f))
            var out = FloatArray(0)
            for (frame in Sounds.frames(far)) out += gain.process(frame, vad.probability(frame))
            assertTrue(Levels.peak(out) < 1f)
            assertTrue(Levels.rms(out) > Levels.rms(far) * 3)
            write(File(clip.file.parentFile, clip.file.nameWithoutExtension + ".far"), far); write(File(clip.file.parentFile, clip.file.nameWithoutExtension + ".gain"), out)
        }
    }
}
