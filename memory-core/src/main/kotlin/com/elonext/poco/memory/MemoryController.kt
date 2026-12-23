package com.elonext.poco.memory

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.MemoryReading
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.SmartRam
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.profiling.MemoryAnalyzer
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.PressureReason
import com.elonext.poco.memory.contracts.RamProfile
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.Support
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.contracts.TrimKind
import com.elonext.poco.memory.governor.heavy
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.memory.governor.MemoryBudget
import com.elonext.poco.memory.governor.SystemReserve
import com.elonext.poco.memory.profile.RamProfiles
import com.elonext.poco.memory.recovery.ProcessRecovery
import com.elonext.poco.memory.recovery.RestoredState
import com.elonext.poco.memory.recovery.StateStore
import com.elonext.poco.memory.sensing.PressureClassifier
import com.elonext.poco.memory.sensing.PressureStateMachine
import com.elonext.poco.memory.sensing.ProcessSampler
import com.elonext.poco.memory.sensing.SampleGate
import com.elonext.poco.memory.sensing.SamplingPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

public class MemoryConfig(
    /** Leitura mais nova que isto serve para decidir uma reserva sem consultar o Android de novo. */
    public val freshMs: Long = 1_000,
    /** Tempo de cada etapa da recuperação depois de um nível crítico. */
    public val recoveryStageMs: Long = 20_000,
    /** Quanto tempo um aviso do Android vale sem ser repetido. */
    public val signalLifeMs: Long = 30_000,
    public val processSampleGapMs: Long = 5_000,
    public val maxQueue: Int = 32,
    public val historySize: Int = 100,
) {
    init {
        require(freshMs >= 0 && recoveryStageMs > 0 && signalLifeMs > 0 && processSampleGapMs >= 0) { "Tempo inválido" }
        require(historySize in 1..1_000) { "historySize=$historySize" }
    }
}

/** Retrato imutável. [sequence] só cresce. */
public data class MemorySnapshot(
    val level: MemoryLevel,
    val reasons: List<PressureReason>,
    /** Última leitura confiável; null sem nenhuma. */
    val sample: MemorySample?,
    val reserveBytes: Long,
    val limits: MemoryLimits,
    val mode: ForegroundMode,
    val recoveryPercent: Int,
    val running: Boolean,
    val foreground: Boolean?,
    val capabilities: MemoryCapabilities,
    val sequence: Long,
)

public sealed interface TaskOutcome<out T> {
    public data class Done<T>(val value: T) : TaskOutcome<T>
    public data class Refused(val refusal: MemoryGrant.Refused) : TaskOutcome<Nothing>
    /** A emergência cancelou a tarefa depois de ela começar. */
    public data class Interrupted(val level: MemoryLevel) : TaskOutcome<Nothing>
}

/**
 * Smart RAM. Recebe leituras e avisos, decide o nível e o orçamento e manda soltar o que é descartável. Só restringe: nunca
 * passa do que os pilares 01, 02 e 04 permitiram. Nada é lido antes de [start], e em repouso normal nada fica agendado.
 */
