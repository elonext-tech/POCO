package com.elonext.poco.voice.audio

import kotlinx.serialization.Serializable

/** Resultado do mesmo trecho com e sem supressor. [wordErrorRate] só existe quando o texto certo é conhecido. */
@Serializable
public data class RecognitionQuality(val confidence: Float? = null, val wordErrorRate: Float? = null) {
    init { require(confidence == null || confidence in 0f..1f) { "confidence=$confidence" }; require(wordErrorRate == null || wordErrorRate >= 0f) { "wordErrorRate=$wordErrorRate" } }
}

@Serializable
public enum class SuppressorReason {
    /** Sem comparações suficientes: fica desligado. */
    NOT_MEASURED,
    NO_PROVEN_GAIN,
    PROVEN_GAIN,
    /** Estava ligado e a comparação mostrou piora. */
    GOT_WORSE,
    /** O aparelho não oferece, ou não ligou de fato. */
    UNAVAILABLE,
}

@Serializable
public data class SuppressorDecision(val enabled: Boolean, val reason: SuppressorReason, val comparisons: Int, /** Positivo quando o supressor ajudou. */ val meanGain: Float?)

/**
 * Decide se o supressor de ruído fica ligado. O padrão é desligado; só a comparação liga, e a comparação também desliga.
 * Depois de piorar, fica desligado até [reset]. Guarda as últimas [WINDOW] comparações.
 */
public class SuppressorTrial(initial: SuppressorDecision? = null) {
    private val gains = FloatArray(WINDOW)
    private var count = 0

    /** Uma decisão guardada vale entre sessões; o ganho antigo não volta a contar como medição nova. */
    public var decision: SuppressorDecision = initial ?: OFF
        private set

    public fun record(original: RecognitionQuality, treated: RecognitionQuality): SuppressorDecision {
        val gain = gain(original, treated) ?: return decision
        gains[count % WINDOW] = gain
        count++
        val size = minOf(count, WINDOW)
        var mean = 0f
        for (i in 0 until size) mean += gains[i] / size
        val recent = minOf(count, RECENT)
        val allWorse = recent == RECENT && (1..RECENT).all { gains[(count - it) % WINDOW] < 0f }
        decision = when {
            decision.reason == SuppressorReason.GOT_WORSE || decision.reason == SuppressorReason.UNAVAILABLE -> decision
            decision.enabled && (allWorse || size >= RECENT && mean < -TOLERANCE) -> SuppressorDecision(false, SuppressorReason.GOT_WORSE, size, mean)
            decision.enabled -> decision.copy(comparisons = size, meanGain = mean)
            size < MINIMUM -> SuppressorDecision(false, SuppressorReason.NOT_MEASURED, size, mean)
            mean >= PROOF -> SuppressorDecision(true, SuppressorReason.PROVEN_GAIN, size, mean)
            else -> SuppressorDecision(false, SuppressorReason.NO_PROVEN_GAIN, size, mean)
        }
        return decision
    }

    /** O aparelho disse que o efeito não está ligado, mesmo tendo sido pedido. */
    public fun unavailable(): SuppressorDecision = decision.copy(enabled = false, reason = SuppressorReason.UNAVAILABLE).also { decision = it }

    public fun reset() { count = 0; decision = OFF }

    /** O erro de palavras vale mais que a confiança: o modelo pode errar com certeza. */
    private fun gain(original: RecognitionQuality, treated: RecognitionQuality): Float? {
        if (original.wordErrorRate != null && treated.wordErrorRate != null) return original.wordErrorRate - treated.wordErrorRate
        if (original.confidence != null && treated.confidence != null) return treated.confidence - original.confidence
        return null
    }

    public companion object {
        public const val WINDOW: Int = 12
        /** Comparações necessárias para ligar. */
        public const val MINIMUM: Int = 8
        private const val RECENT = 3
        private const val PROOF = 0.03f
        private const val TOLERANCE = 0.02f
        private val OFF = SuppressorDecision(false, SuppressorReason.NOT_MEASURED, 0, null)
    }
}
