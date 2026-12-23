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
import com.elonext.poco.neural.backend.withoutText
import com.elonext.poco.neural.benchmark.MemoryProbe
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.NeuralMeasurement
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
import com.elonext.poco.neural.scheduling.RuntimePreparer
import com.elonext.poco.neural.session.SessionManager
import com.elonext.poco.neural.store.ModelLoader
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.tensor.TensorManager
import com.elonext.poco.neural.tensor.toFloats
import com.elonext.poco.neural.tensor.writeFloats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
    private val loader = ModelLoader(models, clock)
    private val sessions = SessionManager({ budget().memoryMb }, config.sessionIdleMs, clock, loader::keep, loader::forget)
    private val scheduler = InferenceScheduler(
        config.maxConcurrency, config.queueCapacity, { budget().concurrency }, config.cancelGraceMs, idle = ::releaseIdle,
    )
    private val preparer = RuntimePreparer(clock)
    private val log = ExecutionLog(config.historySize)
    private val _state = MutableStateFlow(NeuralState.READY)

    public val state: StateFlow<NeuralState> = _state.asStateFlow()

    public fun budget(): NeuralBudget =
        ResourceBudget.derive(platform.host.policy.value, platform.hardware(), platform.state(), platform.memory(), config.controls)

    private fun releaseIdle(): Long? {
        val session = sessions.releaseIdle()
        val model = loader.forgetIdle(sessions.modelIds, config.sessionIdleMs)
        return if (session == null) model else minOf(session, model ?: session)
    }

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

    /** Uma vaga do POCO Engine. Só é devolvida quando o pedido a largou e o trabalho feito nela parou de fato. */
    private class Seat(private val ticket: Admission.Granted, val heavy: Boolean) {
        private var owned = true
        private var jobs = 0

        val working: Boolean @Synchronized get() = jobs > 0

        /** Largada antes de o trabalho começar, a vaga já não cobre ninguém: o trabalho não roda. */
        fun <T> work(block: () -> T): T {
            synchronized(this) { if (!owned) throw CancellationException("vaga devolvida"); jobs++ }
            try { return block() } finally { change { jobs-- } }
        }

        fun leave() = change { owned = false }

        private fun change(step: () -> Unit) {
            val over = synchronized(this) { step(); !owned && jobs == 0 }
            // Fechar a vaga duas vezes é inofensivo.
            if (over) ticket.close()
        }
    }

    /** A vaga vigente de um pedido, trocada quando o próximo motor exige outro tipo ou o anterior não largou a sua. */
    private inner class Seats(private val manifest: ModelManifest, private val priority: WorkPriority, private val deadline: Long) {
        private var seat: Seat? = null
        private var lent = false
        val current: Seat get() = checkNotNull(seat)

        /** Devolve o motivo da recusa, ou null quando há vaga. Quem cedeu a sua espera outra só até [untilNs], para sobrar tempo ao próximo motor. */
        suspend fun take(heavy: Boolean, untilNs: Long = deadline): String? {
            var stuck: Seat? = null
            seat?.let {
                if (!it.working && (it.heavy || !heavy)) return null
                if (it.working) stuck = it
                leave()
            }
            while (true) {
                // Lido antes da tentativa: se parou, a vaga já voltou e a recusa é definitiva.
                val waiting = clock.monotonicNs().let { it < deadline && (stuck?.working == true || lent && it < untilNs) }
                when (val admission = admit(manifest, priority, heavy)) {
                    is Admission.Granted -> { seat = Seat(admission, heavy); lent = false; return null }
                    is Admission.Refused -> if (!waiting) return admission.reason
                }
                delay(STOP_POLL_MS)
            }
        }

        /** Cede a vaga enquanto a biblioteca carrega. Já admitido, o pedido volta a esperar por uma em vez de ser recusado. */
        fun lend() { if (seat != null) { leave(); lent = true } }

        fun leave() { seat?.leave(); seat = null }
    }

    private class Produced(val outputs: List<Tensor>, val placement: Placement, val ns: Long, val reused: Boolean)

    public suspend fun run(request: InferenceRequest): NeuralResult {
        var execution: Execution? = null
        val result = try {
            if (state.value == NeuralState.CLOSED) throw NeuralException(NeuralErrorCode.ENGINE_CLOSED, "")
            val budget = budget()
            // O catálogo pode estar em disco e exigir conferência de assinatura; quem chama pode ser a thread principal.
            val (manifest, why) = withContext(Dispatchers.IO) { choose(request, budget) }
            execute(request, budget, Execution(manifest, why).also { execution = it })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NeuralResult.Failure(classify(e), execution?.report())
        } catch (e: LinkageError) {
            NeuralResult.Failure(classify(e), execution?.report())
        } catch (e: OutOfMemoryError) {
            trim()
            NeuralResult.Failure(neuralError(NeuralErrorCode.MEMORY_EXHAUSTED, e), execution?.report())
        }
        val (report, error) = when (result) {
            is NeuralResult.Success -> result.report to null
            is NeuralResult.Failure -> result.report to result.error
        }
        // O histórico guarda códigos e tipos de falha, nunca o texto delas.
        log.add(ExecutionRecord(clock.wallMs(), report?.let { r -> r.copy(attempts = r.attempts.map { it.copy(error = it.error?.withoutText()) }) }, error?.withoutText()))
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
        val deadline = execution.startNs + minOf(request.timeoutMs ?: budget.timeoutMs, budget.timeoutMs) * 1_000_000
        val seats = Seats(manifest, request.priority, deadline)
        try {
            var refused = seats.take(heavy = accelerated)
            if (accelerated && refused != null) {
                // Sem vaga para trabalho custoso ainda pode haver para a CPU.
                budget = budget.copy(backends = budget.backends.filter { !it.accelerator })
                refused = seats.take(heavy = false)
            }
            if (refused != null) throw NeuralException(NeuralErrorCode.ADMISSION_REFUSED, refused)
            val model = load(manifest, request.priority, deadline, seats.current)
            // Pela tarefa, quem chama não sabe qual variante será usada: fala em FLOAT32 e o engine converte.
            val converts = request.task != null && request.inputs.any { it.spec.type == ElementType.FLOAT32 } &&
                request.inputs.map { it.spec.type } != model.graph.inputSpecs.map { it.type }
            tensors.check(if (converts) model.graph.inputSpecs.map(::floatSpec) else model.graph.inputSpecs, request.inputs)
            val route = Router.order(registry.facts(manifest, model.graph), budget, platform.state())
            execution.skipped = route.rejected.map { Attempt(it.backend, it.engine, NeuralError(it.code, it.reason)) }
            return attempts(request, converts, budget, execution, model, route, deadline, seats)
        } finally {
            seats.leave()
        }
    }

    private suspend fun attempts(
        request: InferenceRequest, converts: Boolean, budget: NeuralBudget, execution: Execution, model: LoadedModel, route: Route, deadline: Long, seats: Seats,
    ): NeuralResult {
        var last: NeuralError? = null
        for ((index, facts) in route.order.withIndex()) {
            // Um motor travado não pode consumir o prazo inteiro enquanto houver outro para tentar.
            fun share() = ((deadline - clock.monotonicNs()) / 1_000_000).let { if (index < route.order.lastIndex && it > 0) (it / 2).coerceAtLeast(1) else it }
            val untilNs = clock.monotonicNs() + share() * 1_000_000
            val refused = seats.take(facts.backend.accelerator, untilNs)
            if (refused != null) {
                val error = NeuralError(NeuralErrorCode.ADMISSION_REFUSED, refused)
                execution.attempts += Attempt(facts.backend, facts.engine, error)
                last = last ?: error
                continue
            }
            if (share() <= 0) { last = NeuralError(NeuralErrorCode.TIMEOUT, "prazo do pedido esgotado"); break }
            val basic = facts.backend == Backend.CPU_BASIC
            val breaker = registry.breaker(facts.engine)
            if (!basic && !breaker.tryAcquire()) {
                execution.attempts += Attempt(facts.backend, facts.engine, NeuralError(NeuralErrorCode.BACKEND_SUSPENDED, "aguardando nova tentativa"))
                continue
            }
            if (!basic && !preparer.isReady(facts.engine)) {
                seats.lend()
                val (unprepared, again) = try {
                    val outcome = prepare(facts.engine, share())
                    outcome to if (outcome == null) seats.take(facts.backend.accelerator, untilNs) else null
                } catch (e: CancellationException) { breaker.release(); throw e }
                val error = unprepared?.error ?: again?.let { NeuralError(NeuralErrorCode.ADMISSION_REFUSED, it) }
                if (error != null) {
                    last = error
                    execution.attempts += Attempt(facts.backend, facts.engine, error)
                    // Carregar devagar não é defeito do motor; não conseguir carregar é, uma vez por carregamento.
                    if (unprepared?.defect == true) registry.failure(facts.engine, error, countsForBreaker = true) else breaker.release()
                    if (error.code == NeuralErrorCode.MEMORY_EXHAUSTED) trim()
                    continue
                }
            }
            val limit = share()
            if (limit <= 0) { breaker.release(); last = NeuralError(NeuralErrorCode.TIMEOUT, "prazo do pedido esgotado"); break }
            // Contado antes da fila, como o prazo do agendador: quem esperou não ganha tempo extra.
            val endNs = clock.monotonicNs() + limit * 1_000_000
            var started = false
            val seat = seats.current
            val error = try {
                val made = scheduler.submit(request.priority, limit) { token -> seat.work { started = true; infer(facts, model, request.inputs, converts, options(budget, endNs, token), token, endNs) } }
                registry.success(facts.engine, model.manifest, model.graph.operatorCodes, made.ns)
                execution.attempts += Attempt(facts.backend, facts.engine, null)
                val report = execution.report(made.placement, made.ns, made.reused)
                // A referência nunca é desativada, mas quem recebe o resultado precisa saber que ela foi mal na validação.
                val doubtful = basic && facts.accepted == false
                return NeuralResult.Success(made.outputs, if (doubtful) report.copy(routing = "${report.routing}; $REFERENCE_WARNING") else report)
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
    private fun infer(facts: EngineFacts, model: LoadedModel, given: List<Tensor>, converts: Boolean, options: SessionOptions, token: CancelToken, limitNs: Long): Produced {
        val lease = sessions.acquire(model, registry.backend(facts.engine), options, token)
        var healthy = false
        // Emprestados só nesta thread: um trabalho preso nunca devolve à reserva um buffer que ainda usa.
        val borrowed = mutableListOf<Tensor>()
        fun borrow(spec: TensorSpec) = tensors.acquire(spec).also { borrowed += it }
        try {
            token.onCancel(lease::cancel)
            if (facts.backend != Backend.CPU_BASIC && registry.calibration(facts.engine, model.manifest.sha256) == null) {
                val precision = PrecisionValidator.evaluate(model, lease.session, config.firstUseCases, token::throwIfCancelled)
                registry.record(Calibration(facts.engine, model.manifest.id, model.manifest.sha256, environment, precision))
                if (!precision.accepted) throw NeuralException(NeuralErrorCode.PRECISION_REJECTED, precision.reason)
            }
            token.throwIfCancelled()
            val inputs = if (!converts) given else model.graph.inputSpecs.mapIndexed { i, spec ->
                if (spec.type == ElementType.FLOAT32) given[i] else borrow(spec).apply { writeFloats(given[i].toFloats()) }
            }
            val outputs = model.graph.outputSpecs.map { if (converts && it.type != ElementType.FLOAT32) borrow(it) else directTensor(it) }
            val start = clock.monotonicNs()
            lease.session.run(inputs, outputs)
            val ns = clock.monotonicNs() - start
            token.throwIfCancelled()
            val results = if (converts) outputs.map(::asFloats) else outputs
            // O resultado já existe: a prova só pode usar metade do tempo que sobrou.
            if (!lease.session.placement.proven) {
                val end = clock.monotonicNs().let { it + (limitNs - it) / 2 }
                try {
                    lease.session.prove { token.cancelled || clock.monotonicNs() >= end }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Sem prova o resultado continua certo; o relatório declara que ela falta.
                }
            }
            healthy = true
            return Produced(results, lease.session.placement, ns, lease.reused)
        } finally {
            borrowed.forEach(tensors::release)
            token.onCancel(null)
            // Um cancelamento já pedido pode ainda chegar à sessão; ela não volta para outro pedido.
            lease.release(healthy && !token.cancelled)
        }
    }

    private suspend fun load(manifest: ModelManifest, priority: WorkPriority, deadline: Long, seat: Seat): LoadedModel {
        loader.cached(manifest)?.let { return it }
        val leftMs = (deadline - clock.monotonicNs()) / 1_000_000
        if (leftMs <= 0) throw NeuralException(NeuralErrorCode.TIMEOUT, "prazo do pedido esgotado")
        return scheduler.submit(priority, leftMs) { seat.work { loader.load(manifest) } }
    }

    /** [defect] só na primeira notícia de um carregamento que falhou, por mais pedidos que esperassem por ele. */
    private class Unprepared(val error: NeuralError, val defect: Boolean)

    /** Carrega a biblioteca do motor. Quem chama não pode estar com a vaga. null quando ela está pronta. */
    private suspend fun prepare(engine: String, waitMs: Long): Unprepared? {
        val backend = registry.backend(engine)
        // A referência não tem biblioteca e nunca pode esperar pela de outro motor.
        if (backend.backend == Backend.CPU_BASIC) return null
        return when (val outcome = preparer.prepare(engine, waitMs, backend::prepare)) {
            RuntimePreparer.Outcome.Ready -> null
            RuntimePreparer.Outcome.Loading ->
                Unprepared(if (state.value == NeuralState.CLOSED) NeuralError(NeuralErrorCode.ENGINE_CLOSED, "") else NeuralError(NeuralErrorCode.TIMEOUT, "biblioteca do motor ainda carregando"), false)
            is RuntimePreparer.Outcome.Failed -> Unprepared(classify(outcome.cause), outcome.firstNotice())
        }
    }

    /** A busca da prova na abertura usa no máximo um quarto do que falta até [endNs] e para no cancelamento. */
    private fun options(budget: NeuralBudget, endNs: Long, token: CancelToken): SessionOptions {
        val end = clock.monotonicNs().let { it + (endNs - it) / PROOF_SHARE }
        return SessionOptions(budget.threads) { token.cancelled || clock.monotonicNs() >= end }
    }

    private fun admit(manifest: ModelManifest, priority: WorkPriority, heavy: Boolean) =
        platform.host.admit(WorkRequest("neural:${manifest.id}", priority, manifest.memoryMb, heavy))

    /**
     * Valida e mede, neste aparelho, cada motor disponível para o modelo. É o único caminho que ativa um acelerador e só
     * deve ser chamado com autorização do usuário, porque toca em drivers. Uma falha reprova o motor, não a chamada.
     */
    public suspend fun calibrate(modelId: String): List<Calibration> {
        if (state.value == NeuralState.CLOSED) return emptyList()
        val manifest = find(modelId) ?: return emptyList()
        val budget = budget()
        val done = mutableListOf<Calibration>()
        // Antes de ocupar a vaga e uma só vez; a falha é tratada adiante, no motor a que pertence.
        val unprepared = registry.facts(manifest, null).filter { it.unavailable == null && it.backend in budget.backends }
            .mapNotNull { facts -> prepare(facts.engine, PREPARE_MS)?.let { facts.engine to it.error } }.toMap()
        val seats = Seats(manifest, WorkPriority.USER_VISIBLE, clock.monotonicNs() + budget.timeoutMs * 1_000_000)
        try {
            // Sem vaga custosa os aceleradores ficam para depois, mas a CPU ainda pode ser validada.
            val heavy = budget.backends.any { it.accelerator }
            if (seats.take(heavy) != null && (!heavy || seats.take(false) != null)) return emptyList()
            val model = try {
                load(manifest, WorkPriority.USER_VISIBLE, clock.monotonicNs() + budget.timeoutMs * 1_000_000, seats.current)
            } catch (e: NeuralException) {
                return emptyList()
            }
            for (facts in registry.facts(manifest, model.graph)) {
                if (facts.unavailable != null || facts.unsupported.isNotEmpty()) continue
                if (facts.backend != Backend.CPU_BASIC && facts.backend !in budget.backends) continue
                unprepared[facts.engine]?.let { registry.failure(facts.engine, it, countsForBreaker = false) }
                if (facts.engine in unprepared) continue
                // Um motor que não parou no prazo mantém a vaga dele; o próximo precisa de outra.
                if (seats.take(facts.backend.accelerator) != null) continue
                val seat = seats.current
                val endNs = clock.monotonicNs() + budget.timeoutMs * 1_000_000
                val calibration = try {
                    scheduler.submit(WorkPriority.USER_VISIBLE, budget.timeoutMs) { token -> seat.work { calibrate(facts, model, options(budget, endNs, token), token) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val error = classify(e)
                    registry.failure(facts.engine, error, countsForBreaker = false)
                    // Prazo, fila, memória e encerramento não dizem nada sobre a precisão; a referência só é reprovada por medição.
                    if (error.code !in ENGINE_DEFECTS || facts.backend == Backend.CPU_BASIC) continue
                    Calibration(facts.engine, manifest.id, manifest.sha256, environment, PrecisionValidator.failed("${error.code.code} ${error.type}".trim()))
                }
                registry.record(calibration)
                done += calibration
            }
        } finally {
            seats.leave()
        }
        return done
    }

    private suspend fun find(modelId: String) = withContext(Dispatchers.IO) { loader.manifests().firstOrNull { it.id == modelId } }

    /**
     * Mede um motor sob a admissão do POCO Engine e guarda o consumo, quando o aparelho o informa. Lança [NeuralException]
     * se não puder medir. Como [calibrate], pode tocar em drivers.
     */
    public suspend fun measure(modelId: String, engine: String, benchmark: NeuralBenchmark): NeuralMeasurement {
        if (state.value == NeuralState.CLOSED) throw NeuralException(NeuralErrorCode.ENGINE_CLOSED, "")
        val manifest = find(modelId) ?: throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "")
        val budget = budget()
        if (registry.find(engine) != null) prepare(engine, PREPARE_MS)?.let { throw NeuralException(it.error.code, it.error.cause) }
        val deadline = clock.monotonicNs() + benchmark.limitMs * 1_000_000
        val seats = Seats(manifest, WorkPriority.USER_VISIBLE, deadline)
        try {
            val backend = registry.find(engine) ?: throw NeuralException(NeuralErrorCode.BACKEND_UNAVAILABLE, "motor não registrado")
            seats.take(backend.backend.accelerator)?.let { throw NeuralException(NeuralErrorCode.ADMISSION_REFUSED, it) }
            val seat = seats.current
            val model = load(manifest, WorkPriority.USER_VISIBLE, deadline, seat)
            val result = scheduler.submit(WorkPriority.USER_VISIBLE, benchmark.limitMs) { token ->
                seat.work { benchmark.measure(model, backend, SessionOptions(budget.threads) { token.cancelled }, token::throwIfCancelled) }
            }
            result.energyMwhPer1000?.let { registry.recordEnergy(engine, manifest, it) }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: NeuralException) {
            throw e
        } catch (e: Throwable) {
            throw NeuralException(classify(e), e)
        } finally {
            seats.leave()
        }
    }

    private fun calibrate(facts: EngineFacts, model: LoadedModel, options: SessionOptions, token: CancelToken): Calibration {
        val lease = sessions.acquire(model, registry.backend(facts.engine), options, token)
        var healthy = false
        try {
            token.onCancel(lease::cancel)
            val precision = PrecisionValidator.evaluate(model, lease.session, beforeCase = token::throwIfCancelled)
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
            lease.release(healthy && !token.cancelled)
        }
    }

    /** Descarrega o modelo; uma execução em curso termina normalmente. */
    public fun unload(modelId: String) {
        sessions.unload(modelId)
        if (modelId !in sessions.modelIds) loader.forget(modelId)
    }

    /** Pressão de memória: devolve sessões ociosas, modelos sem sessão e buffers reservados. */
    public fun trim() { sessions.trim(); loader.forgetIdle(sessions.modelIds, 0); tensors.trim() }

    /** Avisa que a política do POCO Engine mudou: os limites novos valem para os próximos trabalhos e as sessões ociosas que não cabem mais são fechadas. */
    public fun refresh(): Unit = scheduler.refresh()

    public fun diagnostics(): NeuralDiagnosticReport = log.read { recent, counts, effective ->
        NeuralDiagnosticReport(
            engineVersion = NeuralInfo.VERSION, environment = environment, hardware = platform.hardware(), budget = budget(),
            backends = registry.status(), scheduler = scheduler.stats, sessions = sessions.stats,
            models = runCatching { loader.manifests().associate { it.id to it.version } }.getOrDefault(emptyMap()), loadedModels = loader.loadedIds,
            executions = counts[0], failures = counts[1], recoveries = counts[2], effective = effective, unproven = counts[3], hybrid = counts[4],
            residentMemoryKb = memoryProbe.residentKb(), recent = recent,
        )
    }

    public fun clearDiagnostics(): Unit = log.clear()

    /** Cancela o que estiver em curso e fecha tudo. Chamar de novo é inofensivo. */
    override fun close() {
        _state.value = NeuralState.CLOSED
        preparer.close()
        scheduler.close()
        sessions.close()
        loader.forgetIdle(emptySet(), 0)
        tensors.trim()
    }

    private companion object {
        val ENGINE_FAULTS = setOf(NeuralErrorCode.BACKEND_FAILED, NeuralErrorCode.TIMEOUT, NeuralErrorCode.MEMORY_EXHAUSTED, NeuralErrorCode.BACKEND_UNAVAILABLE)
        val REQUEST_FAULTS = setOf(NeuralErrorCode.QUEUE_FULL, NeuralErrorCode.ENGINE_CLOSED, NeuralErrorCode.MODEL_OVER_BUDGET, NeuralErrorCode.INPUT_INVALID)
        val ENGINE_DEFECTS = setOf(NeuralErrorCode.BACKEND_FAILED, NeuralErrorCode.BACKEND_UNAVAILABLE, NeuralErrorCode.OPERATOR_UNSUPPORTED)
        const val STOP_POLL_MS = 5L
        const val PROOF_SHARE = 4
        /** Validar e medir podem esperar mais do que um pedido comum pelo carregamento da biblioteca. */
        const val PREPARE_MS = 15_000L
        const val REFERENCE_WARNING = "CPU de referência fora da tolerância na validação deste aparelho"
        val CALIBRATION = MeasurementContext(MeasurementEnvironment.UNKNOWN, "", "", NeuralInfo.VERSION)

        fun floatSpec(spec: TensorSpec) = spec.copy(type = ElementType.FLOAT32, quantization = null)

        fun asFloats(tensor: Tensor): Tensor = if (tensor.spec.type == ElementType.FLOAT32) tensor
        else directTensor(floatSpec(tensor.spec)).apply { writeFloats(tensor.toFloats()) }

        fun classify(e: Throwable): NeuralError = when (e) {
            is NeuralException -> e.error
            is OutOfMemoryError -> neuralError(NeuralErrorCode.MEMORY_EXHAUSTED, e)
            is LinkageError -> neuralError(NeuralErrorCode.BACKEND_UNAVAILABLE, e)
            else -> neuralError(NeuralErrorCode.BACKEND_FAILED, e)
        }
    }
}
