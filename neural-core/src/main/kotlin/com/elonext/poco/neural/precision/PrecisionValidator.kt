package com.elonext.poco.neural.precision

import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.tensor.toFloats
import com.elonext.poco.neural.tensor.view
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import kotlin.math.abs

/** Erros em valores reais. Saída não finita aparece como [finite] falso e erro [Float.MAX_VALUE], que o JSON representa. */
@Serializable
public data class PrecisionReport(
    val cases: Int,
    val maxAbsoluteError: Float,
    val meanError: Float,
    val agreement: Float,
    val finite: Boolean,
    val accepted: Boolean,
    val reason: String,
)

/** Executa os casos de referência na sessão e compara com o que o runtime oficial produziu. */
public object PrecisionValidator {
    /** Relatório de uma validação que não chegou a medir. */
    public fun failed(reason: String): PrecisionReport =
        PrecisionReport(0, Float.MAX_VALUE, Float.MAX_VALUE, 0f, finite = false, accepted = false, reason)

    /** Exceções da sessão são repassadas: falhar é diferente de errar. [beforeCase] pode lançar para interromper entre os casos. */
    public fun evaluate(model: LoadedModel, session: InferenceSession, maxCases: Int = Int.MAX_VALUE, beforeCase: () -> Unit = {}): PrecisionReport {
        require(maxCases > 0) { "maxCases=$maxCases" }
        val cases = model.references.take(maxCases)
        if (cases.isEmpty()) return failed("Modelo sem casos de referência")
        val inputs = model.graph.inputSpecs.map(::allocate)
        val outputs = model.graph.outputSpecs.map(::allocate)
        var worst = 0f
        var sum = 0.0
        var values = 0L
        var agreed = 0
        var finite = true
        for (case in cases) {
            beforeCase()
            inputs.zip(case.inputs) { tensor, bytes -> tensor.view().put(bytes.duplicate()) }
            // Um backend que não escreve a saída não pode aproveitar o resultado do caso anterior.
            outputs.forEach { t -> for (i in 0 until t.spec.bytes) t.data.put(i, 0) }
            session.run(inputs, outputs)
            var same = true
            outputs.zip(case.outputs) { tensor, bytes ->
                val got = tensor.toFloats()
                val want = Tensor(tensor.spec, bytes).toFloats()
                for (i in got.indices) {
                    val error = abs(got[i] - want[i])
                    if (!error.isFinite()) finite = false else worst = maxOf(worst, error)
                    sum += error
                    values++
                }
                same = same && peak(got) == peak(want)
            }
            if (same) agreed++
        }
        val agreement = agreed.toFloat() / cases.size
        if (!finite) {
            return PrecisionReport(cases.size, Float.MAX_VALUE, Float.MAX_VALUE, agreement, finite = false, accepted = false, "Saída com NaN ou infinito")
        }
        val limit = model.manifest.tolerance
        val mean = (sum / values).toFloat()
        val problem = when {
            worst > limit.maxAbsoluteError -> "Erro máximo $worst acima de ${limit.maxAbsoluteError}"
            mean > limit.maxMeanError -> "Erro médio $mean acima de ${limit.maxMeanError}"
            agreement < limit.minAgreement -> "Concordância $agreement abaixo de ${limit.minAgreement}"
            else -> null
        }
        return PrecisionReport(cases.size, worst, mean, agreement, finite = true, accepted = problem == null, problem ?: "Dentro da tolerância")
    }

    private fun allocate(spec: TensorSpec) = Tensor(spec, ByteBuffer.allocateDirect(spec.bytes))

    private fun peak(values: FloatArray): Int {
        var best = 0
        for (i in values.indices) if (values[i] > values[best]) best = i
        return best
    }
}
