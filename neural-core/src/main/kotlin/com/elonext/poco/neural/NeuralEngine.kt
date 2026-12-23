package com.elonext.poco.neural

import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.benchmark.BoundedBenchmark
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.MemoryProfile
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.backend.BackendRegistry
import com.elonext.poco.neural.backend.Calibration
import com.elonext.poco.neural.backend.CalibrationStore
import com.elonext.poco.neural.backend.neuralError
import com.elonext.poco.neural.benchmark.MemoryProbe
import com.elonext.poco.neural.benchmark.ProcMemoryProbe
import com.elonext.poco.neural.benchmark.directTensor
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralBudget
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.neural.budget.accelerator
import com.elonext.poco.neural.contracts.Attempt
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.ExecutionReport
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralError
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.diagnostics.ExecutionLog
import com.elonext.poco.neural.diagnostics.ExecutionRecord
import com.elonext.poco.neural.diagnostics.NeuralDiagnosticReport
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.precision.PrecisionValidator
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.routing.EngineFacts
import com.elonext.poco.neural.routing.Route
import com.elonext.poco.neural.routing.Router
import com.elonext.poco.neural.scheduling.CancelToken
import com.elonext.poco.neural.scheduling.InferenceScheduler
import com.elonext.poco.neural.session.SessionManager
import com.elonext.poco.neural.store.ModelLoader
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.tensor.TensorManager
import com.elonext.poco.neural.tensor.checkTensors
import com.elonext.poco.neural.tensor.toFloats
import com.elonext.poco.neural.tensor.writeFloats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public object NeuralInfo { public const val VERSION: String = "0.1.0" }

public enum class NeuralState { READY, CLOSED }

/** O que o engine lê do aparelho; sempre vem do POCO Engine. */
public class NeuralPlatform(
    public val host: NeuralEngineHost,
    public val hardware: () -> NeuralHardware,
    public val state: () -> SystemState = { SystemState() },
    public val memory: () -> MemoryProfile? = { null },
) {
    public companion object {
        public fun of(engine: PocoEngine): NeuralPlatform = NeuralPlatform(
            host = engine,
            hardware = { NeuralHardware.from(engine.snapshot.value, engine.capabilities.value) },
            state = { engine.snapshot.value?.state ?: SystemState() },
            memory = { engine.snapshot.value?.hardware?.memory },
        )
    }
}

public class NeuralConfig(
    /** Teto próprio; a política do POCO Engine e o perfil ainda podem reduzi-lo. */
    public val maxConcurrency: Int = 3,
    public val queueCapacity: Int = 16,
    public val sessionIdleMs: Long = 30_000,
    /** Prazo para um backend obedecer ao cancelamento. */
    public val cancelGraceMs: Long = 2_000,
    public val pooledTensorBytes: Long = 8L shl 20,
    public val historySize: Int = 50,
    /** Casos de referência conferidos no primeiro uso de uma CPU otimizada. */
    public val firstUseCases: Int = 4,
    public val controls: BudgetControls = BudgetControls(),
)

/**
 * Interface central de inferência. Criar o engine não carrega modelos nem toca em drivers.
 * [run] nunca lança por falha prevista; só o cancelamento do chamador se propaga.
 * Um acelerador só entra em uso depois de [calibrate] aprová-lo para o modelo neste aparelho.
 */
