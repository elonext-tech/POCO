package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceDetector
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Detector sem modelo: energia na faixa da voz acima de um piso de ruído que se adapta, somada à periodicidade do som.
 *
 * Limitação declarada em [LIMITATION]. Usar só quando o modelo de VAD não estiver instalado. [reset] limpa o turno, mas
 * mantém o piso aprendido, porque o ambiente é o mesmo.
 */
public class EnergyVoiceDetector(noiseRms: Float? = null) : VoiceDetector {
    override val id: String get() = ID

    private val high = Biquad.highPass(200.0)
    private val low = Biquad.lowPass(3_600.0)
    private val band = FloatArray(VoiceAudio.FRAME_SAMPLES)
    private val half = FloatArray(VoiceAudio.FRAME_SAMPLES / 2)

    /** Menor nível de cada bloco de 0,5 s; o piso é o menor dos últimos 3 s. */
    private val minimums = FloatArray(BLOCKS) { Levels.decibels(noiseRms ?: DEFAULT_NOISE) }
    private var block = 0
    private var inBlock = 0
    private var current = Float.MAX_VALUE

    override fun probability(samples: FloatArray): Float {
        require(samples.size == VoiceAudio.FRAME_SAMPLES) { "Quadro com ${samples.size} amostras" }
        for (i in samples.indices) band[i] = low.step(high.step(Levels.clean(samples[i])))
        // O menor dos dois: o filtro ainda ressoa um pouco depois que o som para.
        val db = Levels.decibels(minOf(Levels.rms(band), Levels.rms(samples)))
        val floor = minOf(minimums.min(), current)
        val snr = db - minOf(floor, db)
        current = minOf(current, db)
        if (++inBlock == BLOCK_FRAMES) { minimums[block] = current; block = (block + 1) % BLOCKS; inBlock = 0; current = Float.MAX_VALUE }
        if (db < MIN_LEVEL_DB) return 0f
        // Som periódico, como vogal, precisa de menos energia que um chiado; energia sozinha não basta. Pesos ajustados em voz humana.
        val score = minOf(snr, 12f) + 40f * periodicity() - 22f
        return (1.0 / (1.0 + exp(-score / 3.0))).toFloat()
    }

    /** Maior autocorrelação normalizada entre 70 e 400 Hz, de 0 a 1. */
    private fun periodicity(): Float {
        for (i in half.indices) half[i] = (band[2 * i] + band[2 * i + 1]) / 2
        var best = 0f
        for (lag in 20..114) {
            var cross = 0f; var a = 0f; var b = 0f
            for (i in lag until half.size) { cross += half[i] * half[i - lag]; a += half[i] * half[i]; b += half[i - lag] * half[i - lag] }
            val scale = sqrt(a * b)
            if (scale > 1e-9f) best = maxOf(best, cross / scale)
        }
        return best.coerceIn(0f, 1f)
    }

    override fun reset() { high.clear(); low.clear() }
    override fun close() {}

    public companion object {
        public const val ID: String = "energy-v1"
        public const val LIMITATION: String =
            "Sem o modelo de detecção de voz: ruído que muda rápido, música e outras vozes podem ser confundidos com fala, e fala muito baixa pode passar despercebida."
        private const val DEFAULT_NOISE = 0.003f
        private const val MIN_LEVEL_DB = -72f
        private const val BLOCKS = 6
        private const val BLOCK_FRAMES = 16
    }
}

/** Filtro de segunda ordem (Butterworth) em 16 kHz. */
internal class Biquad private constructor(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var z1 = 0f
    private var z2 = 0f

    fun step(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun clear() { z1 = 0f; z2 = 0f }

    companion object {
        fun highPass(hz: Double): Biquad = design(hz, high = true)
        fun lowPass(hz: Double): Biquad = design(hz, high = false)

        private fun design(hz: Double, high: Boolean): Biquad {
            val w = 2 * PI * hz / VoiceAudio.SAMPLE_RATE
            val alpha = sin(w) / sqrt(2.0)
            val c = cos(w)
            val a0 = 1 + alpha
            val edge = if (high) (1 + c) / 2 else (1 - c) / 2
            val middle = if (high) -(1 + c) else 1 - c
            return Biquad((edge / a0).toFloat(), (middle / a0).toFloat(), (edge / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - alpha) / a0).toFloat())
        }
    }
}
