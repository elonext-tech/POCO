package com.elonext.poco.neural.contracts

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.runtime.Backend
import kotlinx.serialization.Serializable

/**
 * Informe [modelId] para um modelo específico, com entradas no tipo exato dele, ou [task] para o roteador escolher a menor
 * variante suficiente. Por [task], entradas FLOAT32 servem a qualquer variante e a saída também volta em FLOAT32.
 */
public class InferenceRequest(
    public val inputs: List<Tensor>,
    public val modelId: String? = null,
    public val task: String? = null,
    public val priority: WorkPriority = WorkPriority.USER_VISIBLE,
    /** Só pode reduzir o tempo limite da política do POCO Engine. */
    public val timeoutMs: Long? = null,
    /** Qualidade mínima medida exigida da variante; null aceita qualquer variante aprovada. */
    public val minQuality: Float? = null,
) {
    init {
        require((modelId == null) != (task == null)) { "Informe modelId ou task" }
        require(timeoutMs == null || timeoutMs > 0) { "timeoutMs=$timeoutMs" }
    }
}

@Serializable
public data class Attempt(
    val backend: Backend,
    /** Nome do motor registrado; dois motores podem usar o mesmo tipo de hardware. */
    val engine: String,
    val error: NeuralError?,
)

/** O que aconteceu na execução; não contém entradas nem saídas. */
@Serializable
public data class ExecutionReport(
    val modelId: String,
    val modelVersion: String,
    val precision: Precision,
    val routing: String,
    val attempts: List<Attempt>,
    /** Motores que nem foram tentados, com o motivo. */
    val skipped: List<Attempt>,
    val placement: Placement?,
    /** Tempo da inferência no backend, sem fila nem carga. */
    val inferenceNs: Long?,
    val totalNs: Long,
    val sessionReused: Boolean,
) {
    /** Um backend anterior da ordem falhou. */
    val recovered: Boolean get() = attempts.size > 1 && attempts.last().error == null
}

public sealed interface NeuralResult {
    public class Success(public val outputs: List<Tensor>, public val report: ExecutionReport) : NeuralResult
    public class Failure(public val error: NeuralError, public val report: ExecutionReport?) : NeuralResult
}
