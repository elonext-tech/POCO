package com.elonext.poco.battery

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Rejection
import com.elonext.poco.core.runtime.Selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * O hospedeiro dos pilares anteriores visto com os limites da bateria. A contagem de vagas continua única, no POCO Engine.
 * Ordem de encaixe: `battery.guard(thermal.guard(memory.guard(engine)))`. Comandos rápidos (críticos, leves) passam direto.
 */
public class BatteryHost internal constructor(
    private val host: NeuralEngineHost,
    private val controller: BatteryController,
    scope: CoroutineScope,
) : NeuralEngineHost, AgentOrchestratorHost {
    private val lock = Any()
    /** Vagas presas pela sondagem em curso; usado só dentro de [lock]. */
    private val probes = ArrayList<Admission.Granted>()
    private val _policy = MutableStateFlow(adjusted())
    override val policy: StateFlow<ResourcePolicy> = _policy.asStateFlow()
    override val capabilities: StateFlow<CapabilitySnapshot> get() = host.capabilities

    init { scope.launch { host.policy.collect { refresh() } } }

    internal fun covers(other: NeuralEngineHost) = host === other || other === this

    /** Sem trava, porque um coletor pode rodar aqui dentro: repete até publicar o que vale agora. */
    internal fun refresh() {
        do { val now = adjusted(); _policy.value = now } while (adjusted() != now)
    }

    /** Tira o que a bateria suspendeu e, havendo energia medida neste aparelho, põe na frente o motor permitido mais econômico. */
    override fun select(operation: Operation): Selection {
        val selection = host.select(operation)
        val allowed = adjusted().backendPreference
        val (kept, removed) = selection.order.partition { it in allowed || it !in host.policy.value.backendPreference }
        val order = controller.accelerators.order(operation.id, kept)
        if (removed.isEmpty() && order == selection.order) return selection
        val notes = listOfNotNull(LOW.takeIf { removed.isNotEmpty() }, "ordem pela energia medida".takeIf { order != kept })
        return selection.copy(order = order, rejected = selection.rejected + removed.map { Rejection(it, LOW) }, reason = (listOf(selection.reason) + notes).joinToString("; "))
    }

    override fun admit(request: WorkRequest): Admission {
        if (request.priority == WorkPriority.CRITICAL && !request.heavy) {
            val quick = host.admit(request)
            // Uma sondagem em andamento pode ocupar as vagas por um instante: a recusa só vale sem nenhuma.
            if (quick is Admission.Granted) return quick
            return synchronized(lock) { probes.removeLastOrNull()?.close(); host.admit(request) }
        }
        controller.freshen()
        return synchronized(lock) {
            val base = host.policy.value
            val limited = adjusted()
            when {
                request.priority !in limited.allowedPriorities && request.priority in base.allowedPriorities ->
                    return Admission.Refused("Prioridade ${request.priority} suspensa para poupar bateria")
                request.heavy && limited.maxHeavyOperations == 0 && base.maxHeavyOperations > 0 -> return Admission.Refused("Trabalho pesado suspenso para poupar bateria")
                request.memoryMb > limited.memoryBudgetMb && request.memoryMb <= base.memoryBudgetMb -> return Admission.Refused("Memória reduzida para poupar bateria")
            }
            val granted = when (val admission = host.admit(request)) {
                is Admission.Refused -> return admission
                is Admission.Granted -> admission
            }
            if (within(request, base, limited)) granted else { granted.close(); Admission.Refused("Vagas restantes reservadas a comandos rápidos ou suspensas para poupar bateria") }
        }
    }

    /**
     * O que a bateria retirou precisa continuar livre depois desta admissão, e uma vaga fica para comandos rápidos quando há mais
     * de uma. A sondagem pega as vagas e as devolve na hora. No Smart RAM a memória sondada segue prometida por alguns segundos;
     * é a mesma que a bateria retirou do orçamento dele, então não falta para quem cabe no limite.
     */
    private fun within(request: WorkRequest, base: ResourcePolicy, limited: ResourcePolicy): Boolean {
        val reserve = if (base.maxConcurrency > 1) 1 else 0
        val memoryMb = base.memoryBudgetMb - limited.memoryBudgetMb
        val slots = maxOf(base.maxConcurrency - limited.maxConcurrency, reserve)
        val heavy = if (request.heavy) base.maxHeavyOperations - limited.maxHeavyOperations else 0
        try {
            return List(maxOf(slots, heavy)) { WorkRequest("battery-probe", WorkPriority.CRITICAL, if (it == 0) memoryMb else 0, heavy = it < heavy) }
                .all { probe -> (host.admit(probe) as? Admission.Granted)?.let(probes::add) == true }
        } finally {
            probes.forEach { it.close() }
            probes.clear()
        }
    }

    private fun adjusted(): ResourcePolicy = controller.restrict(host.policy.value)

    private companion object { const val LOW = "suspenso para poupar bateria" }
}
