package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.VoiceAudio
import kotlinx.serialization.Serializable

/** Se o texto parcial já parece uma frase inteira. Quem entende português decide; aqui só muda a espera. */
@Serializable
public enum class PhraseCompleteness { COMPLETE, INCOMPLETE, UNKNOWN }

@Serializable
public enum class TurnEnd {
    /** Ninguém falou dentro do prazo. */
    NO_SPEECH,
    /** A fala passou do limite e foi encerrada. */
    MAX_DURATION,
    /** Pausa longa o bastante depois da fala. */
    SILENCE,
    /** Encerrada por fora: cancelamento, perda do microfone ou nova prioridade. */
    INTERRUPTED,
}

@Serializable
public data class EndOfSpeechSettings(
    val completeMs: Int = 500,
    /** Com 800 ms, 9 de 80 frases lidas foram cortadas; com 1200, uma, mas pausas de 800 ms somadas à natural ainda cortavam 3 de 56. */
    val unknownMs: Int = 1_500,
    val incompleteMs: Int = 1_600,
    /** Ritmo da pessoa: acima de 1 espera mais. Vem da calibração. */
    val pace: Float = 1f,
    val noSpeechMs: Int = 6_000,
    val maxSpeechMs: Int = 30_000,
) {
    init {
        require(completeMs in 300..unknownMs && unknownMs <= incompleteMs && incompleteMs <= MAX_WAIT_MS) { "Esperas fora de ordem" }
        require(pace in MIN_PACE..MAX_PACE) { "pace=$pace" }
        require(noSpeechMs in 1_000..60_000 && maxSpeechMs in 2_000..120_000) { "Limites inválidos" }
    }

    public companion object {
        public const val MIN_WAIT_MS: Int = 350
        /** Nenhuma pausa espera mais que isto, com qualquer ritmo ou texto. */
        public const val MAX_WAIT_MS: Int = 2_400
        public const val MIN_PACE: Float = 0.8f
        public const val MAX_PACE: Float = 1.5f

        /** Para usar com [EnergyVoiceDetector]: ele perde sílabas fracas no ruído, então a espera precisa ser maior. */
        public val WITHOUT_MODEL: EndOfSpeechSettings = EndOfSpeechSettings(pace = MAX_PACE)
    }
}

/**
 * Decide quando a pessoa terminou. Conta o tempo do próprio áudio, não o do relógio. Estalo de um ou dois quadros não zera a
 * contagem de silêncio, e o turno nunca encerra enquanto há voz, salvo no limite máximo.
 */
public class EndOfSpeech(public val settings: EndOfSpeechSettings = EndOfSpeechSettings()) {
    private var run = 0
    private var silenceMs = 0L
    private var totalMs = 0L
    private var speechMs = 0L
    private var longestPauseMs = 0L

    /** Já houve fala neste turno. */
    public var started: Boolean = false
        private set

    public var end: TurnEnd? = null
        private set

    /** Pausa que encerraria a fala agora. */
    public fun waitMs(completeness: PhraseCompleteness): Int {
        val base = when (completeness) {
            PhraseCompleteness.COMPLETE -> settings.completeMs
            PhraseCompleteness.UNKNOWN -> settings.unknownMs
            PhraseCompleteness.INCOMPLETE -> settings.incompleteMs
        } * settings.pace
        // Quem já fez uma pausa neste turno e continuou pode fazer outra parecida.
        val seen = if (completeness == PhraseCompleteness.COMPLETE) 0f else longestPauseMs * 1.25f
        return maxOf(base, seen).toInt().coerceIn(EndOfSpeechSettings.MIN_WAIT_MS, EndOfSpeechSettings.MAX_WAIT_MS)
    }

    /** Um quadro. Depois do primeiro motivo devolve sempre o mesmo. */
    public fun accept(voiced: Boolean, completeness: PhraseCompleteness = PhraseCompleteness.UNKNOWN, elapsedMs: Int = VoiceAudio.FRAME_MS): TurnEnd? {
        require(elapsedMs >= 0) { "elapsedMs=$elapsedMs" }
        end?.let { return it }
        totalMs += elapsedMs
        if (started) speechMs += elapsedMs
        run = if (voiced) run + 1 else 0
        if (run >= VOICE_FRAMES) {
            if (started) longestPauseMs = maxOf(longestPauseMs, silenceMs - (run - 1) * elapsedMs) else speechMs = run.toLong() * elapsedMs
            started = true
            silenceMs = 0
        } else silenceMs += elapsedMs
        end = when {
            started && speechMs >= settings.maxSpeechMs -> TurnEnd.MAX_DURATION
            voiced -> null
            !started && totalMs >= settings.noSpeechMs -> TurnEnd.NO_SPEECH
            started && silenceMs >= waitMs(completeness) -> TurnEnd.SILENCE
            else -> null
        }
        return end
    }

    /** Encerra por fora. Não troca um motivo já decidido. */
    public fun interrupt(): TurnEnd = end ?: TurnEnd.INTERRUPTED.also { end = it }

    public fun reset() { run = 0; silenceMs = 0; totalMs = 0; speechMs = 0; longestPauseMs = 0; started = false; end = null }

    private companion object { const val VOICE_FRAMES = 3 }
}
