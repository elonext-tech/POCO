package com.elonext.poco.neural.reference

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.ElementType.FLOAT16
import com.elonext.poco.neural.contracts.ElementType.FLOAT32
import com.elonext.poco.neural.contracts.ElementType.INT32
import com.elonext.poco.neural.contracts.ElementType.INT4
import com.elonext.poco.neural.contracts.ElementType.INT8
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.TensorSpec

/** O que o motor de referência executa, por operador e combinação de tipos. */
internal object Support {
    /** [graph] já passou pela conferência estrutural do parser. */
    fun unsupported(graph: ModelGraph): Set<String> {
        // Constantes e resultados de DEQUANTIZE sobre constantes: ambos conhecidos na abertura.
        val constant = BooleanArray(graph.tensors.size) { graph.tensors[it].data != null }
        val missing = sortedSetOf<String>()
        for (op in graph.operators) {
            if (!Check(graph, op, constant).supported()) missing += op.code
            if (op.code == "DEQUANTIZE" && op.inputs.all { it >= 0 && constant[it] }) op.outputs.forEach { constant[it] = true }
        }
        // Entradas e saídas do grafo em outros tipos não têm representação interna.
        if ((graph.inputs + graph.outputs).any { graph.tensors[it].spec.type !in ACTIVATIONS }) missing += "INTERFACE"
        return missing
    }

    private val ACTIVATIONS = setOf(FLOAT32, INT8)

    private class Check(private val graph: ModelGraph, private val op: GraphOperator, private val constant: BooleanArray) {
        private fun spec(i: Int): TensorSpec? = op.inputs.getOrNull(i)?.takeIf { it >= 0 }?.let { graph.tensors[it].spec }
        private fun known(i: Int) = constant[op.inputs[i]]
        private val x = spec(0)
        private val out = graph.tensors[op.outputs[0]].spec
        private fun option(name: String) = op.options[name]?.toInt() ?: 0

        private fun scalar(s: TensorSpec?) = s?.type != INT8 || s.quantization?.scales?.size == 1
        private fun same() = x?.type == out.type && x.type in ACTIVATIONS && scalar(x) && scalar(out)
        private fun sameScale() = same() && (x?.type == FLOAT32 || x?.quantization?.copy(axis = 0) == out.quantization?.copy(axis = 0))
        private fun fused() = option("fused_activation_function") in 0..3

        fun supported(): Boolean = op.outputs.size == 1 && x != null && when (op.code) {
            "CONV_2D", "DEPTHWISE_CONV_2D", "FULLY_CONNECTED" -> weighted()
            "MAX_POOL_2D", "AVERAGE_POOL_2D" -> sameScale() && fused()
            "RESHAPE" -> sameScale()
            "SOFTMAX", "LOGISTIC", "RELU", "RELU6" -> same()
            "ADD", "MUL" -> same() && fused() && spec(1)?.type == out.type && scalar(spec(1))
            "MEAN" -> same() && spec(1)?.type == INT32 && graph.tensors[op.inputs[1]].data != null
            "PAD" -> op.inputs.size == 2 && sameScale() && spec(1)?.type == INT32 && graph.tensors[op.inputs[1]].data != null
            "QUANTIZE" -> x.type in ACTIVATIONS && out.type == INT8 && scalar(x) && out.quantization?.scales?.size == 1
            "DEQUANTIZE" -> out.type == FLOAT32 && if (known(0)) x.type in CONSTANTS else x.type == INT8 && x.quantization?.scales?.size == 1
            else -> false
        }

        private fun weighted(): Boolean {
            val weights = spec(1) ?: return false
            val bias = spec(2)
            if (!same() || !fused() || !known(1) || (bias != null && !known(2)) || option("weights_format") != 0) return false
            val axis = if (op.code == "DEPTHWISE_CONV_2D") 3 else 0
            val q = weights.quantization
            val symmetric = q != null && q.zeroPoints.all { it == 0L } && (q.scales.size == 1 || q.axis == axis)
            return when (weights.type) {
                FLOAT32 -> x?.type == FLOAT32 && (bias == null || bias.type == FLOAT32)
                INT8, INT4 -> symmetric && (bias == null || bias.type == if (x?.type == INT8) INT32 else FLOAT32)
                else -> false
            }
        }

        private companion object {
            val CONSTANTS: Set<ElementType> = setOf(FLOAT16, INT8, INT4)
        }
    }
}
