package com.elonext.poco.neural.routing

import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.NeuralBudget
import com.elonext.poco.neural.budget.accelerator
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException

/** Fatos sobre um motor para um modelo; null significa desconhecido. */
public data class EngineFacts(
    val engine: String,
    val backend: Backend,
    val unavailable: String? = null,
    val unsupported: Set<String> = emptySet(),
    val suspended: Boolean = false,
    /** Resultado da validação numérica neste aparelho. */
    val accepted: Boolean? = null,
    /** Mediana medida neste aparelho. */
    val medianNs: Long? = null,
    val energyMwhPer1000: Double? = null,
)

public data class ModelChoice(val manifest: ModelManifest, val reason: String)
public data class EngineRejection(val engine: String, val backend: Backend, val code: NeuralErrorCode, val reason: String)
public data class Route(val order: List<EngineFacts>, val rejected: List<EngineRejection>, val reason: String)

/** Funções puras: os mesmos fatos produzem sempre a mesma decisão. */
public object Router {
    /** Perda de qualidade aceita de uma variante em relação ao modelo de origem. */
    public const val MAX_QUALITY_DROP: Float = 0.02f

    /**
     * A menor variante da tarefa que atende à qualidade, à perda aceita e ao orçamento de memória. Sem [minQuality], a perda
     * também é medida contra a melhor variante que cabe: uma economia não pode custar qualidade sem que alguém a tenha aceitado.
     */
    public fun chooseModel(manifests: List<ModelManifest>, task: String, budget: NeuralBudget, minQuality: Float? = null): ModelChoice {
        val variants = manifests.filter { it.task == task }
        if (variants.isEmpty()) throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "nenhum modelo para a tarefa $task")
        val byId = manifests.associateBy { it.id }
        val good = variants.filter { v -> qualityProblem(v, v.baseline?.let(byId::get), minQuality) == null }
        if (good.isEmpty()) throw NeuralException(NeuralErrorCode.MODEL_REJECTED, "nenhuma variante de $task atende à qualidade pedida")
        val fitting = good.filter { it.memoryMb <= budget.memoryMb }
        val top = fitting.mapNotNull { it.quality }.groupBy { it.metric to it.dataset }.mapValues { (_, all) -> all.maxOf { it.value } }
        val enough = if (minQuality != null) fitting else fitting.filter { v ->
            v.quality == null || top.getValue(v.quality.metric to v.quality.dataset) - v.quality.value <= MAX_QUALITY_DROP
        }
        val best = enough.minWithOrNull(compareBy({ it.memoryMb }, { it.sizeBytes }, { it.id }))
            ?: throw NeuralException(NeuralErrorCode.MODEL_OVER_BUDGET, "a menor variante pede ${good.minOf { it.memoryMb }} MB de ${budget.memoryMb} MB")
        return ModelChoice(best, "menor de ${enough.size} variante(s) suficiente(s) para $task")
    }

    /** null quando a variante pode ser usada. Sem qualidade medida a perda é desconhecida, e a variante é recusada. */
    public fun qualityProblem(variant: ModelManifest, baseline: ModelManifest?, minQuality: Float?): String? {
        val quality = variant.quality
        return when {
            minQuality != null && (quality == null || quality.value < minQuality) -> "qualidade ${quality?.value ?: "desconhecida"} abaixo de $minQuality"
            variant.baseline == null -> null
            quality == null -> "qualidade não medida"
            baseline?.quality == null -> "modelo de origem sem qualidade medida"
            baseline.quality.value - quality.value > MAX_QUALITY_DROP -> "perda de ${baseline.quality.value - quality.value} em relação à origem"
            else -> null
        }
    }

    public fun order(facts: List<EngineFacts>, budget: NeuralBudget, state: SystemState = SystemState()): Route {
        val rejected = mutableListOf<EngineRejection>()
        val candidates = facts.filter { f ->
            val problem = problem(f, budget)
            if (problem != null) rejected += EngineRejection(f.engine, f.backend, problem.first, problem.second)
            problem == null
        }
        val (last, others) = candidates.partition { it.backend == Backend.CPU_BASIC }
        val cpu = others.filter { !it.backend.accelerator }
        // Um acelerador precisa provar que é mais rápido que toda CPU otimizada; sem as duas medições ele não passa à frente.
        val cpuNs = cpu.map { it.medianNs }
        val (ahead, behind) = others.filter { it.backend.accelerator }.partition { a ->
            a.medianNs != null && cpuNs.all { it != null && a.medianNs < it }
        }
        val saving = state.powerSave == true || (state.charging != true && (state.batteryPercent ?: 100) <= 20)
        // O consumo reordena só quem já podia estar à frente: um acelerador mais lento que a CPU continua atrás dela.
        val energyKnown = saving && others.size > 1 && others.all { it.energyMwhPer1000 != null }
        // A referência é sempre a última; um acelerador mais lento que ela, sem CPU otimizada que ele vença, não traz ganho e sai da rota.
        val basicNs = last.firstOrNull()?.medianNs
        val slower = (if (cpu.isEmpty()) ahead + behind else behind).filter { it.medianNs != null && basicNs != null && it.medianNs >= basicNs }
        slower.mapTo(rejected) { EngineRejection(it.engine, it.backend, NeuralErrorCode.BACKEND_UNAVAILABLE, "mais lento que a CPU de referência neste aparelho") }
        val order = if (energyKnown) (ahead - slower + cpu).sortedBy { it.energyMwhPer1000 } + byLatency(behind - slower) + last
        else (ahead - slower).sortedBy { it.medianNs } + byLatency(cpu) + byLatency(behind - slower) + last
        val reason = when {
            order.isEmpty() -> "nenhum motor compatível"
            energyKnown -> "menor consumo medido, bateria em economia"
            (ahead - slower).isNotEmpty() -> "acelerador mais rápido que a CPU em medição deste aparelho"
            (ahead + behind).isNotEmpty() -> "acelerador sem vantagem medida sobre a CPU"
            cpu.isNotEmpty() -> "CPU otimizada"
            else -> "CPU de referência"
        }
        return Route(order, rejected, reason)
    }

    /** Dado parcial não vira vantagem: só ordena quando todos foram medidos. */
    private fun byLatency(list: List<EngineFacts>) = if (list.all { it.medianNs != null }) list.sortedBy { it.medianNs } else list

    private fun problem(f: EngineFacts, budget: NeuralBudget): Pair<NeuralErrorCode, String>? = when {
        f.unavailable != null -> NeuralErrorCode.BACKEND_UNAVAILABLE to f.unavailable
        f.backend != Backend.CPU_BASIC && f.backend !in budget.backends -> NeuralErrorCode.BACKEND_UNAVAILABLE to "fora do orçamento atual (perfil ${budget.profile})"
        f.unsupported.isNotEmpty() -> NeuralErrorCode.OPERATOR_UNSUPPORTED to f.unsupported.sorted().joinToString()
        f.backend == Backend.CPU_BASIC -> null
        f.accepted == false -> NeuralErrorCode.PRECISION_REJECTED to "recusado na validação deste aparelho"
        f.backend.accelerator && f.accepted == null -> NeuralErrorCode.BACKEND_UNAVAILABLE to "acelerador ainda não validado para este modelo"
        f.suspended -> NeuralErrorCode.BACKEND_SUSPENDED to "falhas repetidas"
        else -> null
    }
}
