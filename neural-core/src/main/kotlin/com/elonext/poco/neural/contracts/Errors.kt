package com.elonext.poco.neural.contracts

import com.elonext.poco.core.contracts.Severity
import kotlinx.serialization.Serializable

/** Códigos estáveis: um código publicado nunca muda de significado nem é reutilizado. */
@Serializable
public enum class NeuralErrorCode(
    public val code: String,
    public val component: String,
    public val severity: Severity,
    public val message: String,
    public val action: String,
) {
    ENGINE_CLOSED("NE-COR-001", "NE-001", Severity.ERROR, "O engine já foi encerrado.", "Criar outra instância."),
    ADMISSION_REFUSED("NE-COR-002", "NE-023", Severity.INFO, "O POCO Engine recusou o trabalho no estado atual.", "Repetir mais tarde, sem laço automático."),
    INPUT_INVALID("NE-TEN-001", "NE-011", Severity.ERROR, "Entrada incompatível com o modelo.", "Conferir tipo, dimensões e tamanho."),
    MEMORY_EXHAUSTED("NE-TEN-002", "NE-011", Severity.CRITICAL, "Memória insuficiente para a operação.", "Liberar sessões e usar uma variante menor."),
    MODEL_NOT_FOUND("NE-MOD-001", "NE-012", Severity.ERROR, "Modelo não instalado.", "Instalar o modelo antes de usar."),
    MODEL_REJECTED("NE-MOD-002", "NE-013", Severity.ERROR, "Modelo corrompido ou incompatível.", "Instalar novamente a partir da origem declarada."),
    MODEL_UNTRUSTED("NE-MOD-003", "NE-024", Severity.ERROR, "Integridade ou procedência do modelo não confirmada.", "Não usar o arquivo; obter outro de origem autenticada."),
    MODEL_OVER_BUDGET("NE-MOD-004", "NE-023", Severity.WARNING, "O modelo não cabe no orçamento atual.", "Usar uma variante menor."),
    BACKEND_UNAVAILABLE("NE-BCK-001", "NE-010", Severity.INFO, "Backend indisponível neste aparelho.", "Nenhuma; o próximo backend é usado."),
    BACKEND_FAILED("NE-BCK-002", "NE-020", Severity.WARNING, "O backend falhou.", "Nenhuma; o próximo backend é usado."),
    BACKEND_SUSPENDED("NE-BCK-003", "NE-020", Severity.WARNING, "Backend suspenso após falhas repetidas.", "Aguardar o intervalo de proteção."),
    OPERATOR_UNSUPPORTED("NE-BCK-004", "NE-013", Severity.INFO, "O backend não executa um operador do modelo.", "Nenhuma; o próximo backend é usado."),
    NO_BACKEND("NE-BCK-005", "NE-020", Severity.ERROR, "Nenhum backend executou o modelo.", "Ver as tentativas no resultado."),
    PRECISION_REJECTED("NE-PRE-001", "NE-021", Severity.WARNING, "O resultado do backend excede a tolerância do modelo.", "Backend recusado para este modelo."),
    QUEUE_FULL("NE-SCH-001", "NE-018", Severity.WARNING, "Fila de inferência cheia.", "Reduzir a frequência dos pedidos."),
    TIMEOUT("NE-SCH-002", "NE-019", Severity.WARNING, "Tempo limite esgotado.", "Repetir sob demanda, sem laço automático."),
}

@Serializable
public data class NeuralError(
    val code: NeuralErrorCode,
    val cause: String = "",
    /** Classe da exceção que originou a falha, quando houve uma. */
    val type: String = "",
)

/** Falha interna já classificada. Nunca chega ao chamador: vira [NeuralResult.Failure]. */
public class NeuralException(public val error: NeuralError, cause: Throwable? = null) :
    RuntimeException("${error.code.code}: ${error.cause}", cause) {
    public constructor(code: NeuralErrorCode, detail: String, cause: Throwable? = null) : this(NeuralError(code, detail.take(200)), cause)
}
