package com.elonext.poco.thermal

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Rejection
import com.elonext.poco.core.runtime.Selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * O mesmo hospedeiro do pilar 01, visto com os limites térmicos. A contagem continua única, no POCO Engine:
 * quem não usa este hospedeiro também é contado, mas pode encontrar as vagas ocupadas durante a sondagem, por microssegundos. Comandos rápidos (prioridade crítica, sem peso) passam direto.
 */
public class ThermalHost internal constructor(
    private val host: NeuralEngineHost,
    private val controller: ThermalController,
    scope: CoroutineScope,
) : NeuralEngineHost, AgentOrchestratorHost {
    private val lock = Any()
    private val _policy = MutableStateFlow(adjusted())
    override val policy: StateFlow<ResourcePolicy> = _policy.asStateFlow()
    override val capabilities: StateFlow<CapabilitySnapshot> get() = host.capabilities

    init { scope.launch { host.policy.collect { refresh() } } }

    internal fun covers(other: NeuralEngineHost) = host === other || other === this

    /** Sem trava, porque um coletor pode rodar aqui dentro: repete até publicar o que vale agora. */
    internal fun refresh() {
        do { val now = adjusted(); _policy.value = now } while (adjusted() != now)
    }

    /** Mantém a ordem do pilar 01 e só tira o que o calor suspendeu. */
    override fun select(operation: Operation): Selection {
        val selection = host.select(operation)
        val allowed = adjusted().backendPreference
        val (kept, removed) = selection.order.partition { it in allowed }
        val result = if (removed.isEmpty()) selection else selection.copy(
            order = kept, rejected = selection.rejected + removed.map { Rejection(it, HOT) }, reason = "${selection.reason}; $HOT",
        )
        result.selected?.let { controller.diagnostics.backend(it) }
        return result
    }

    override fun admit(request: WorkRequest): Admission = synchronized(lock) {
        if (request.priority == WorkPriority.CRITICAL && !request.heavy) return host.admit(request)
        val base = host.policy.value
        val limited = adjusted()
        when {
            request.priority !in limited.allowedPriorities && request.priority in base.allowedPriorities ->
                return Admission.Refused("Prioridade ${request.priority} suspensa por temperatura")
            request.heavy && limited.maxHeavyOperations == 0 && base.maxHeavyOperations > 0 -> return Admission.Refused("Trabalho pesado suspenso por temperatura")
            request.memoryMb > limited.memoryBudgetMb && request.memoryMb <= base.memoryBudgetMb -> return Admission.Refused("Memória reduzida por temperatura")
        }
        val granted = when (val admission = host.admit(request)) {
            is Admission.Refused -> return admission
            is Admission.Granted -> admission
        }
        if (withinHeat(request, base, limited)) granted else { granted.close(); Admission.Refused("Vagas restantes reservadas a comandos rápidos ou suspensas por temperatura") }
    }

    /**
     * O que a temperatura retirou precisa continuar livre no POCO Engine depois desta admissão, e uma vaga fica para
     * comandos rápidos quando há mais de uma. A sondagem pega as vagas e as devolve na hora.
     */
    private fun withinHeat(request: WorkRequest, base: ResourcePolicy, limited: ResourcePolicy): Boolean {
        val reserve = if (base.maxConcurrency > 1) 1 else 0
        val slots = maxOf(base.maxConcurrency - limited.maxConcurrency, reserve)
        val heavy = if (request.heavy) base.maxHeavyOperations - limited.maxHeavyOperations else 0
        val memoryMb = maxOf(base.memoryBudgetMb - limited.memoryBudgetMb, reserve)
        val probes = List(maxOf(slots, heavy, if (memoryMb > 0 && base.maxConcurrency > 1) 1 else 0)) {
            WorkRequest("thermal-probe", WorkPriority.CRITICAL, if (it == 0) memoryMb else 0, heavy = it < heavy)
        }
        val taken = ArrayList<Admission.Granted>(probes.size)
        try {
            return probes.all { probe -> (host.admit(probe) as? Admission.Granted)?.let(taken::add) == true }
        } finally {
            taken.forEach { it.close() }
        }
    }

    private fun adjusted(): ResourcePolicy = host.policy.value.let { it.restrict(controller.control.adjust(it, ThermalState.UNKNOWN)) }

    private companion object { const val HOT = "suspenso por temperatura" }
}
