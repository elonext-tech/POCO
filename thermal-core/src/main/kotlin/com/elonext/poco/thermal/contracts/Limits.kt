package com.elonext.poco.thermal.contracts

import com.elonext.poco.core.policy.WorkPriority
import kotlinx.serialization.Serializable

/** Teto de um nível. Percentuais incidem sobre o que os pilares 01 e 02 já permitiram; nada aqui amplia. */
@Serializable
public data class ThermalLimits(
    val risk: ThermalRisk,
    val memoryPercent: Int,
    val maxConcurrency: Int,
    val maxHeavy: Int,
    val maxThreads: Int,
    val timeoutPercent: Int,
    val gpuAllowed: Boolean,
    val npuAllowed: Boolean,
    val priorities: Set<WorkPriority>,
    val maxBatch: Int,
    val contextPercent: Int,
    val generationPercent: Int,
    /** Pausa pedida entre blocos de trabalho intensivo. */
    val pauseMs: Long,
) {
    init {
        require(memoryPercent in 1..100 && timeoutPercent in 1..100 && contextPercent in 1..100 && generationPercent in 1..100) { "Percentual fora de 1 a 100" }
        require(maxConcurrency >= 1 && maxHeavy in 0..maxConcurrency && maxThreads >= 1 && maxBatch >= 1 && pauseMs >= 0) { "Limite inválido" }
        require(WorkPriority.CRITICAL in priorities) { "Comandos rápidos nunca são suspensos" }
    }
}

/** Resultado da máquina de estados. [held]: o sinal melhorou, mas a histerese ainda segura o nível. */
@Serializable
public data class ThermalStep(val level: ThermalRisk, val previous: ThermalRisk, val changed: Boolean, val held: Boolean)

/** Recuperação gradual. [percent] = 100 é o orçamento cheio do nível atual. */
@Serializable
public data class Recovery(val stage: Int, val stages: Int, val percent: Int, val remainingMs: Long) {
    val active: Boolean get() = percent < 100

    public companion object { public val DONE: Recovery = Recovery(0, 0, 100, 0) }
}

@Serializable
public enum class ThermalResource { CPU_HEAVY, GPU, NPU, CAMERA, MODEL, AGENT }

/** Pedido ao coordenador. Os recursos são concedidos juntos ou nenhum é. */
public data class ResourceRequest(val id: String, val resources: Set<ThermalResource>, val priority: WorkPriority) {
    init { require(resources.isNotEmpty()) { "Pedido sem recurso" } }
}

public sealed interface ResourceGrant {
    /** Fechar devolve o recurso; fechar mais de uma vez é inofensivo. */
    public interface Lease : ResourceGrant, AutoCloseable
    public data class Refused(val reason: String) : ResourceGrant
}

/** O que o motor de inferência aceita ajustar. */
@Serializable
public enum class InferenceKnob { THREADS, BATCH, CONTEXT, GENERATION, MODEL_SIZE, CONCURRENCY, PRIORITY }

/** Parâmetros pedidos; null é "não se aplica" e nunca é preenchido pelo otimizador. */
@Serializable
public data class InferenceTuning(
    val threads: Int? = null,
    val batch: Int? = null,
    val contextTokens: Int? = null,
    val maxOutputTokens: Int? = null,
    val modelMemoryMb: Int? = null,
    val concurrency: Int? = null,
    val priority: WorkPriority? = null,
)

@Serializable
public data class Reduction(val knob: InferenceKnob, val from: String, val to: String, val risk: ThermalRisk, /** A redução pode mudar a resposta. */ val changesAnswer: Boolean)

/** Quem pediu recebe [reductions]; com [mustInform], precisa avisar a pessoa antes ou junto da resposta. */
@Serializable
public data class TunedInference(val tuning: InferenceTuning, val reductions: List<Reduction>) {
    val mustInform: Boolean get() = reductions.any { it.changesAnswer }
}
