package com.elonext.poco.core.policy

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.MemoryProfile
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import kotlinx.coroutines.flow.StateFlow

/*
 * Contratos para os próximos pilares. O pilar 01 não traz implementação destas interfaces.
 * Todas podem apenas restringir a política recebida (ver [restrict]).
 */

/** Pilar 04. */
public fun interface ThermalControl { public fun adjust(policy: ResourcePolicy, thermal: ThermalState): ResourcePolicy }

/** Pilar 05. */
public fun interface SmartRam { public fun adjust(policy: ResourcePolicy, memory: MemoryProfile, state: SystemState): ResourcePolicy }

/** Pilar 06. */
public fun interface BatteryIntelligence { public fun adjust(policy: ResourcePolicy, state: SystemState): ResourcePolicy }

/** Pilar 02: consome capacidades e políticas; nunca detecta hardware por conta própria. */
public interface NeuralEngineHost {
    public val capabilities: StateFlow<CapabilitySnapshot>
    public val policy: StateFlow<ResourcePolicy>
    public fun select(operation: Operation): Selection
    public fun admit(request: WorkRequest): Admission
}

/** Pilar 17. */
public interface AgentOrchestratorHost {
    public val policy: StateFlow<ResourcePolicy>
    public fun admit(request: WorkRequest): Admission
}

/** Combina a política base com a ajustada, garantindo que um pilar externo só possa restringir. */
public fun ResourcePolicy.restrict(adjusted: ResourcePolicy): ResourcePolicy {
    val concurrency = minOf(maxConcurrency, adjusted.maxConcurrency)
    return copy(
        profile = minOf(profile, adjusted.profile),
        memoryBudgetMb = minOf(memoryBudgetMb, adjusted.memoryBudgetMb),
        maxConcurrency = concurrency,
        maxHeavyOperations = minOf(maxHeavyOperations, adjusted.maxHeavyOperations, concurrency),
        operationTimeoutMs = minOf(operationTimeoutMs, adjusted.operationTimeoutMs),
        backendPreference = adjusted.backendPreference.filter { it in backendPreference }
            .let { if (com.elonext.poco.core.runtime.Backend.CPU_BASIC in it) it else it + com.elonext.poco.core.runtime.Backend.CPU_BASIC },
        allowedPriorities = allowedPriorities intersect adjusted.allowedPriorities,
        suspendWhen = suspendWhen + adjusted.suspendWhen,
        degradeWhen = degradeWhen + adjusted.degradeWhen,
        restrictions = (restrictions + adjusted.restrictions).distinct(),
    )
}
