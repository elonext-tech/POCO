package com.elonext.poco.neural

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.GraphTensor
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.ReferenceCase
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.contracts.Tolerance
import com.elonext.poco.neural.hardware.NeuralHardware
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/** Aparelho fictício usado só em testes; nenhuma medição daqui vira resultado. */
val STRONG = NeuralHardware(
    arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
    openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 11_000, androidApi = 36,
)

fun policy(
    memoryMb: Int = 512, concurrency: Int = 4, heavy: Int = 2, timeoutMs: Long = 10_000, backends: List<Backend> = Backend.entries - Backend.EXTERNAL,
    priorities: Set<WorkPriority> = WorkPriority.entries.toSet(),
) = ResourcePolicy(PerformanceProfile.PRO, memoryMb, concurrency, heavy, timeoutMs, backends, priorities, emptySet(), emptySet())

class FakeHost(initial: ResourcePolicy = policy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    val requests = java.util.Collections.synchronizedList(mutableListOf<WorkRequest>())
    fun change(p: ResourcePolicy) { policy.value = p; governor.update(p) }
    override fun select(operation: Operation): Selection = error("não usado")
    override fun admit(request: WorkRequest): Admission { requests += request; return governor.admit(request) }
}

class FakeClock(@Volatile var now: Long = 0) : EngineClock {
    override fun wallMs() = now / 1_000_000
    override fun monotonicNs() = now
}

fun manifest(id: String = "m", precision: Precision = Precision.FLOAT32, memoryMb: Int = 10, size: Long = 100, quality: Float? = 0.95f, baseline: String? = null, version: String = "1.0") =
    ModelManifest(id, version, "t", precision, "tflite", "$id.tflite", size, "0".repeat(64 - id.length.coerceAtMost(64)) + "a".repeat(id.length), "$id.ref", "0".repeat(64), "MIT", "teste",
        baseline, memoryMb, Tolerance(0.01f, 0.01f, 1f), quality?.let { MeasuredQuality("accuracy", it, 100, "teste") })

private val SPEC = TensorSpec("x", ElementType.FLOAT32, listOf(1, 2))
fun floats(vararg v: Float): ByteBuffer = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach(::putFloat); flip() }

/** Modelo que devolve a própria entrada. */
fun identity(m: ModelManifest = manifest()) = LoadedModel(
    m, ByteBuffer.allocateDirect(4), ModelGraph(3, listOf(GraphTensor(SPEC, null), GraphTensor(SPEC.copy(name = "y"), null)), listOf(GraphOperator("RELU", 1, listOf(0), listOf(1))), listOf(0), listOf(1)),
    listOf(ReferenceCase(listOf(floats(1f, 2f)), listOf(floats(1f, 2f)))),
)

/** Copia a entrada para a saída; [behavior] decide falhas e demoras. */
class FakeBackend(
    override val backend: Backend, override val name: String = backend.name.lowercase(),
    var available: Boolean = true, val missing: Set<String> = emptySet(), val openDelayMs: Long = 0,
    @Volatile var behavior: (FakeSession) -> Unit = {},
) : InferenceBackend {
    val opened = AtomicInteger()
    val closed = AtomicInteger()
    val runs = AtomicInteger()
    val overlap = AtomicInteger()
    override fun availability() = Availability(available, if (available) "teste" else "desligado", "1")
    override fun unsupported(graph: ModelGraph) = missing
    override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
        opened.incrementAndGet()
        if (openDelayMs > 0) Thread.sleep(openDelayMs)
        return FakeSession(this)
    }
}

class FakeSession(private val owner: FakeBackend) : InferenceSession {
    private val using = AtomicInteger()
    @Volatile var cancelled = false
    @Volatile var closedNow = false
    var bias = 0f
    override val placement = Placement(owner.backend, setOf(owner.backend), PlacementEvidence.ENGINE_TRACE)
    override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
        check(!closedNow) { "sessão usada depois de fechada" }
        if (using.incrementAndGet() != 1) owner.overlap.incrementAndGet()
        try {
            owner.runs.incrementAndGet()
            owner.behavior(this)
            for (i in outputs.indices) {
                val source = inputs[i % inputs.size].data
                val out = outputs[i].data
                if (bias == 0f) out.duplicate().put(source.duplicate().apply { clear() })
                else for (k in 0 until minOf(source.capacity(), out.capacity()) / 4) out.putFloat(k * 4, source.getFloat(k * 4) + bias)
            }
        } finally { using.decrementAndGet() }
    }
    fun waitForCancel() { while (!cancelled) Thread.sleep(1); throw CancellationException("cancelada") }
    override fun cancel(): Boolean { cancelled = true; return true }
    override fun close() { check(using.get() == 0) { "fechada em uso" }; closedNow = true; owner.closed.incrementAndGet() }
}

fun input(vararg v: Float = floatArrayOf(3f, 4f)) = listOf(Tensor(SPEC, floats(*v)))
fun await(what: String, timeoutMs: Long = 3_000, condition: () -> Boolean) {
    val end = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) { if (System.nanoTime() > end) throw AssertionError("não aconteceu: $what"); Thread.sleep(2) }
}
