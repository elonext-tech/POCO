package com.elonext.poco.memory

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.neural.NeuralEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * O hospedeiro do pilar 01 visto com os limites de memória. A contagem de vagas continua única, no POCO Engine. Deve ficar
 * por dentro do Thermal Control: `thermal.guard(memory.guard(engine))`. Comandos rápidos (críticos, leves) passam direto.
 */
public class MemoryHost internal constructor(
    private val host: NeuralEngineHost,
    private val controller: MemoryController,
    scope: CoroutineScope,
) : NeuralEngineHost, AgentOrchestratorHost {
    private val lock = Any()
    /** Vagas ocupadas por um instante por [fits]. */
    private val probes = ConcurrentLinkedQueue<Admission.Granted>()
    private val _policy = MutableStateFlow(adjusted())
    override val policy: StateFlow<ResourcePolicy> = _policy.asStateFlow()
    override val capabilities: StateFlow<CapabilitySnapshot> get() = host.capabilities

    init {
        // O teto do pilar 01 mudou: o retrato, os consumidores e quem espera por memória precisam saber.
        scope.launch { host.policy.collect { refresh(); controller.reconsider() } }
    }

    internal fun covers(other: NeuralEngineHost) = host === other || other === this

    /** Sem trava, porque um coletor pode rodar aqui dentro: repete até publicar o que vale agora. */
    internal fun refresh() {
        do { val now = adjusted(); _policy.value = now } while (adjusted() != now)
    }

    override fun select(operation: Operation): Selection = host.select(operation)

    override fun admit(request: WorkRequest): Admission {
        val critical = request.priority == WorkPriority.CRITICAL && !request.heavy
        if (critical && request.memoryMb <= FAST_MB) return quick(request)
        val bytes = request.memoryMb * MemoryController.MB
        val task = if (critical) TaskClass.VOICE else request.priority.task(request.heavy)
        // Conferência no coordenador; a sessão que o Neural Engine abrir passa a contar por NeuralMemory.
        val owner = if (request.id.startsWith(NeuralMemory.PREFIX)) request.id.take(80) else AllocationCoordinator.HOST_WORK
        val lease = when (val grant = controller.admit(MemoryRequest(owner, bytes, task, MemoryKind.NATIVE), hosted = true)) {
            is MemoryGrant.Refused -> return Admission.Refused("Memória: ${grant.detail}")
            is MemoryGrant.Lease -> grant.also { it.close() }
        }
        val admission = synchronized(lock) {
            val base = host.policy.value
            val limited = adjusted()
            when {
                request.priority !in limited.allowedPriorities && request.priority in base.allowedPriorities -> Admission.Refused("Prioridade ${request.priority} suspensa por falta de memória")
                request.heavy && limited.maxHeavyOperations == 0 && base.maxHeavyOperations > 0 -> Admission.Refused("Trabalho pesado suspenso por falta de memória")
                request.memoryMb > limited.memoryBudgetMb -> Admission.Refused("Orçamento de ${limited.memoryBudgetMb} MB reduzido por falta de memória")
                !fits(request, base, limited, spareSlot = !critical && base.maxConcurrency > 1) -> Admission.Refused("Memória ou vagas restantes reservadas ao sistema e a comandos rápidos")
                else -> host.admit(request)
            }
        }
        if (admission is Admission.Refused) { controller.allocations.hostRefused(lease); controller.hosted() }
        return admission
    }

    /** Comando rápido não espera a conferência dos outros: se ela estiver ocupando a vaga, a vaga é dele. */
    private fun quick(request: WorkRequest): Admission {
        var answer = host.admit(request)
        while (answer is Admission.Refused) { (probes.poll() ?: break).close(); answer = host.admit(request) }
        // A sonda pode ter acabado entre a recusa e a consulta acima.
        return if (answer is Admission.Refused) synchronized(lock) { host.admit(request) } else answer
    }

    /** O que a falta de memória retirou precisa continuar livre no POCO Engine depois desta admissão. Sonda e devolve na hora. */
    private fun fits(request: WorkRequest, base: ResourcePolicy, limited: ResourcePolicy, spareSlot: Boolean): Boolean {
        val withheld = base.memoryBudgetMb - limited.memoryBudgetMb
        val heavy = if (request.heavy) base.maxHeavyOperations - limited.maxHeavyOperations else 0
        val wanted = List(maxOf(1, heavy, if (spareSlot) 2 else 1)) {
            WorkRequest("memory-probe", WorkPriority.CRITICAL, if (it == 0) request.memoryMb + withheld else 0, heavy = it < heavy)
        }
        try {
            return wanted.all { probe -> (host.admit(probe) as? Admission.Granted)?.let(probes::add) == true }
        } finally {
            while (true) (probes.poll() ?: break).close()
        }
    }

    private fun adjusted(): ResourcePolicy = host.policy.value.let { controller.restrict(it) }

    private fun WorkPriority.task(heavy: Boolean) = when (this) {
        WorkPriority.CRITICAL -> TaskClass.VOICE
        WorkPriority.USER_VISIBLE -> if (heavy) TaskClass.VISION else TaskClass.CONVERSATION
        WorkPriority.BACKGROUND, WorkPriority.OPPORTUNISTIC -> TaskClass.BACKGROUND
    }

    private companion object { const val FAST_MB = 4 }
}

/**
 * Liga um Neural Engine já criado ao Smart RAM: as sessões que ele mantém entram na conta e são soltas sob pressão. Registre
 * com [MemoryController.register]. Uma sessão em uso nunca é fechada; ela termina e só então é devolvida.
 */
public class NeuralMemory(private val engine: NeuralEngine, private val clock: EngineClock = EngineClock.System) : MemoryConsumer, NamedModels {
    private val lock = Any()
    private var idleMs = Long.MAX_VALUE
    private var activity = -1L
    private var sinceNs = 0L

    /** Modelos abertos, com o mesmo nome que o Neural Engine usa ao pedir a vaga. */
    internal fun openModels(): Set<String> = engine.diagnostics().loadedModels.mapTo(HashSet()) { PREFIX + it }

    override val name: String get() = "neural-engine"
    override val stage: ReleaseStage get() = ReleaseStage.IDLE_MODEL
    override fun heldBytes(): Long = engine.diagnostics().sessions.memoryMb * MemoryController.MB

    override fun release(level: MemoryLevel, bytes: Long): Long {
        val before = heldBytes()
        engine.trim()
        return (before - heldBytes()).coerceAtLeast(0)
    }

    /** O orçamento encolheu: as sessões ociosas que não cabem mais são fechadas. */
    override fun limits(limits: MemoryLimits) {
        synchronized(lock) { idleMs = limits.idleModelMs }
        engine.refresh()
    }

    /** Sem nenhuma execução durante o prazo do perfil, as sessões ociosas são devolvidas. */
    override fun expire() {
        // Um modelo recém-aberto conta como uso, mesmo antes da primeira execução.
        val total = engine.diagnostics().let { it.executions + it.sessions.opened }
        val now = clock.monotonicNs()
        val due = synchronized(lock) {
            if (total != activity) { activity = total; sinceNs = now }
            (now - sinceNs) / 1_000_000 >= idleMs
        }
        if (due) engine.trim()
    }

    override fun recentModelIds(): List<String> = engine.diagnostics().loadedModels.toList()

    internal companion object { const val PREFIX = "neural:" }
}
