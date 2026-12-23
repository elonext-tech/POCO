package com.elonext.poco.instant

import com.elonext.poco.instant.contracts.ActionReason
import kotlinx.serialization.Serializable

@Serializable
public enum class InstantState {
    /** Efeito comprovado ou pergunta respondida. */
    DONE,

    /** O Android aceitou o pedido; o efeito não foi comprovado. */
    DISPATCHED,
    NEEDS_CONFIRMATION, NEEDS_CLARIFICATION, NEEDS_USER,
    REFUSED, UNAVAILABLE, FAILED, CANCELLED,

    /** Nada a fazer: negação, repetição ou transcrição parcial. */
    IGNORED,
}

@Serializable
public enum class Stage {
    RECOGNITION, RESOLUTION, AUTHORIZATION,

    /** Até o Android aceitar o pedido. */
    DISPATCH,

    /** Espera pela prova do efeito: a tela que saiu da frente, a lanterna acesa, o som que parou. */
    CONFIRMATION,
    RESPONSE,
}

/** Quem atendeu o pedido. */
@Serializable
public enum class Handler { NONE, INSTANT, NEURAL_ENGINE, KNOWLEDGE_CENTRAL }

/** Códigos estáveis: um código publicado nunca muda de significado. */
@Serializable
public enum class InstantErrorCode(public val code: String, public val component: String) {
    ENGINE_CLOSED("IR-COR-001", "IR-001"),
    CATALOG_INVALID("IR-COR-002", "IR-006"),
    INTERNAL("IR-COR-003", "IR-001"),
    NOT_UNDERSTOOD("IR-INT-001", "IR-002"),
    LOW_CONFIDENCE("IR-INT-002", "IR-016"),
    AMBIGUOUS("IR-INT-003", "IR-016"),
    PARAMETER("IR-INT-004", "IR-014"),
    NO_CONTEXT("IR-CTX-001", "IR-015"),
    FORBIDDEN("IR-SEC-001", "IR-017"),
    CONFIRMATION_EXPIRED("IR-SEC-002", "IR-017"),
    BUSY("IR-SCH-001", "IR-018"),
    TIMEOUT("IR-SCH-002", "IR-018"),
    DUPLICATE("IR-DUP-001", "IR-021"),
    ACTION("IR-ACT-001", "IR-009"),
    NOT_IMPLEMENTED("IR-ACT-002", "IR-006"),
    CALCULATION("IR-UTI-001", "IR-012"),
    SPECIALIST_UNAVAILABLE("IR-FBK-001", "IR-023"),
    SPECIALIST_FAILED("IR-FBK-002", "IR-023"),
}

@Serializable
public data class InstantError(val code: InstantErrorCode, val reason: ActionReason? = null)

public class InstantResult(
    public val requestId: String,
    public val state: InstantState,
    /** Frase curta para mostrar ou falar; vazia quando não há nada a dizer. */
    public val response: String,
    public val commandId: String?,
    public val handler: Handler,
    public val error: InstantError? = null,
    /** Presente quando [state] espera um "sim": passe a [InstantEngine.confirm]. */
    public val confirmation: String? = null,
    /** Nomes para o usuário escolher. */
    public val options: List<String> = emptyList(),
    public val stagesNs: Map<Stage, Long> = emptyMap(),
    public val totalNs: Long = 0,
) {
    override fun toString(): String = "InstantResult($state, $commandId, ${error?.code})"
}
