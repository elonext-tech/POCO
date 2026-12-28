package com.elonext.poco.voice

import com.elonext.poco.voice.audio.TurnEnd
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.model.SecondPass
import kotlinx.serialization.Serializable

/** Onde o turno está. As trocas permitidas ficam em [next]; qualquer outra é recusada. */
@Serializable
public enum class VoiceState {
    IDLE, LISTENING, RECOGNIZING, ACTING, SPEAKING, CLOSED;

    public val next: Set<VoiceState> get() = when (this) {
        IDLE -> setOf(LISTENING, ACTING, CLOSED)
        LISTENING -> setOf(RECOGNIZING, IDLE, CLOSED)
        RECOGNIZING -> setOf(ACTING, IDLE, CLOSED)
        ACTING -> setOf(SPEAKING, IDLE, CLOSED)
        // Da resposta volta a ouvir quando a pessoa interrompe.
        SPEAKING -> setOf(LISTENING, IDLE, CLOSED)
        CLOSED -> emptySet()
    }
}

/** Tempos em ms, do relógio monotônico. null quando a etapa não aconteceu. Não contém áudio nem texto. */
@Serializable
public data class TurnMetrics(
    val recognizer: String? = null,
    val secondPass: SecondPass = SecondPass.DISABLED,
    val audioMs: Long = 0,
    /** Do último som de voz até o fim do turno ser decidido. */
    val endWaitMs: Long? = null,
    /** Do começo da fala ao primeiro texto parcial. */
    val firstPartialMs: Long? = null,
    val partials: Int = 0,
    val partialsSkipped: Int = 0,
    /** Do fim do turno até o texto final. */
    val finalMs: Long? = null,
    /** Do texto final até a ação entregue. */
    val actionMs: Long? = null,
    /** Do último som de voz até a ação entregue: a meta do pilar é 2000. */
    val speechToActionMs: Long? = null,
    /** Do último som de voz até o primeiro som da resposta. */
    val speechToVoiceMs: Long? = null,
    /** Por que a resposta não foi falada. */
    val voiceProblem: SpeechProblem? = null,
    val lostSamples: Long = 0,
    val captureAttempts: Int = 0,
    val recognitionAttempts: Int = 0,
    val end: TurnEnd? = null,
    val confidence: Float? = null,
    /** CPU do processo no turno. Inclui outros trabalhos do aplicativo. */
    val processCpuMs: Long? = null,
    /** Bytes reservados pelos modelos geridos pelo VoiceModels no fim do turno. Não mede RSS. */
    val reservedModelBytes: Long? = null,
)

/** Um turno terminado. [heard] é o texto entendido; fica só com quem chamou. */
public class VoiceTurn(public val id: String, public val outcome: VoiceOutcome, public val heard: String?, public val metrics: TurnMetrics, public val interrupted: Boolean = false) {
    public val reason: VoiceReason? get() = when (val o = outcome) {
        is VoiceOutcome.Understood -> o.reason
        is VoiceOutcome.Ambiguous -> o.reason
        is VoiceOutcome.NotRecognized -> o.reason
        is VoiceOutcome.Unavailable -> o.reason
    }

    override fun toString(): String = "VoiceTurn($id, ${outcome.javaClass.simpleName}, $reason)"
}

/** Limites fixos: nenhum deles cresce com o uso. */
public class VoiceEngineConfig(
    public val captureAttempts: Int = 3,
    public val recognitionAttempts: Int = 2,
    public val retryDelayMs: Long = 150,
    /** Quantas vezes seguidas a pessoa pode interromper dentro de um mesmo pedido. */
    public val maxInterruptions: Int = 8,
    /** Prazo do reconhecimento depois do fim da fala. */
    public val finalTimeoutMs: Long = 15_000,
    public val speakTimeoutMs: Long = 60_000,
) {
    init { require(captureAttempts in 1..5 && recognitionAttempts in 1..3 && retryDelayMs in 0..2_000 && maxInterruptions in 0..20 && finalTimeoutMs in 1_000..60_000 && speakTimeoutMs in 1_000..300_000) { "Limites inválidos" } }
}
