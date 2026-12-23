package com.elonext.poco.neural.quantization

import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision
import kotlinx.serialization.Serializable

/** Comparação medida entre uma variante e o seu modelo de origem. */
@Serializable
public data class VariantReport(
    val id: String,
    val baseline: String,
    val precision: Precision,
    val sizeBytes: Long,
    val baselineSizeBytes: Long,
    /** Memória dos tensores constantes no formato do arquivo. */
    val constantBytes: Long,
    val baselineConstantBytes: Long,
    /** Queda da métrica em relação à origem; negativa quando a variante mediu melhor. null sem medições comparáveis. */
    val qualityDrop: Float?,
    val detail: String,
) {
    /** Fração do arquivo eliminada; negativa quando a variante é maior. */
    val sizeReduction: Float get() = 1f - sizeBytes.toFloat() / baselineSizeBytes

    /** Sem qualidade medida dos dois lados a perda é desconhecida, e a variante não é aceita. */
    public fun acceptable(maxDrop: Float): Boolean {
        require(maxDrop.isFinite() && maxDrop >= 0f) { "maxDrop=$maxDrop" }
        return qualityDrop != null && qualityDrop <= maxDrop
    }
}

public object QuantizationAnalyzer {
    public fun compare(variant: ModelManifest, variantGraph: ModelGraph, baseline: ModelManifest, baselineGraph: ModelGraph): VariantReport {
        require(variant.baseline == baseline.id) { "${variant.id}: a origem é ${variant.baseline}, não ${baseline.id}" }
        val ours = variant.quality
        val theirs = baseline.quality
        var drop: Float? = null
        val detail = when {
            ours == null -> "${variant.id} sem qualidade medida"
            theirs == null -> "${baseline.id} sem qualidade medida"
            !ours.value.isFinite() || !theirs.value.isFinite() -> "Qualidade inválida"
            ours.metric != theirs.metric || ours.dataset != theirs.dataset || ours.samples != theirs.samples -> "Medições em condições diferentes"
            else -> {
                drop = theirs.value - ours.value
                "Medido em ${ours.samples} amostras"
            }
        }
        return VariantReport(
            variant.id, baseline.id, variant.precision, variant.sizeBytes, baseline.sizeBytes,
            constantBytes(variantGraph), constantBytes(baselineGraph), drop, detail,
        )
    }

    /** Uma comparação por variante cuja origem também está em [models]. */
    public fun analyze(models: List<LoadedModel>): List<VariantReport> {
        val byId = models.associateBy { it.manifest.id }
        return models.mapNotNull { m -> byId[m.manifest.baseline]?.let { compare(m.manifest, m.graph, it.manifest, it.graph) } }
    }

    public fun constantBytes(graph: ModelGraph): Long = graph.tensors.sumOf { if (it.data == null) 0L else it.spec.bytes.toLong() }
}
