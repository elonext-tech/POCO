package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.VoiceAudio
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Trecho com fala dentro da amostra, em posições de amostra; [end] não entra. */
public data class SpeechSpan(val start: Int, val end: Int) { init { require(start in 0 until end) { "Trecho inválido" } } }

/** O que a pessoa autorizou além do ajuste de parâmetros. Tudo começa negado. */
@Serializable
public data class CalibrationConsent(val timbre: Boolean = false, val pronunciation: Boolean = false)

/** Palavra que a pessoa leu e o que o reconhecedor entendeu. */
public class PronunciationSample(public val expected: String, public val heard: String) {
    override fun toString(): String = "PronunciationSample"
}

@Serializable
public enum class CalibrationProblem { TOO_SHORT, NO_NOISE_SAMPLE, TOO_QUIET, TOO_NOISY, SATURATED }

/** Resultado imutável da calibração. Os limites de cada parâmetro são conferidos também ao ler do disco. */
@Serializable
public data class CalibrationProfile(
    val version: Int = VERSION,
    val gain: GainSettings = GainSettings(),
    val gate: GateSettings = GateSettings(),
    val endOfSpeech: EndOfSpeechSettings = EndOfSpeechSettings(),
    /** Medidas que geraram os parâmetros; null no padrão. */
    val speechRms: Float? = null,
    val noiseRms: Float? = null,
    val pauseMs: Int? = null,
    val wordsPerSecond: Float? = null,
    val consent: CalibrationConsent = CalibrationConsent(),
) {
    init { require(version == VERSION) { "Versão $version" } }

    public fun encode(): String = Json.encodeToString(serializer(), this)

    public companion object {
        public const val VERSION: Int = 1
        public val DEFAULT: CalibrationProfile = CalibrationProfile()

        /** null quando o conteúdo está estragado ou fora dos limites: o padrão continua valendo. */
        public fun decode(text: String): CalibrationProfile? = try {
            Json.decodeFromString(serializer(), text)
        } catch (_: SerializationException) { null } catch (_: IllegalArgumentException) { null }
    }
}

public sealed interface CalibrationOutcome {
    /** [timbre] e [pronunciation] são null sem autorização. Quem cuida do locutor e do dicionário recebe e decide. */
    public class Accepted(
        public val profile: CalibrationProfile,
        public val timbre: List<FloatArray>?,
        public val pronunciation: List<PronunciationSample>?,
    ) : CalibrationOutcome

    public data class Refused(val problem: CalibrationProblem, val detail: String) : CalibrationOutcome
}

/** Mede a voz e o ambiente e ajusta os parâmetros de ganho, detecção e fim de fala. */
public class VoiceCalibration(initial: CalibrationProfile = CalibrationProfile.DEFAULT) {
    @Volatile public var profile: CalibrationProfile = initial
        private set

    /** Uma recusa não altera [profile]. [words] é o número de palavras lidas, quando conhecido. */
    public fun calibrate(
        samples: FloatArray,
        speech: List<SpeechSpan>,
        words: Int? = null,
        consent: CalibrationConsent = CalibrationConsent(),
        pronunciation: List<PronunciationSample> = emptyList(),
    ): CalibrationOutcome {
        val outcome = measure(samples, speech, words, consent, pronunciation)
        if (outcome is CalibrationOutcome.Accepted) profile = outcome.profile
        return outcome
    }

    /** Desfaz a calibração e as autorizações dela. */
    public fun undo(): CalibrationProfile = CalibrationProfile.DEFAULT.also { profile = it }

