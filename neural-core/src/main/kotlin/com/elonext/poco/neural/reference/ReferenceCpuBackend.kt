package com.elonext.poco.neural.reference

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.OperatorPlacement
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.tensor.checkTensors
import com.elonext.poco.neural.tensor.view
import kotlinx.coroutines.CancellationException

/**
 * Motor de referência em Kotlin puro: caminho universal de recuperação, sem biblioteca nativa, GPU ou NPU.
 * Prioriza exatidão e previsibilidade, não velocidade; usa sempre uma thread. O [kernel] só acelera os produtos
 * escalares de 8 bits e não altera o resultado.
 */
public class ReferenceCpuBackend(private val kernel: DotKernel = BasicDotKernel) : InferenceBackend {
    override val backend: Backend = Backend.CPU_BASIC
    override val name: String = "referencia-kotlin"
    override fun availability(): Availability = Availability(true, "Kotlin puro, sem dependência do aparelho", "1.0.0")
    override fun unsupported(graph: ModelGraph): Set<String> = Support.unsupported(graph)

    override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
        val missing = unsupported(model.graph)
        if (missing.isNotEmpty()) throw NeuralException(NeuralErrorCode.OPERATOR_UNSUPPORTED, missing.joinToString())
        return try {
            ReferenceSession(model.graph, kernel)
        } catch (e: OutOfMemoryError) {
            throw NeuralException(NeuralErrorCode.MEMORY_EXHAUSTED, "${model.manifest.id}: tensores da sessão", e)
        }
    }
}

internal class ReferenceSession(private val graph: ModelGraph, kernel: DotKernel) : InferenceSession, CancelCheck {
    @Volatile private var cancelled = false
    private var closed = false
    private val executed = ArrayList<OperatorPlacement>()

    override var placement: Placement = Placement(Backend.CPU_BASIC, emptySet(), PlacementEvidence.NONE, detail = "Ainda não executado")
        private set

    private var plan: Plan? = Plan(graph, kernel, this)

    override fun check() {
        if (cancelled) throw CancellationException("Inferência cancelada")
    }

    override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
        val plan = plan
        if (closed || plan == null) throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "sessão encerrada")
        checkTensors(graph.inputSpecs, inputs)
        checkTensors(graph.outputSpecs, outputs)
        outputs.forEach { if (it.data.isReadOnly) throw NeuralException(NeuralErrorCode.INPUT_INVALID, "${it.spec.name}: saída somente leitura") }
        cancelled = false
        executed.clear()
        graph.inputs.forEachIndexed { i, tensor -> plan.values[tensor].load(inputs[i]) }
        for (step in plan.steps) {
            check()
            step.run()
            executed += step.placement
        }
        graph.outputs.forEachIndexed { i, tensor -> plan.values[tensor].store(outputs[i]) }
        placement = Placement(
            Backend.CPU_BASIC, setOf(Backend.CPU_BASIC), PlacementEvidence.ENGINE_TRACE, executed.toList(), "Uma thread, Kotlin puro",
        )
    }

    /** Vale para a execução em curso; sem execução não tem efeito. */
    override fun cancel(): Boolean {
        cancelled = true
        return true
    }

    override fun close() {
        closed = true
        plan = null
    }
}

internal fun interface CancelCheck {
    /** Lança [CancellationException] quando a execução foi cancelada. */
    fun check()
}

/** Valores de um tensor durante a execução; exatamente um dos vetores existe. */
internal class Value(val floats: FloatArray? = null, val bytes: ByteArray? = null) {
    val f: FloatArray get() = checkNotNull(floats)
    val b: ByteArray get() = checkNotNull(bytes)

    /** Valor bruto do elemento, sem desquantizar. */
    operator fun get(i: Int): Double = if (floats != null) floats[i].toDouble() else b[i].toDouble()

    fun load(tensor: Tensor) {
        val data = tensor.view()
        if (floats != null) data.asFloatBuffer().get(floats) else data.get(b)
    }

    fun store(tensor: Tensor) {
        val data = tensor.view()
        if (floats != null) data.asFloatBuffer().put(floats) else data.put(b)
    }

    companion object {
        val NONE = Value()
        fun of(type: ElementType, elements: Int): Value = if (type == ElementType.FLOAT32) Value(floats = FloatArray(elements)) else Value(bytes = ByteArray(elements))
    }
}

internal class Step(val placement: OperatorPlacement, val run: () -> Unit)
