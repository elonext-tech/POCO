package com.elonext.poco.voice.audio

import kotlin.math.abs
import kotlin.math.tanh
import kotlinx.serialization.Serializable

/** Limites do ganho. [maxGain] é o máximo declarado: som abaixo de `targetRms / maxGain` continua abaixo do alvo. */
@Serializable
public data class GainSettings(
    val targetRms: Float = 0.1f,
    val maxGain: Float = 16f,
    val initialGain: Float = 1f,
    /** Quanto o ganho pode subir por quadro de 32 ms, em dB. */
    val riseDb: Float = 1f,
    /** Quanto pode descer por quadro, em dB. Descer é mais rápido: som forte não pode estourar. */
    val fallDb: Float = 3f,
) {
    init {
        require(targetRms in 0.02f..0.3f) { "targetRms=$targetRms" }
        require(maxGain in 1f..32f) { "maxGain=$maxGain" }
        require(initialGain in MIN_GAIN..maxGain) { "initialGain=$initialGain" }
        require(riseDb in 0.1f..3f && fallDb in 0.1f..12f) { "Variação de ganho inválida" }
    }

    public companion object { public const val MIN_GAIN: Float = 0.25f }
}

/** Aproxima a fala do nível alvo. O ganho só sobe quando há fala; em silêncio ou ruído ele fica parado. */
public class AdaptiveGain(public val settings: GainSettings = GainSettings()) {
    public var gain: Float = settings.initialGain
        private set
    private var level = 0f

    /** Devolve um quadro novo; [samples] não é alterado. [speech] é a probabilidade de fala, de 0 a 1. */
    public fun process(samples: FloatArray, speech: Float): FloatArray {
        val before = gain
        if (speech >= SPEECH) {
            val rms = Levels.rms(samples)
            // Sobe rápido e desce devagar: consoante fraca no meio da frase não puxa o ganho para cima.
            level = if (level == 0f) rms else level + (rms - level) * (if (rms > level) 0.5f else 0.08f)
            val wanted = (settings.targetRms / maxOf(level, Levels.FLOOR_RMS)).coerceIn(GainSettings.MIN_GAIN, settings.maxGain)
            gain = if (wanted > gain) minOf(wanted, gain * Levels.linear(settings.riseDb)) else maxOf(wanted, gain * Levels.linear(-settings.fallDb))
        }
        // O pico manda sempre, com ou sem fala.
        val peak = Levels.peak(samples)
        if (peak * gain > LIMIT) gain = maxOf(LIMIT / peak, GainSettings.MIN_GAIN).coerceAtMost(gain)
        return FloatArray(samples.size) { i ->
            val g = before + (gain - before) * (i + 1) / samples.size
            limit(Levels.clean(samples[i]) * g)
        }
    }

    public fun reset() { gain = settings.initialGain; level = 0f }

    /** Linear até [KNEE]; acima disso comprime sem nunca passar de [LIMIT]. */
    private fun limit(x: Float): Float {
        val size = abs(x)
        if (size <= KNEE) return x
        val y = KNEE + (LIMIT - KNEE) * tanh((size - KNEE) / (LIMIT - KNEE))
        return if (x < 0) -y else y
    }

    private companion object {
        const val SPEECH = 0.5f
        const val LIMIT = 0.98f
        const val KNEE = 0.8f
    }
}