public class NeuralEngine(
    private val platform: NeuralPlatform,
    models: ModelRepository,
    backends: List<InferenceBackend>,
    private val config: NeuralConfig = NeuralConfig(),
    /** Identifica sistema, versão e tipo de aparelho; medições de outro ambiente são ignoradas. */
    private val environment: String = "desconhecido",
    calibrations: CalibrationStore = CalibrationStore.None,
    private val memoryProbe: MemoryProbe = ProcMemoryProbe,
    private val clock: EngineClock = EngineClock.System,
) : AutoCloseable {
    // Sem CPU de referência não existe caminho universal de recuperação.
    public val registry: BackendRegistry = BackendRegistry(
        if (backends.any { it.backend == Backend.CPU_BASIC }) backends else backends + ReferenceCpuBackend(), environment, clock, calibrations,
    )
    public val tensors: TensorManager = TensorManager(config.pooledTensorBytes)
    private val loader = ModelLoader(models)
    private val sessions = SessionManager({ budget().memoryMb }, config.sessionIdleMs, clock, loader::forget)
    private val scheduler = InferenceScheduler(
        config.maxConcurrency, config.queueCapacity, { budget().concurrency }, config.cancelGraceMs, idle = sessions::releaseIdle,
    )
    private val log = ExecutionLog(config.historySize)
    private val _state = MutableStateFlow(NeuralState.READY)

    public val state: StateFlow<NeuralState> = _state.asStateFlow()

    public fun budget(): NeuralBudget =
        ResourceBudget.derive(platform.host.policy.value, platform.hardware(), platform.state(), platform.memory(), config.controls)

    public fun models(): List<ModelManifest> = loader.manifests()

    /** Acompanha uma execução: tentativas, prazo e o que entra no relatório. */
    private inner class Execution(val manifest: ModelManifest, val routing: String) {
        val startNs = clock.monotonicNs()
        val attempts = mutableListOf<Attempt>()
        var skipped = emptyList<Attempt>()

        fun report(placement: Placement? = null, inferenceNs: Long? = null, reused: Boolean = false) = ExecutionReport(
            manifest.id, manifest.version, manifest.precision, routing, attempts.toList(), skipped, placement, inferenceNs, clock.monotonicNs() - startNs, reused,
        )
    }

    private class Produced(val outputs: List<Tensor>, val placement: Placement, val ns: Long, val reused: Boolean)

    public suspend fun run(request: InferenceRequest): NeuralResult {
        var execution: Execution? = null
        val result = try {
            if (state.value == NeuralState.CLOSED) throw NeuralException(NeuralErrorCode.ENGINE_CLOSED, "")
            val budget = budget()
            val (manifest, why) = choose(request, budget)
            execute(request, budget, Execution(manifest, why).also { execution = it })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NeuralResult.Failure(classify(e), execution?.report())
        } catch (e: OutOfMemoryError) {
            trim()
            NeuralResult.Failure(neuralError(NeuralErrorCode.MEMORY_EXHAUSTED, e), execution?.report())
        }
        log.add(when (result) {
            is NeuralResult.Success -> ExecutionRecord(clock.wallMs(), result.report, null)
            is NeuralResult.Failure -> ExecutionRecord(clock.wallMs(), result.report, result.error)
        })
        return result
    }

    private fun choose(request: InferenceRequest, budget: NeuralBudget): Pair<ModelManifest, String> {
        val manifests = loader.manifests()
        val task = request.task
        if (task != null) return Router.chooseModel(manifests, task, budget, request.minQuality).let { it.manifest to it.reason }
        val manifest = manifests.firstOrNull { it.id == request.modelId }
            ?: throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, request.modelId.orEmpty())
        Router.qualityProblem(manifest, manifests.firstOrNull { it.id == manifest.baseline }, request.minQuality)
            ?.let { throw NeuralException(NeuralErrorCode.MODEL_REJECTED, it) }
        if (manifest.memoryMb > budget.memoryMb) throw NeuralException(NeuralErrorCode.MODEL_OVER_BUDGET, "${manifest.memoryMb} MB pedidos, orçamento de ${budget.memoryMb} MB")
        return manifest to "modelo pedido pelo chamador"
    }

    private suspend fun execute(request: InferenceRequest, granted: NeuralBudget, execution: Execution): NeuralResult {
        val manifest = execution.manifest
        var budget = granted
        val accelerated = Router.order(registry.facts(manifest, null), budget, platform.state()).order.firstOrNull()?.backend?.accelerator == true
        var admission = admit(manifest, request.priority, heavy = accelerated)
        if (accelerated && admission is Admission.Refused) {
            // Sem vaga para trabalho custoso ainda pode haver para a CPU.
            budget = budget.copy(backends = budget.backends.filter { !it.accelerator })
            admission = admit(manifest, request.priority, heavy = false)
        }
        val ticket = when (admission) {
            is Admission.Refused -> throw NeuralException(NeuralErrorCode.ADMISSION_REFUSED, admission.reason)
            is Admission.Granted -> admission
        }
        try {
            val deadline = execution.startNs + minOf(request.timeoutMs ?: budget.timeoutMs, budget.timeoutMs) * 1_000_000
            val model = load(manifest, request.priority, deadline)
            // Pela tarefa, quem chama não sabe qual variante será usada: fala em FLOAT32 e o engine converte.
            val converts = request.task != null && request.inputs.any { it.spec.type == ElementType.FLOAT32 } &&
                request.inputs.map { it.spec.type } != model.graph.inputSpecs.map { it.type }
            val inputs = if (converts) fromFloats(model.graph.inputSpecs, request.inputs) else request.inputs
            tensors.check(model.graph.inputSpecs, inputs)
            val route = Router.order(registry.facts(manifest, model.graph), budget, platform.state())
            execution.skipped = route.rejected.map { Attempt(it.backend, it.engine, NeuralError(it.code, it.reason)) }
            return attempts(request, inputs, converts, budget, execution, model, route, deadline)
        } finally {
            ticket.close()
        }
    }

    private suspend fun attempts(
        request: InferenceRequest, inputs: List<Tensor>, converts: Boolean, budget: NeuralBudget, execution: Execution, model: LoadedModel, route: Route, deadline: Long,
    ): NeuralResult {
        var last: NeuralError? = null
        for ((index, facts) in route.order.withIndex()) {
            val leftMs = (deadline - clock.monotonicNs()) / 1_000_000
            if (leftMs <= 0) { last = NeuralError(NeuralErrorCode.TIMEOUT, "prazo do pedido esgotado"); break }
            val basic = facts.backend == Backend.CPU_BASIC
            val breaker = registry.breaker(facts.engine)
            if (!basic && !breaker.tryAcquire()) {
                execution.attempts += Attempt(facts.backend, facts.engine, NeuralError(NeuralErrorCode.BACKEND_SUSPENDED, "aguardando nova tentativa"))
                continue
            }
            // Um motor travado não pode consumir o prazo inteiro enquanto houver outro para tentar.
            val limit = if (index < route.order.lastIndex) (leftMs / 2).coerceAtLeast(1) else leftMs
            var started = false
            val error = try {
                val made = scheduler.submit(request.priority, limit) { token -> started = true; infer(facts, model, inputs, budget.threads, token) }
                registry.success(facts.engine, model.manifest, model.graph.operatorCodes, made.ns)
                execution.attempts += Attempt(facts.backend, facts.engine, null)
                return NeuralResult.Success(if (converts) made.outputs.map(::asFloats) else made.outputs, execution.report(made.placement, made.ns, made.reused))
            } catch (e: CancellationException) {
                breaker.release()
                throw e
            } catch (e: Throwable) {
                classify(e)
            }
            last = error
            execution.attempts += Attempt(facts.backend, facts.engine, error)
            // Fila, orçamento e recusa por precisão não são defeitos do motor.
            // Um prazo menor do que o motor costuma levar também não.
            val tooShort = error.code == NeuralErrorCode.TIMEOUT && facts.medianNs?.let { limit * 1_000_000 < it * 10 } == true
            val fault = started && error.code in ENGINE_FAULTS && !tooShort
            registry.failure(facts.engine, error, countsForBreaker = fault && !basic)
            if (error.code in REQUEST_FAULTS) break
            if (error.code == NeuralErrorCode.MEMORY_EXHAUSTED) trim()
        }
        val error = last ?: NeuralError(NeuralErrorCode.NO_BACKEND, route.rejected.joinToString("; ") { "${it.engine}: ${it.reason}" }.take(200))
        return NeuralResult.Failure(error, execution.report())
    }

    /** Roda em uma thread do agendador, com a sessão reservada para este pedido. */
    private fun infer(facts: EngineFacts, model: LoadedModel, inputs: List<Tensor>, threads: Int, token: CancelToken): Produced {
        val lease = sessions.acquire(model, registry.backend(facts.engine), SessionOptions(threads), token)
        var healthy = false
        try {
            token.onCancel { lease.session.cancel() }
            if (facts.backend != Backend.CPU_BASIC && registry.calibration(facts.engine, model.manifest.sha256) == null) {
                val precision = PrecisionValidator.evaluate(model, lease.session, config.firstUseCases)
                registry.record(Calibration(facts.engine, model.manifest.id, model.manifest.sha256, environment, precision))
                if (!precision.accepted) throw NeuralException(NeuralErrorCode.PRECISION_REJECTED, precision.reason)
            }
            token.throwIfCancelled()
            val outputs = model.graph.outputSpecs.map(::directTensor)
            val start = clock.monotonicNs()
            lease.session.run(inputs, outputs)
            val ns = clock.monotonicNs() - start
            token.throwIfCancelled()
            healthy = true
            return Produced(outputs, lease.session.placement, ns, lease.reused)
        } finally {
            token.onCancel(null)
            lease.release(healthy)
        }
    }

    private suspend fun load(manifest: ModelManifest, priority: WorkPriority, deadline: Long): LoadedModel {
        loader.cached(manifest)?.let { return it }
        val leftMs = (deadline - clock.monotonicNs()) / 1_000_000
        if (leftMs <= 0) throw NeuralException(NeuralErrorCode.TIMEOUT, "prazo do pedido esgotado")
        return scheduler.submit(priority, leftMs) { loader.load(manifest) }
    }

    private fun admit(manifest: ModelManifest, priority: WorkPriority, heavy: Boolean) =
        platform.host.admit(WorkRequest("neural:${manifest.id}", priority, manifest.memoryMb, heavy))

    /**
     * Valida e mede, neste aparelho, cada motor disponível para o modelo. É o único caminho que ativa um acelerador e só
     * deve ser chamado com autorização do usuário, porque toca em drivers. Uma falha reprova o motor, não a chamada.
     */
    public suspend fun calibrate(modelId: String): List<Calibration> {
        if (state.value == NeuralState.CLOSED) return emptyList()
        val manifest = loader.manifests().firstOrNull { it.id == modelId } ?: return emptyList()
        val budget = budget()
        val done = mutableListOf<Calibration>()
        val ticket = admit(manifest, WorkPriority.USER_VISIBLE, heavy = budget.backends.any { it.accelerator }) as? Admission.Granted ?: return emptyList()
        try {
            val model = try {
                load(manifest, WorkPriority.USER_VISIBLE, clock.monotonicNs() + budget.timeoutMs * 1_000_000)
            } catch (e: NeuralException) {
                return emptyList()
            }
            for (facts in registry.facts(manifest, model.graph)) {
                if (facts.unavailable != null || facts.unsupported.isNotEmpty()) continue
                if (facts.backend != Backend.CPU_BASIC && facts.backend !in budget.backends) continue
                val calibration = try {
                    scheduler.submit(WorkPriority.USER_VISIBLE, budget.timeoutMs) { token -> calibrate(facts, model, budget.threads, token) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val error = classify(e)
                    registry.failure(facts.engine, error, countsForBreaker = false)
                    if (error.code in REQUEST_FAULTS) continue
                    Calibration(facts.engine, manifest.id, manifest.sha256, environment, PrecisionValidator.failed("${error.code.code}: ${error.cause}"))
                }
                registry.record(calibration)
                done += calibration
            }
        } finally {
            ticket.close()
        }
        return done
    }

    private fun calibrate(facts: EngineFacts, model: LoadedModel, threads: Int, token: CancelToken): Calibration {
        val lease = sessions.acquire(model, registry.backend(facts.engine), SessionOptions(threads), token)
        var healthy = false
        try {
            token.onCancel { lease.session.cancel() }
            val precision = PrecisionValidator.evaluate(model, lease.session)
            var median: Long? = null
            if (precision.accepted) {
                val inputs = model.graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, model.references.first().inputs[i]) }
                val outputs = model.graph.outputSpecs.map(::directTensor)
                median = BoundedBenchmark(CALIBRATION, clock, warmup = 10, iterations = 30, budgetMs = 1_000)
                    .measure(facts.engine) { token.throwIfCancelled(); lease.session.run(inputs, outputs) }.medianNs
            }
            healthy = true
            return Calibration(facts.engine, model.manifest.id, model.manifest.sha256, environment, precision, median)
        } finally {
            token.onCancel(null)
            lease.release(healthy)
        }
    }

    /** Descarrega o modelo; uma execução em curso termina normalmente. */
    public fun unload(modelId: String): Unit = sessions.unload(modelId)

    /** Pressão de memória: devolve sessões ociosas e buffers reservados. */
    public fun trim() { sessions.trim(); tensors.trim() }

    /** Avisa que a política do POCO Engine mudou; os limites novos valem para os próximos trabalhos. */
    public fun refresh(): Unit = scheduler.refresh()

    public fun diagnostics(): NeuralDiagnosticReport = log.read { recent, counts, effective ->
        NeuralDiagnosticReport(
            engineVersion = NeuralInfo.VERSION, environment = environment, hardware = platform.hardware(), budget = budget(),
            backends = registry.status(), scheduler = scheduler.stats, sessions = sessions.stats,
            models = runCatching { loader.manifests().associate { it.id to it.version } }.getOrDefault(emptyMap()), loadedModels = loader.loadedIds,
            executions = counts[0], failures = counts[1], recoveries = counts[2], effective = effective, unproven = counts[3],
            residentMemoryKb = memoryProbe.residentKb(), recent = recent,
        )
    }

    public fun clearDiagnostics(): Unit = log.clear()

    /** Cancela o que estiver em curso e fecha tudo. Chamar de novo é inofensivo. */
    override fun close() {
        _state.value = NeuralState.CLOSED
        scheduler.close()
        sessions.close()
        tensors.trim()
    }

    private companion object {
        val ENGINE_FAULTS = setOf(NeuralErrorCode.BACKEND_FAILED, NeuralErrorCode.TIMEOUT, NeuralErrorCode.MEMORY_EXHAUSTED, NeuralErrorCode.BACKEND_UNAVAILABLE)
        val REQUEST_FAULTS = setOf(NeuralErrorCode.QUEUE_FULL, NeuralErrorCode.ENGINE_CLOSED, NeuralErrorCode.MODEL_OVER_BUDGET, NeuralErrorCode.INPUT_INVALID)
        val CALIBRATION = MeasurementContext(MeasurementEnvironment.UNKNOWN, "", "", NeuralInfo.VERSION)

        fun fromFloats(specs: List<TensorSpec>, given: List<Tensor>): List<Tensor> {
            // Contagem e dimensões são conferidas antes de converter; o tipo é justamente o que muda.
            checkTensors(specs.map { it.copy(type = ElementType.FLOAT32, quantization = null) }, given)
            return specs.mapIndexed { i, spec -> if (spec.type == ElementType.FLOAT32) given[i] else directTensor(spec).apply { writeFloats(given[i].toFloats()) } }
        }

        fun asFloats(tensor: Tensor): Tensor = if (tensor.spec.type == ElementType.FLOAT32) tensor
        else directTensor(tensor.spec.copy(type = ElementType.FLOAT32, quantization = null)).apply { writeFloats(tensor.toFloats()) }

        fun classify(e: Throwable): NeuralError = when (e) {
            is NeuralException -> e.error
            is OutOfMemoryError -> neuralError(NeuralErrorCode.MEMORY_EXHAUSTED, e)
            is LinkageError -> neuralError(NeuralErrorCode.BACKEND_UNAVAILABLE, e)
            else -> neuralError(NeuralErrorCode.BACKEND_FAILED, e)
        }
    }
}
