package com.elonext.poco.memory.model

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Precision

public sealed interface VariantChoice {
    public val reasons: List<String>

    public data class Chosen(val entry: ModelEntry, override val reasons: List<String>) : VariantChoice
    public data class None(override val reasons: List<String>) : VariantChoice
}

/** Escolhe entre variantes já publicadas da mesma tarefa. Nada é convertido nem gerado no aparelho. */
public object VariantSelector {
    /**
     * [latencyMs] traz só latências medidas neste aparelho, por id. Ela só ordena quando todas as variantes aceitas foram
     * medidas; do contrário uma não medida pareceria pior ou melhor sem prova. Sem ela, vence a que ocupa menos memória.
     */
    public fun select(
        candidates: List<ModelEntry>,
        budgetBytes: Long,
        available: Set<Backend>,
        maxQualityDrop: Float,
        latencyMs: Map<String, Long> = emptyMap(),
    ): VariantChoice {
        require(maxQualityDrop.isFinite() && maxQualityDrop >= 0f) { "maxQualityDrop=$maxQualityDrop" }
        require(candidates.mapTo(HashSet()) { it.task }.size <= 1) { "Variantes de tarefas diferentes" }
        val reasons = ArrayList<String>()
        val byId = candidates.associateBy { it.id }
        val accepted = candidates.filter { e ->
            val problem = when {
                e.reserveBytes > budgetBytes -> "precisa de ${e.reserveBytes} bytes, orçamento de $budgetBytes"
                e.backends.none { it in available } -> "nenhum backend disponível"
                else -> qualityProblem(e, byId, maxQualityDrop)
            }
            if (problem != null) reasons += "${e.id}: $problem"
            problem == null
        }
        if (accepted.isEmpty()) return VariantChoice.None(reasons.ifEmpty { listOf("Nenhuma variante candidata") })

        val unmeasured = accepted.filter { (latencyMs[it.id] ?: -1) < 0 }.map { it.id }.sorted()
        val bySize = compareBy<ModelEntry> { it.reserveBytes }.thenBy { drop(it, byId) ?: 0f }.thenBy { it.id }
        val best = if (unmeasured.isEmpty()) {
            reasons += "latência medida em todas as aceitas"
            accepted.minWith(compareBy<ModelEntry> { latencyMs.getValue(it.id) }.then(bySize))
        } else {
            reasons += "latência não medida, fora da escolha: ${unmeasured.joinToString()}"
            accepted.minWith(bySize)
        }
        reasons += "${best.id}: ${best.reserveBytes} bytes" + if (best.measuredPeakBytes == null) " estimados" else " de pico medido"
        return VariantChoice.Chosen(best, reasons)
    }

    private fun isVariant(e: ModelEntry) = e.baseline != null || e.precision != Precision.FLOAT32

    private fun qualityProblem(e: ModelEntry, byId: Map<String, ModelEntry>, maxDrop: Float): String? {
        if (!isVariant(e)) return null
        val drop = drop(e, byId) ?: return "sem qualidade medida comparável à origem"
        return if (drop > maxDrop) "perda de qualidade de $drop, limite de $maxDrop" else null
    }

    /** O modelo de origem no fim da cadeia; null se ela estiver incompleta ou em círculo. */
    private fun root(e: ModelEntry, byId: Map<String, ModelEntry>): ModelEntry? {
        var at = byId[e.baseline ?: return null] ?: return null
        repeat(byId.size) { at = byId[at.baseline ?: return at] ?: return null }
        return null
    }

    /** Perda contra o original, e não contra a variante anterior: perdas pequenas em sequência somam. Maior é melhor na métrica. null sem duas medições finitas com a mesma métrica, o mesmo conjunto e o mesmo número de amostras. */
    private fun drop(e: ModelEntry, byId: Map<String, ModelEntry>): Float? {
        val ours = e.quality ?: return null
        val theirs = root(e, byId)?.quality ?: return null
        if (ours.metric != theirs.metric || ours.dataset != theirs.dataset || ours.samples != theirs.samples || ours.samples <= 0) return null
        return (theirs.value - ours.value).takeIf { it.isFinite() }
    }
}
