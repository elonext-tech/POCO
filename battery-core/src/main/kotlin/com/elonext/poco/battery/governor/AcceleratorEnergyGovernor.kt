package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.meter.TaskEnergyLedger
import com.elonext.poco.core.runtime.Backend

/** Ordena os motores já permitidos. Sem medição dos dois lados neste aparelho, a ordem do POCO Engine fica como está. */
public class AcceleratorEnergyGovernor internal constructor(private val limits: () -> EnergyLimits, private val ledger: TaskEnergyLedger) {
    public fun allowed(backend: Backend): Boolean = limits().acceleratorsAllowed || backend !in EnergyBudget.ACCELERATORS

    public fun order(workload: String, backends: List<Backend>): List<Backend> {
        val kept = backends.filter(::allowed)
        val current = kept.firstOrNull() ?: return kept
        // Processamento externo nunca é promovido: ele exige autorização, não economia.
        val reference = ledger.medianPerUnit(workload, current)?.takeIf { current != Backend.EXTERNAL } ?: return kept
        val best = kept.drop(1).filter { it != Backend.EXTERNAL }
            .mapNotNull { backend -> ledger.medianPerUnit(workload, backend)?.let { backend to it } }
            .minByOrNull { it.second } ?: return kept
        return if (best.second <= reference * CLEAR_GAIN) listOf(best.first) + (kept - best.first) else kept
    }

    private companion object {
        /** Diferença menor que 10% cabe no degrau do contador. */
        const val CLEAR_GAIN = 0.9
    }
}