public class MemoryController(
    private val platform: MemoryPlatform,
    profile: RamProfile?,
    private val clock: EngineClock,
    context: CoroutineContext,
    private val config: MemoryConfig = MemoryConfig(),
    store: StateStore? = null,
) : AutoCloseable {
    private class Facts(
        val level: MemoryLevel, val sample: MemorySample?, val reserve: Long, val mode: ForegroundMode, val recovery: Int, val profile: RamProfile,
    )

    private class RunningTask(val job: Job, val request: MemoryRequest) { var started = false; @Volatile var interrupted: MemoryLevel? = null }

    /** Entrega limites um de cada vez e sempre termina no mais novo, sem trava durante a chamada. */
    private class Registered(val consumer: MemoryConsumer) {
        private var next: MemorySnapshot? = null
        private var last = -1L
        private var busy = false

        fun deliver(state: MemorySnapshot, call: (MemoryLimits) -> Unit) {
            synchronized(this) {
                if (state.sequence <= maxOf(last, next?.sequence ?: -1)) return
                next = state
                if (busy) return
                busy = true
            }
            while (true) {
                val now = synchronized(this) { next?.also { next = null; last = it.sequence } ?: run { busy = false; return } }
                try {
                    call(now.limits)
                } catch (e: Throwable) {
                    synchronized(this) { busy = false }
                    throw e
                }
            }
        }
    }

    private val lock = Any()
    private val scope = CoroutineScope(context + SupervisorJob(context[Job]))
    private val gate = SampleGate(clock)
    private val machine = PressureStateMachine(clock)
    private var reserve = SystemReserve(profile ?: RamProfiles.CONSERVATIVE)
    private var reasons = listOf(PressureReason.NO_READING)
    /** Hora do último aviso de cada tipo ainda válido; vale o mais grave. */
    private val trims = EnumMap<TrimKind, Long>(TrimKind::class.java)
    private var foreground: Boolean? = null
    private var stage = STAGES.lastIndex
    private var stageSinceNs = 0L
    private var running = false
    private var closed = false
    private var generation = 0
    private var listener: AutoCloseable? = null
    private var timer: Job? = null
    private var capabilities = MemoryCapabilities(0, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN)
    private val failures = LinkedHashSet<String>()
    private val consumers = ArrayList<Registered>()
    private val tasks = LinkedHashSet<RunningTask>()
    private val hosts = ArrayList<MemoryHost>()
    private val process = ProcessSampler(platform, clock, config.processSampleGapMs)
    private val saving = Any()
    private val saveTurn = AtomicLong()
    @Volatile private var facts = Facts(MemoryLevel.UNKNOWN, null, 0, ForegroundMode.NORMAL, STAGES.last(), profile ?: RamProfiles.CONSERVATIVE)
    @Volatile private var ceilings: List<NeuralEngineHost> = emptyList()
    @Volatile private var temperature: () -> Int = { 100 }
    /** Lido fora das travas, porque [temperature] é código de quem integra. */
    @Volatile private var percentNow = 100
    private val percentTurns = AtomicLong()
    private var percentDone = 0L
    private val pendingWaits = AtomicInteger()
    /** Conferências que ainda faltam depois de uma admissão do Neural Engine: a sessão abre depois dela, sem aviso. */
    private var hostedChecks = 0
    private var profiled = profile != null
    private var suggested = emptyList<String>()

    public val allocations: AllocationCoordinator = AllocationCoordinator({ facts.let { limits(it, it.level, percentNow) } }, clock, config.maxQueue, { facts.sample?.atNs ?: Long.MIN_VALUE }, ::javaFree)
    private val recovery = store?.let { ProcessRecovery(it, clock) }
    public val diagnostics: MemoryDiagnostics = MemoryDiagnostics(config.historySize, clock) { _state.value to allocations.held() }

    private var latest = snapshot(0)
    private val _state = MutableStateFlow(latest)
    public val state: StateFlow<MemorySnapshot> = _state.asStateFlow()

    /** Coordenador único. Antes de decidir, garante uma leitura recente e, se faltar espaço, solta o que está ocioso. */
    public val broker: MemoryBroker = object : MemoryBroker {
        override fun tryReserve(request: MemoryRequest): MemoryGrant = admit(request, hosted = false)

        override suspend fun reserve(request: MemoryRequest, timeoutMs: Long): MemoryGrant {
            val now = admit(request, hosted = false)
            if (now is MemoryGrant.Lease || timeoutMs == 0L) return now
            pendingWaits.incrementAndGet()
            try {
                wake()
                return allocations.reserve(request, timeoutMs)
            } finally {
                pendingWaits.decrementAndGet()
                wake()
            }
        }
    }

    /** Para `BudgetControls(memory = …)` do Neural Engine. */
    public val control: SmartRam = SmartRam { policy, _, state ->
        val own = facts
        val informed = when (state.pressure) {
            MemoryPressure.CRITICAL -> MemoryLevel.CRITICAL
            MemoryPressure.LOW -> MemoryLevel.ELEVATED
            else -> own.level
        }
        val level = if (informed.severity > own.level.severity) informed else own.level
        // O Thermal Control aplica o próprio percentual por fora; aqui ele cortaria duas vezes.
        val limits = limits(own, level, 100)
        val priorities = policy.allowedPriorities.filterTo(LinkedHashSet()) {
            when (it) {
                WorkPriority.CRITICAL -> true
                WorkPriority.USER_VISIBLE -> TaskClass.CONVERSATION in limits.tasks
                WorkPriority.BACKGROUND, WorkPriority.OPPORTUNISTIC -> TaskClass.BACKGROUND in limits.tasks
            }
        }
        val budgetMb = ((limits.budgetBytes - allocations.heldOutsideHost()) / MB).coerceIn(1, policy.memoryBudgetMb.toLong()).toInt()
        val adjusted = policy.copy(memoryBudgetMb = budgetMb, maxHeavyOperations = minOf(policy.maxHeavyOperations, limits.maxHeavy), allowedPriorities = priorities)
        if (adjusted == policy) policy else adjusted.copy(restrictions = (policy.restrictions + "Memória: nível ${label(level)}").distinct())
    }

    /** Limites vigentes. Não lê o Android: usa a última leitura e o teto atual dos outros pilares. */
    public fun limits(): MemoryLimits { percent(); return facts.let { limits(it, it.level, percentNow) } }

    /** Pilar 04: percentual de memória que a temperatura permite, por exemplo `{ thermal.limits().memoryPercent }`. */
    public fun followTemperature(memoryPercent: () -> Int) {
        temperature = memoryPercent
        reconsider()
    }

    /** O teto de outro pilar mudou: refaz os limites sem ler a memória. Ligue às mudanças do Thermal Control. */
    public fun reconsider() {
        evaluate()
        allocations.limitsChanged()
    }

    private fun percent() {
        val turn = percentTurns.incrementAndGet()
        val value = try { temperature().coerceIn(1, 100) } catch (_: Exception) { 1 }
        // Quem consultou antes e demorou não apaga a resposta mais nova.
        synchronized(percentTurns) { if (turn > percentDone) { percentDone = turn; percentNow = value } }
    }

    private fun limits(f: Facts, level: MemoryLevel, percent: Int): MemoryLimits = MemoryBudget.limits(
        f.profile, level, f.sample, f.reserve, allocations.heldBytes, ceilings.minOfOrNull { it.policy.value.memoryBudgetMb * MB }?.let { it * percent / 100 }, f.mode,
        (f.recovery * percent / 100).coerceAtLeast(1),
    )

    internal fun restrict(policy: ResourcePolicy): ResourcePolicy = policy.restrict(control.adjust(policy, UNKNOWN_MEMORY, UNKNOWN_STATE))

    /** Começa a observar. Chamar de novo já em execução não faz nada. Devolve o estado anterior ao reinício, se houver. Lê um arquivo pequeno: chame fora da thread principal. */
    public fun start(): RestoredState? {
        val turn = synchronized(lock) {
            check(!closed) { "Smart RAM encerrado" }
            if (running) return null
            running = true
            ++generation
        }
        val handle = safely("avisos", null) { platform.listen { signal -> if (current(turn)) onSignal(signal) } }
        val keep = synchronized(lock) { (running && turn == generation).also { if (it) listener = handle } }
        if (!keep) { release(handle); return null }
        val restored = recovery?.restore(safely("encerramentos", emptyList()) { platform.exits() })
        restored?.let { synchronized(lock) { suggested = it.suggestedModels } }
        read()
        evaluate()
        // Daqui em diante, um fim sem stop() não pode parecer parada limpa.
        persist(clean = false, now = true)
        return restored
    }

    /** Remove o ouvinte e as esperas. Um nível alto permanece; um nível baixo vira desconhecido, porque ninguém mais o confirma. Grava um arquivo pequeno: chame fora da thread principal. */
    public fun stop() {
        val handle = synchronized(lock) {
            if (!running) return
            running = false
            generation++
            timer?.cancel(); timer = null
            machine.pause()
            trims.clear()
            listener.also { listener = null }
        }
        release(handle)
        evaluate()
        persist(clean = true)
    }

    override fun close() {
        synchronized(lock) { if (closed) return; closed = true }
        stop()
        val pending = synchronized(lock) { generation++; timer?.cancel(); timer = null; hosts.clear(); tasks.toList() }
        ceilings = emptyList()
        pending.forEach { task -> if (task.interrupted == null) task.interrupted = facts.level; task.job.cancel() }
        allocations.close()
        scope.cancel()
        safely("plataforma", Unit) { platform.close() }
    }

    /** Lê a memória agora e reavalia. */
    public fun refresh() { if (synchronized(lock) { running }) { read(); evaluate() } }

    /** Leitura completa do processo, com PSS e RSS. Cara: dentro do intervalo mínimo devolve a anterior. */
    public fun measure(): MemorySample {
        return safely("memória do processo", MemorySample(clock.monotonicNs())) { process.measure() }
    }

    /** O que a pessoa está fazendo, informado pelo aplicativo. Jogo suspende a IA pesada e solta o que está ocioso. */
    public fun mode(mode: ForegroundMode) {
        val entered = synchronized(lock) { (facts.mode != mode).also { if (it) facts = facts.let { f -> Facts(f.level, f.sample, reserve.bytes(f.sample, mode), mode, f.recovery, f.profile) } } }
        if (!entered) return
        evaluate()
        if (mode != ForegroundMode.GAME) return
        val allowed = limits()
        cancel(_state.value.level) { it.task !in allowed.tasks || it.heavy && it.task > TaskClass.VOICE && allowed.maxHeavy == 0 }
        release(ReleaseStage.entries, Long.MAX_VALUE, _state.value.level)
    }

    /** Registra quem guarda memória descartável. Feche para retirar. */
    public fun register(consumer: MemoryConsumer): AutoCloseable {
        val entry = Registered(consumer)
        synchronized(lock) {
            check(!closed) { "Smart RAM encerrado" }
            check(consumers.size < MAX_CONSUMERS) { "Mais de $MAX_CONSUMERS consumidores" }
            consumers += entry
        }
        deliver(entry, synchronized(lock) { latest })
        if (consumer is NeuralMemory) hosted()
        return AutoCloseable { synchronized(lock) { consumers -= entry }; if (consumer is NeuralMemory) hosted() }
    }

    /** Hospedeiro para os pilares 02, 03 e 17. Um por engine: pedir de novo devolve o mesmo. */
    public fun guard(host: NeuralEngineHost): MemoryHost {
        val (guarded, fresh) = synchronized(lock) {
            check(!closed) { "Smart RAM encerrado" }
            hosts.firstOrNull { it.covers(host) }?.let { it to false } ?: run {
                check(hosts.size < MAX_CONSUMERS) { "Hospedeiros demais" }
                ceilings = ceilings + host
                (MemoryHost(host, this, scope).also { hosts += it }) to true
            }
        }
        if (fresh) evaluate()
        return guarded
    }

    /**
     * Roda [block] com a memória reservada. A reserva volta em sucesso, erro e cancelamento, depois que [block] parou de fato.
     * Em emergência, tarefas abaixo de voz são canceladas uma vez.
     */
    public suspend fun <T> run(request: MemoryRequest, timeoutMs: Long, block: suspend (MemoryGrant.Lease) -> T): TaskOutcome<T> {
        var entry: RunningTask? = null
        try {
            return coroutineScope {
                val task = RunningTask(coroutineContext.job, request)
                val accepted = synchronized(lock) { (!closed && (tasks.size < MAX_TASKS || AllocationCoordinator.quick(request))).also { if (it) tasks += task } }
                if (!accepted) return@coroutineScope TaskOutcome.Refused(MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "Tarefas demais em andamento"))
                entry = task
                when (val grant = broker.reserve(request, timeoutMs)) {
                    is MemoryGrant.Refused -> TaskOutcome.Refused(grant)
                    is MemoryGrant.Lease -> grant.use { ensureActive(); task.started = true; TaskOutcome.Done(block(it)) }
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // Um bloco pode responder ao cancelamento com outro erro; a causa continua sendo a emergência.
            val level = entry?.interrupted ?: throw e
            return if (entry.started) TaskOutcome.Interrupted(level)
            else TaskOutcome.Refused(MemoryGrant.Refused(RefusalReason.TASK_SUSPENDED, "${request.task} suspensa no nível $level"))
        } finally {
            entry?.let { synchronized(lock) { tasks -= it } }
        }
    }

    internal fun admit(request: MemoryRequest, hosted: Boolean): MemoryGrant {
        // Comando local não consulta o Android nem espera limpeza.
        val local = AllocationCoordinator.quick(request)
        // As sessões entram na conta antes da leitura, que assim já as enxerga.
        if (!local) { hosted(); percent(); freshen() }
        val first = allocations.reserveNow(request, hosted)
        if (!local && first is MemoryGrant.Lease) { if (hosted) expectSession(); wake() }
        if (local || first !is MemoryGrant.Refused || first.reason !in RECLAIMABLE) return first
        // Limpar só vale a pena quando o pedido pode caber depois.
        if (first.detail == AllocationCoordinator.AHEAD || request.bytes > limits().budgetBytes) return first
        if (release(ReleaseStage.entries, request.bytes, _state.value.level) == 0L) return first
        if (synchronized(lock) { running }) { read(); evaluate() }
        return allocations.reserveNow(request, hosted).also { if (hosted && it is MemoryGrant.Lease) expectSession(); wake() }
    }

    private fun expectSession() = synchronized(lock) { if (consumers.any { it.consumer is NeuralMemory }) hostedChecks = SESSION_CHECKS }

    /** Em repouso nada fica agendado; com memória reservada, a ociosidade dela precisa ser conferida. */
    private fun wake() = synchronized(lock) { if (timer == null) schedule() }

    private fun freshen() {
        val age = facts.sample?.let { clock.monotonicNs() - it.atNs }
        if (synchronized(lock) { running } && (age == null || age !in 0..config.freshMs * 1_000_000)) refresh()
    }

    private fun onSignal(signal: MemorySignal) {
        val released = when (signal) {
            is MemorySignal.Foreground -> { synchronized(lock) { foreground = signal.visible }; emptyList() }
            is MemorySignal.Trim -> {
                synchronized(lock) { trims[signal.kind] = clock.monotonicNs() }
                when (signal.kind) {
                    // Fora da tela, o descartável não faz falta e reduz a chance de o processo ser escolhido.
                    TrimKind.UI_HIDDEN -> listOf(ReleaseStage.CACHE, ReleaseStage.POOL)
                    TrimKind.BACKGROUND, TrimKind.BACKGROUND_PRESSURE -> ReleaseStage.entries
                    else -> emptyList()
                }
            }
        }
        if (released.isNotEmpty()) release(released, Long.MAX_VALUE, _state.value.level)
        read()
        evaluate()
        if (signal is MemorySignal.Trim && signal.kind != TrimKind.RUNNING_MODERATE || signal is MemorySignal.Foreground && !signal.visible) persist(clean = false)
    }

    private fun read() {
        val sample = safely("memória", null) { platform.sample(SampleDepth.QUICK) }
        val found = safely("capacidades", null) { platform.capabilities() }
        synchronized(lock) {
            found?.let { capabilities = it }
            if (!running || sample == null || !gate.accept(sample)) return
            if (!profiled) {
                profiled = true
                val profile = RamProfiles.of(sample, memoryClass(sample))
                reserve = SystemReserve(profile)
                facts = facts.let { Facts(it.level, sample, it.reserve, it.mode, it.recovery, profile) }
            }
            reserve.observe(sample, allocations.committedBytes())
        }
    }

    /** O heap máximo do processo é a classe de memória que de fato vale para ele. */
    private fun memoryClass(sample: MemorySample) = sample.javaMaxBytes?.let { (it / MB).toInt() }

    /** Única porta de decisão. Código de terceiros roda depois, fora da trava. */
    private fun evaluate() {
        val before: MemoryLevel
        val after: MemorySnapshot
        val limitsMoved: Boolean
        val watching: List<MemoryHost>
        val entries: List<Registered>
        percent()
        synchronized(lock) {
            val now = clock.monotonicNs()
            trims.values.removeAll { now - it !in 0 until config.signalLifeMs * 1_000_000 }
            val trim = trims.keys.maxByOrNull { PressureClassifier.signal(it)?.severity ?: -1 }
            val sample = gate.current()
            val assessment = PressureClassifier.assess(sample, trim, gate.stale(), gate.inconsistent)
            reasons = assessment.reasons
            before = facts.level
            if (running) machine.update(assessment.level)
            val decided = machine.level
            val level = if (running || decided.severity >= MemoryLevel.UNKNOWN.severity) decided else MemoryLevel.UNKNOWN
            advance(level, now)
            facts = Facts(level, sample, reserve.bytes(sample, facts.mode), facts.mode, STAGES[stage], facts.profile)
            after = snapshot(latest.sequence).let { if (it == latest) latest else it.copy(sequence = latest.sequence + 1) }
            limitsMoved = after.limits != latest.limits
            latest = after
            if (before != level) diagnostics.record(before, level, reasons)
            schedule()
            watching = hosts.toList()
            entries = consumers.toList()
        }
        if (after.level == MemoryLevel.CRITICAL && before != MemoryLevel.CRITICAL) emergency(after.level)
        publish(after)
        if (limitsMoved) {
            entries.forEach { deliver(it, after) }
            if (after.level == MemoryLevel.ELEVATED && before.severity < MemoryLevel.ELEVATED.severity) release(listOf(ReleaseStage.CACHE, ReleaseStage.POOL), Long.MAX_VALUE, after.level)
            hosted()
            allocations.limitsChanged()
            watching.forEach { it.refresh() }
        }
    }

    /** Recuperação em etapas: qualquer nível elevado volta ao começo; cada etapa pede tempo sem recaída. */
    private fun advance(level: MemoryLevel, now: Long) {
        when {
            level == MemoryLevel.CRITICAL || stage < STAGES.lastIndex && level.severity >= MemoryLevel.ELEVATED.severity -> { stage = 0; stageSinceNs = now }
            stage < STAGES.lastIndex && now - stageSinceNs >= config.recoveryStageMs * 1_000_000 -> { stage++; stageSinceNs = now }
        }
    }

    /** Os limites novos já estão valendo quando isto roda, então nada pesado entra no meio. Cada passo fica registrado. */
    private fun emergency(level: MemoryLevel) {
        diagnostics.step(EmergencyStep.BLOCK, 0)
        diagnostics.step(EmergencyStep.CANCEL, cancel(level) { it.task > TaskClass.VOICE }.toLong())
        diagnostics.step(EmergencyStep.CACHE, release(listOf(ReleaseStage.CACHE), Long.MAX_VALUE, level))
        diagnostics.step(EmergencyStep.POOL, release(listOf(ReleaseStage.POOL), Long.MAX_VALUE, level))
        diagnostics.step(EmergencyStep.IDLE_MODEL, release(listOf(ReleaseStage.IDLE_MODEL), Long.MAX_VALUE, level))
        diagnostics.step(EmergencyStep.REDUCE, limits().budgetBytes)
        persist(clean = false)
    }

    /** Cada tarefa é cancelada uma vez só; a reserva volta quando ela de fato parar. */
    private fun cancel(level: MemoryLevel, which: (MemoryRequest) -> Boolean): Int {
        val victims = synchronized(lock) { tasks.filter { it.interrupted == null && which(it.request) }.onEach { it.interrupted = level } }
        victims.forEach { it.job.cancel() }
        return victims.size
    }

    private fun release(stages: List<ReleaseStage>, bytes: Long, level: MemoryLevel): Long {
        var left = bytes
        var released = 0L
        for (stage in stages) for (entry in synchronized(lock) { consumers.toList() }) {
            if (entry.consumer.stage != stage || left <= 0) continue
            val freed = safely("consumidor", 0L) { entry.consumer.release(level, left) }.coerceAtLeast(0)
            released += freed
            left -= minOf(freed, left)
        }
        if (released > 0) hosted()
        return released
    }

    /** Atualiza o que o Neural Engine guarda em sessões. Sem ele registrado, nada é contado. */
    internal fun hosted() {
        val engines = synchronized(lock) { consumers.map { it.consumer }.filterIsInstance<NeuralMemory>() }
        allocations.hostedHeld(if (engines.isEmpty()) null else engines.sumOf { safely("Neural Engine", 0L) { it.heldBytes() } }, engines.flatMapTo(HashSet()) { safely("Neural Engine", emptySet()) { it.openModels() } })
    }

    private fun publish(after: MemorySnapshot) {
        while (true) {
            val shown = _state.value
            if (shown.sequence >= after.sequence || _state.compareAndSet(shown, after)) return
        }
    }

    /** Uma única espera, refeita a cada decisão; em repouso normal, nenhuma. */
    private fun schedule() {
        timer?.cancel(); timer = null
        if (closed || !running) return
        val wait = nextWaitMs() ?: return
        val turn = generation
        timer = scope.launch { delay(wait.coerceAtLeast(MIN_WAIT_MS)); if (current(turn)) wakeUp() }
    }

    private fun nextWaitMs(): Long? {
        val now = clock.monotonicNs()
        val recovering = if (stage < STAGES.lastIndex && facts.level.severity < MemoryLevel.ELEVATED.severity) config.recoveryStageMs - (now - stageSinceNs) / 1_000_000 else null
        val signal = trims.filterKeys { PressureClassifier.signal(it) != null }.values.minOrNull()?.let { config.signalLifeMs - (now - it) / 1_000_000 }
        return listOfNotNull(SamplingPlanner.nextMs(facts.level, if (allocations.heldBytes > 0 || pendingWaits.get() > 0 || hostedChecks > 0) 1 else 0, machine.holdRemainingMs()), recovering, signal).minOrNull()
    }

    private fun deliver(entry: Registered, state: MemorySnapshot) = entry.deliver(state) { limits -> safely("consumidor", Unit) { entry.consumer.limits(limits) } }

    private fun expire() {
        synchronized(lock) { consumers.toList() }.forEach { safely("consumidor", Unit) { it.consumer.expire() } }
        hosted()
    }

    private fun wakeUp() {
        synchronized(lock) { if (hostedChecks > 0) hostedChecks-- }
        expire()
        // A reserva que motivou a espera já foi devolvida: volta ao repouso sem ler nada.
        val quiet = synchronized(lock) { (nextWaitMs() == null).also { if (it) timer = null } }
        if (quiet) return
        read()
        evaluate()
        if (pendingWaits.get() > 0) allocations.limitsChanged()
    }

    private fun persist(clean: Boolean, now: Boolean = clean) {
        val keeper = recovery ?: return
        val models = synchronized(lock) { consumers.map { it.consumer } }.filterIsInstance<NamedModels>().flatMap { source -> safely("consumidor", emptyList()) { source.recentModelIds() } }
            .ifEmpty { synchronized(lock) { suggested } }
        val turn = saveTurn.incrementAndGet()
        val level = facts.level
        // Aviso do Android chega na thread principal: o disco fica para depois, e só o pedido mais novo grava.
        val write = { synchronized(saving) { if (turn == saveTurn.get()) safely("estado salvo", Unit) { check(keeper.save(level, models.distinct().take(MAX_SAVED_MODELS), clean)) } } }
        if (now) write() else scope.launch { write() }
    }

    private fun javaFree(): Long? = facts.sample?.let { s -> s.javaMaxBytes?.let { max -> s.javaUsedBytes?.let { used -> (max / 100 * JAVA_LIMIT_PERCENT - used).coerceAtLeast(0) } } }

    private fun current(turn: Int) = synchronized(lock) { running && turn == generation }

    /** O contrato proíbe exceção, mas um serviço de fabricante ou um consumidor pode surpreender: vira falha registrada. */
    private inline fun <T> safely(source: String, absent: T, call: () -> T): T = try {
        call().also { synchronized(lock) { failures -= source } }
    } catch (_: Exception) {
        synchronized(lock) { failures += source }
        absent
    }

    private fun release(handle: AutoCloseable?) { safely("avisos", Unit) { handle?.close() } }

    private fun snapshot(sequence: Long): MemorySnapshot = facts.let { f ->
        val caps = if (failures.isEmpty()) capabilities else capabilities.copy(limitations = capabilities.limitations + failures.map { "Falha em: $it" })
        MemorySnapshot(f.level, reasons, f.sample, f.reserve, limits(f, f.level, percentNow), f.mode, f.recovery, running, foreground, caps, sequence)
    }

    internal companion object {
        const val MB = 1L shl 20
        val UNKNOWN_STATE = SystemState()
        val UNKNOWN_MEMORY = MemoryAnalyzer.analyze(MemoryReading(null, null, null, null, null, null, null, null, null, null))
        val STAGES = listOf(40, 60, 80, 100)
        val RECLAIMABLE = setOf(RefusalReason.OVER_BUDGET, RefusalReason.NO_FREE_MEMORY, RefusalReason.LEVEL)
        const val MAX_CONSUMERS = 64
        const val MAX_TASKS = 64
        const val SESSION_CHECKS = 4
        const val MAX_SAVED_MODELS = 8
        const val JAVA_LIMIT_PERCENT = 90
        /** Impede que um resto de poucos milissegundos vire uma sequência de despertares. */
        const val MIN_WAIT_MS = 250L

        fun label(level: MemoryLevel) = when (level) {
            MemoryLevel.UNKNOWN -> "desconhecido"
            MemoryLevel.NORMAL -> "normal"
            MemoryLevel.MODERATE -> "moderado"
            MemoryLevel.ELEVATED -> "elevado"
            MemoryLevel.CRITICAL -> "crítico"
        }
    }
}

/** Quem conhece modelos por id informa os recentes, para a retomada sugerir (nunca recarregar) depois de um reinício. */
public interface NamedModels { public fun recentModelIds(): List<String> }
