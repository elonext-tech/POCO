package com.elonext.poco.neural.contracts

import kotlinx.serialization.Serializable
import java.nio.ByteBuffer

@Serializable
public enum class Precision { FLOAT32, FLOAT16, INT8, INT4 }

/** Limites aceitos em relação à referência do runtime oficial. */
@Serializable
public data class Tolerance(
    /** Maior diferença absoluta entre valores reais (já desquantizados) da saída. */
    val maxAbsoluteError: Float,
    val maxMeanError: Float,
    /** Fração mínima de casos em que o índice do maior valor coincide. */
    val minAgreement: Float,
) {
    init {
        require(maxAbsoluteError.isFinite() && maxAbsoluteError >= 0f && maxMeanError.isFinite() && maxMeanError >= 0f)
        require(minAgreement in 0f..1f)
    }
}

/** Qualidade medida no conjunto de teste, nunca estimada. */
@Serializable
public data class MeasuredQuality(val metric: String, val value: Float, val samples: Int, val dataset: String)

@Serializable
public data class ModelManifest(
    val id: String,
    /** Números separados por ponto; uma versão instalada só é trocada por outra mais nova. */
    val version: String,
    /** O que o modelo resolve, por exemplo "digit-classification". Variantes da mesma tarefa são intercambiáveis. */
    val task: String,
    val precision: Precision,
    val format: String,
    /** Caminho relativo ao diretório de modelos. */
    val file: String,
    val sizeBytes: Long,
    val sha256: String,
    val references: String,
    val referencesSha256: String,
    val license: String,
    /** Procedência: quem produziu, com quais dados e por qual programa. */
    val source: String,
    /** Id do modelo FLOAT32 de origem; null no próprio modelo de origem. */
    val baseline: String? = null,
    val memoryMb: Int,
    val tolerance: Tolerance,
    val quality: MeasuredQuality? = null,
)

/** Operador de um grafo; [code] usa o nome oficial do TFLite, por exemplo FULLY_CONNECTED. */
public data class GraphOperator(
    val code: String,
    val version: Int,
    val inputs: List<Int>,
    val outputs: List<Int>,
    /** Atributos lidos do modelo, por nome do esquema oficial (stride_w, padding, fused_activation_function...). */
    val options: Map<String, Double> = emptyMap(),
)

/** [data] só existe em tensores constantes. */
public class GraphTensor(public val spec: TensorSpec, public val data: ByteBuffer?)

public class ModelGraph(
    public val schemaVersion: Int,
    public val tensors: List<GraphTensor>,
    public val operators: List<GraphOperator>,
    public val inputs: List<Int>,
    public val outputs: List<Int>,
) {
    public val inputSpecs: List<TensorSpec> get() = inputs.map { tensors[it].spec }
    public val outputSpecs: List<TensorSpec> get() = outputs.map { tensors[it].spec }
    public val operatorCodes: Set<String> get() = operators.mapTo(sortedSetOf()) { it.code }
}

/** Uma entrada e a saída que o runtime oficial produziu para ela, nos tipos nativos do modelo. */
public class ReferenceCase(public val inputs: List<ByteBuffer>, public val outputs: List<ByteBuffer>)

/** Modelo já conferido (SHA-256), validado e pronto para qualquer backend. Os buffers são somente leitura. */
public class LoadedModel(
    public val manifest: ModelManifest,
    /** Buffer direto com o arquivo inteiro. */
    public val bytes: ByteBuffer,
    public val graph: ModelGraph,
    public val references: List<ReferenceCase>,
)
