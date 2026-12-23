package com.elonext.poco.neural.contracts

import com.elonext.poco.core.runtime.Backend
import kotlinx.serialization.Serializable

/** Motivo sempre preenchido quando algo não está disponível. */
@Serializable
public data class Availability(val available: Boolean, val reason: String, val version: String? = null)

/** Fonte da prova de onde a execução ocorreu. */
@Serializable
public enum class PlacementEvidence {
    /** O próprio engine executou e contou cada operador. */
    ENGINE_TRACE,

    /** O runtime informou a delegação dos operadores. */
    RUNTIME_REPORT,

    /** Não há prova; [Placement.effective] fica vazio. */
    NONE,
}

@Serializable
public data class OperatorPlacement(val operator: String, val backend: Backend, val kernel: String = "")

/** Hardware solicitado e o que de fato executou. */
@Serializable
public data class Placement(
    val requested: Backend,
    /** Vazio quando não há prova. Mais de um valor significa execução híbrida. */
    val effective: Set<Backend>,
    val evidence: PlacementEvidence,
    /** null quando o runtime não detalha por operador; nunca é preenchido por suposição. */
    val operators: List<OperatorPlacement>? = null,
    val detail: String = "",
    /** O runtime informou que parte ou todo o modelo ficou na CPU, sem dizer quais operadores. */
    val cpuShare: Boolean = false,
) {
    init {
        require(evidence != PlacementEvidence.NONE || effective.isEmpty()) { "Hardware efetivo exige prova" }
        require(operators == null || operators.mapTo(mutableSetOf()) { it.backend } == effective) { "Operadores divergem do hardware efetivo" }
    }

    /** Execução dividida entre dispositivos, com prova de cada parte ou só com o aviso do runtime. */
    val hybrid: Boolean get() = effective.size > 1 || cpuShare
    val proven: Boolean get() = effective.isNotEmpty()
    val asRequested: Boolean get() = effective == setOf(requested) && !cpuShare
}

public data class SessionOptions(
    /** Já limitado pela política do POCO Engine. */
    val threads: Int = 1,
    /** Verdadeiro quando a abertura deve parar de procurar a prova do hardware usado e entregar a sessão como está. */
    val stopProof: () -> Boolean = { false },
) {
    init { require(threads in 1..8) { "threads=$threads" } }
}

/**
 * Um motor de inferência. [availability] e [unsupported] são baratos e não tocam em drivers;
 * [open] pode falhar lançando exceção, que o engine converte em erro tipado e trata com o próximo backend.
 */
public interface InferenceBackend {
    public val backend: Backend
    public val name: String
    public fun availability(): Availability

    /** Nomes dos operadores que este backend não executa neste modelo; vazio quando atende a todos. */
    public fun unsupported(graph: ModelGraph): Set<String>

    /**
     * Carrega as bibliotecas que [open] vai usar. Pode demorar e não é interrompida; o engine a chama uma vez, fora das
     * vagas de inferência. Chamar de novo é inofensivo.
     */
    public fun prepare() {}
    public fun open(model: LoadedModel, options: SessionOptions): InferenceSession
}

/** Chamada por uma thread de cada vez; somente [cancel] pode vir de outra thread. */
public interface InferenceSession : AutoCloseable {
    /** Lido depois de [run]; pode mudar após a primeira execução. */
    public val placement: Placement

    /** Continua a busca da prova que a abertura interrompeu, até achá-la ou [stop] responder verdadeiro. */
    public fun prove(stop: () -> Boolean) {}

    /** Escreve o resultado em [outputs]. Lança em caso de falha; após [cancel] lança [kotlinx.coroutines.CancellationException]. */
    public fun run(inputs: List<Tensor>, outputs: List<Tensor>)

    /** Pede a interrupção da execução em curso. Devolve false quando o runtime não oferece interrupção. */
    public fun cancel(): Boolean
}
