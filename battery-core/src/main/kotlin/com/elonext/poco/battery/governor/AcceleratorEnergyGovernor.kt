package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.meter.TaskEnergyLedger
import com.elonext.poco.core.runtime.Backend

/**
 * Ordena os motores já permitidos. Sem medição dos dois lados neste aparelho e no mesmo nível de energia, a ordem do POCO Engine
 * fica como está. A diferença precisa ser maior que o erro do contador.
 */
public class AcceleratorEnergyGovernor internal constructor(private val limits: () -> EnergyLimits, private val ledger: TaskEnergyLedger) {
    public fun allowed(backend: Backend): Boolean = limits().acceleratorsAllowed || backend !in EnergyBudget.ACCELERATORS

    public fun order(workload: String, backends: List<Backend>): List<Backend> {
        val kept = backends.filter(::allowed)
        val level = limits().level
        val current = kept.firstOrNull() ?: return kept
        // Processamento externo nunca é promovido: ele exige autorização, não economia.
        val reference = ledger.range(workload, current, level)?.takeIf { current != Backend.EXTERNAL } ?: return kept
        val best = kept.drop(1).filter { it != Backend.EXTERNAL }
            .mapNotNull { backend -> ledger.range(workload, backend, level)?.let { backend to it } }
            .minByOrNull { it.second.endInclusive } ?: return kept
        return if (best.second.endInclusive <= reference.start * CLEAR_GAIN) listOf(best.first) + (kept - best.first) else kept
    }

    private companion object {
        /** Além do erro do contador: trocar de motor por menos de 10% não compensa. */
        const val CLEAR_GAIN = 0.9
    }
}
