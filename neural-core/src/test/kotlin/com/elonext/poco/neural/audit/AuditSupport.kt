package com.elonext.poco.neural.audit

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.reference.BasicDotKernel
import com.elonext.poco.neural.reference.DotKernel
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.neural.store.ModelRepository
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Apoio dos testes de auditoria: escrito por quem audita, sem reaproveitar os dublês de quem implementou o engine. */
internal val MODELS = File(System.getProperty("poco.models.dir"))
internal fun bundled(): ModelRepository = BundledModelRepository { File(MODELS, it).inputStream() }

internal fun loaded(id: String, repository: ModelRepository = bundled()): LoadedModel {
    val m = repository.manifests().first { it.id == id }
    val bytes = repository.model(m)
    val graph = ModelValidator.validate(m, bytes)
    return LoadedModel(m, bytes, graph, ReferenceSets.parse(repository.references(m), graph))
}

internal fun request(model: LoadedModel, case: Int = 0, timeoutMs: Long? = null) = InferenceRequest(
    model.graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, model.references[case].inputs[i]) }, model.manifest.id, timeoutMs = timeoutMs,
)

internal fun NeuralResult.code(): NeuralErrorCode? = (this as? NeuralResult.Failure)?.error?.code
internal fun NeuralResult.engine(): String? = (this as? NeuralResult.Success)?.report?.attempts?.last()?.engine

/** Calcula de verdade pela CPU de referência, com ganchos nos pontos em que uma corrida pode ocorrer. */
internal class Hooked(
    override val backend: Backend, override val name: String,
    @Volatile var onRun: () -> Unit = {}, @Volatile var onCancel: () -> Unit = {}, @Volatile var onPlacement: () -> Unit = {}, @Volatile var onUnsupported: () -> Unit = {},
    /** Chamado no meio da execução de um modelo com pesos inteiros. */
    @Volatile var onDot: () -> Unit = {},
) : InferenceBackend {
    private val real = ReferenceCpuBackend(object : DotKernel by BasicDotKernel {
        override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int { onDot(); return BasicDotKernel.dot(a, aOffset, b, bOffset, length) }
    })
    val active = AtomicInteger()
    val runs = AtomicInteger()
    override fun availability() = real.availability()
    override fun unsupported(graph: ModelGraph): Set<String> { onUnsupported(); return real.unsupported(graph) }
    override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
        val inner = real.open(model, options)
        return object : InferenceSession {
            override val placement: Placement get() { onPlacement(); return inner.placement }
            override fun cancel(): Boolean { onCancel(); return inner.cancel() }
            override fun close() = inner.close()
            override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
                active.incrementAndGet(); runs.incrementAndGet()
                try { onRun(); inner.run(inputs, outputs) } finally { active.decrementAndGet() }
            }
        }
    }
}