    public companion object {
        /** Texto para a interface: o que a calibração é, e o que ela não é. */
        public const val DESCRIPTION: String =
            "A calibração ajusta volume, sensibilidade e tempo de espera para a sua voz e o seu ambiente. Ela não treina nem altera o modelo de reconhecimento, e pode ser desfeita a qualquer momento."
        public const val MIN_SPEECH_MS: Int = 4_000
        public const val MIN_NOISE_MS: Int = 500
        public const val MIN_SNR_DB: Float = 10f
        private const val USUAL_PAUSE_MS = 400f
        private const val USUAL_WORDS_PER_SECOND = 2.5f

        public fun measure(
            samples: FloatArray,
            speech: List<SpeechSpan>,
            words: Int? = null,
            consent: CalibrationConsent = CalibrationConsent(),
            pronunciation: List<PronunciationSample> = emptyList(),
        ): CalibrationOutcome {
            val spans = speech.sortedBy { it.start }
            require(spans.isEmpty() || spans.last().end <= samples.size) { "Trecho além da amostra" }
            require(spans.zipWithNext().all { (a, b) -> a.end <= b.start }) { "Trechos sobrepostos" }
            val speechSamples = spans.sumOf { it.end - it.start }
            val speechMs = VoiceAudio.millis(speechSamples.toLong())
            if (speechMs < MIN_SPEECH_MS) return refused(CalibrationProblem.TOO_SHORT, "Fala de $speechMs ms; o mínimo é $MIN_SPEECH_MS ms")
            val quiet = gaps(samples.size, spans)
            val noiseMs = VoiceAudio.millis(quiet.sumOf { it.end - it.start }.toLong())
            if (noiseMs < MIN_NOISE_MS) return refused(CalibrationProblem.NO_NOISE_SAMPLE, "Só $noiseMs ms sem fala; o mínimo é $MIN_NOISE_MS ms")
            val clipped = spans.sumOf { s -> (s.start until s.end).count { val x = samples[it]; !x.isFinite() || x >= 0.99f || x <= -0.99f } }
            if (clipped > speechSamples * 0.002f) return refused(CalibrationProblem.SATURATED, "Som estourado: afaste o aparelho ou fale mais baixo")
            val speechRms = rms(samples, spans)
            if (speechRms < 0.0008f) return refused(CalibrationProblem.TOO_QUIET, "Voz baixa demais para medir")
            val noiseRms = maxOf(rms(samples, quiet), Levels.FLOOR_RMS)
            val snr = Levels.decibels(speechRms) - Levels.decibels(noiseRms)
            if (snr < MIN_SNR_DB) return refused(CalibrationProblem.TOO_NOISY, "Voz só ${snr.toInt()} dB acima do ruído; o mínimo é ${MIN_SNR_DB.toInt()} dB")

            val pauses = spans.zipWithNext { a, b -> VoiceAudio.millis((b.start - a.end).toLong()).toInt() }.filter { it in 100..2_500 }.sorted()
            val pause = if (pauses.size < 2) null else pauses[(pauses.size - 1) * 3 / 4]
            val rate = words?.takeIf { it >= 5 }?.let { it * 1_000f / speechMs }
            val pace = (pause?.let { it / USUAL_PAUSE_MS } ?: rate?.let { USUAL_WORDS_PER_SECOND / it } ?: 1f)
                .coerceIn(EndOfSpeechSettings.MIN_PACE, EndOfSpeechSettings.MAX_PACE)
            val target = GainSettings().targetRms
            // O ganho máximo não leva o ruído do ambiente a mais de um terço do nível da fala.
            val maxGain = (target / 3 / noiseRms).coerceIn(1f, GainSettings().maxGain)
            // Ambiente limpo aceita voz mais fraca; ambiente ruidoso exige mais certeza.
            val enter = (0.6f - (snr - MIN_SNR_DB) * 0.01f).coerceIn(0.4f, 0.6f)
            val profile = CalibrationProfile(
                gain = GainSettings(maxGain = maxGain, initialGain = (target / speechRms).coerceIn(GainSettings.MIN_GAIN, maxGain)),
                gate = GateSettings(enter = enter, exit = enter - 0.15f, noiseRms = (noiseRms * 2).coerceIn(0.002f, 0.05f)),
                endOfSpeech = EndOfSpeechSettings(pace = pace),
                speechRms = speechRms, noiseRms = noiseRms, pauseMs = pause, wordsPerSecond = rate, consent = consent,
            )
            return CalibrationOutcome.Accepted(
                profile,
                timbre = if (consent.timbre) spans.map { samples.copyOfRange(it.start, it.end) } else null,
                pronunciation = if (consent.pronunciation) pronunciation.toList() else null,
            )
        }

        private fun refused(problem: CalibrationProblem, detail: String) = CalibrationOutcome.Refused(problem, detail)

        private fun rms(samples: FloatArray, spans: List<SpeechSpan>): Float {
            var sum = 0.0
            for (s in spans) { val part = Levels.rms(samples, s.start, s.end).toDouble(); sum += part * part * (s.end - s.start) }
            return kotlin.math.sqrt(sum / spans.sumOf { it.end - it.start }).toFloat()
        }

        /** O que sobra fora da fala, afastado 100 ms dela para não medir o fim das palavras como ruído. */
        private fun gaps(size: Int, speech: List<SpeechSpan>): List<SpeechSpan> {
            val guard = VoiceAudio.samples(100)
            val out = ArrayList<SpeechSpan>()
            var from = 0
            for (s in speech + SpeechSpan(size, size + 1)) {
                val a = if (from == 0) 0 else from + guard
                val b = if (s.start == size) size else s.start - guard
                if (b > a) out += SpeechSpan(a, b)
                from = s.end
            }
            return out
        }
    }
}
