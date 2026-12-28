package com.elonext.poco.voice.command

import com.elonext.poco.instant.InstantResult
import kotlinx.serialization.Serializable

/** Por que um áudio com fala não virou ação. Todo turno termina com um resultado; nenhum erro some. */
@Serializable
public enum class VoiceReason {
    /** Ninguém falou. */
    NO_SPEECH,
    /** Houve som de fala, mas o reconhecedor não achou palavras. */
    NO_WORDS,
    /** Palavras com certeza baixa demais para agir. */
    LOW_CONFIDENCE,
    /** Frase clara que nenhum comando atende. */
    NOT_A_COMMAND,
    /** Mais de uma leitura possível. */
    SEVERAL_MEANINGS,
    /** Falta ou é inválido um valor. */
    MISSING_VALUE,
    /** A mesma dúvida já foi perguntada. */
    STILL_UNCLEAR,
    /** A pessoa pediu para não fazer. */
    NEGATED,
    /** Aplicativo, aparelho ou serviço ausente. */
    RESOURCE,
    /** Proibido por comando de voz. */
    FORBIDDEN,
    /** Mesma fala entregue duas vezes. */
    REPEATED,
    /** Parecia a própria voz do ELONEXT. */
    ECHO,
    MODEL_MISSING, NOT_ADMITTED, MICROPHONE, CANCELLED, FAILED,
}

/** Os quatro resultados do pedido: entendido, ambíguo, não reconhecido e indisponível. */
public sealed interface VoiceOutcome {
    /** Frase curta para mostrar e falar; vazia quando não há o que dizer. */
    public val response: String

    /** O comando foi entendido e entregue. [done] diz se a ação ocorreu; negação é entendida e não faz nada. */
    public data class Understood(val commandId: String?, val done: Boolean, override val response: String, val reason: VoiceReason? = null, val result: InstantResult? = null) : VoiceOutcome

    /** Falta uma escolha ou um "sim". [confirmation] vai para `VoiceCommandRouter.confirm`. */
    public data class Ambiguous(val reason: VoiceReason, override val response: String, val options: List<String> = emptyList(), val confirmation: String? = null, val commandId: String? = null) : VoiceOutcome
    public data class NotRecognized(val reason: VoiceReason, override val response: String) : VoiceOutcome
    public data class Unavailable(val reason: VoiceReason, override val response: String) : VoiceOutcome
}
