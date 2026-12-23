package com.elonext.poco.instant.contracts

import kotlinx.serialization.Serializable

@Serializable
public enum class InputSource { TEXT, SPEECH }

/**
 * Texto recebido. O Voice Engine usa [SPEECH] com [alternatives] e [transcriptionConfidence]; transcrição parcial
 * ([final] = false) nunca executa.
 */
public class InstantRequest(
    public val text: String,
    /** Identifica a fala ou o toque de origem: a mesma origem não executa duas vezes entre os últimos 256 pedidos. */
    public val id: String? = null,
    public val source: InputSource = InputSource.TEXT,
    public val alternatives: List<String> = emptyList(),
    public val transcriptionConfidence: Float? = null,
    public val final: Boolean = true,
)

/** Como a frase foi reconhecida; a aproximação de texto nunca basta para uma ação sensível. */
@Serializable
public enum class MatchKind { EXACT, ALIAS, FUZZY, CONTEXT }

/** Valores extraídos da frase, já no tipo certo. */
public sealed interface Parameter {
    public data class Text(val value: String, /** Trecho como foi escrito, antes de normalizar. */ val raw: String = value) : Parameter {
        /** O que a pessoa disse nunca aparece por acidente em um log. */
        override fun toString(): String = "Text(${value.length} letras)"
    }
    public data class Number(val value: Double) : Parameter
    public data class Percent(val value: Double) : Parameter
    public data class Duration(val seconds: Long) : Parameter
    public data class Clock(val hour: Int, val minute: Int) : Parameter
}

/** Resultado puro da linguagem: nada foi resolvido no aparelho nem autorizado. */
public sealed interface Interpretation {
    public data class Command(
        val commandId: String,
        val parameters: Map<String, Parameter>,
        /** 0 a 1. */
        val confidence: Float,
        val match: MatchKind,
    ) : Interpretation

    /** "Não abre o WhatsApp": o usuário pediu para não fazer. */
    public data class Negated(val commandId: String?) : Interpretation

    /** O comando foi entendido, mas falta ou é inválido um valor. */
    public data class Incomplete(val commandId: String, val parameter: String, val problem: ParameterProblem) : Interpretation

    /** Mais de um comando possível. */
    public data class Ambiguous(val commandIds: List<String>) : Interpretation

    /** Pergunta ou pedido que o caminho rápido não resolve. */
    public data class Complex(val kind: ComplexKind) : Interpretation

    public data object Unknown : Interpretation
}

@Serializable
public enum class ParameterProblem { MISSING, INVALID, OUT_OF_RANGE }

@Serializable
public enum class ComplexKind { INFERENCE, KNOWLEDGE }

@Serializable
public enum class RiskLevel {
    /** Reversível e local: executa sem confirmar. */
    SIMPLE,

    /** Sai do aparelho, custa dinheiro, apaga ou expõe algo: exige confirmação a cada pedido. */
    SENSITIVE,

    /** Nunca executa por comando. */
    FORBIDDEN,
}
