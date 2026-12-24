package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.runtime.Backend

/** Traduz os limites para a política do POCO Engine. O resultado passa por `restrict`, que recusa qualquer ampliação. */
public object EnergyBudget {
    public val ACCELERATORS: Set<Backend> = setOf(Backend.GPU, Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK)

    public fun apply(policy: ResourcePolicy, limits: EnergyLimits): ResourcePolicy {
        val concurrency = minOf(policy.maxConcurrency, limits.maxConcurrency)
        return policy.restrict(policy.copy(
            memoryBudgetMb = percentOf(policy.memoryBudgetMb, limits.memoryPercent),
            maxConcurrency = concurrency,
            maxHeavyOperations = minOf(policy.maxHeavyOperations, limits.maxHeavy, concurrency),
            backendPreference = policy.backendPreference.filter { limits.acceleratorsAllowed || it !in ACCELERATORS },
            allowedPriorities = policy.allowedPriorities intersect limits.priorities,
            restrictions = if (limits.level == EnergyLevel.NORMAL) policy.restrictions else policy.restrictions + "Bateria no nível ${limits.level}",
        ))
    }
}

/** Nunca zera: 1 é o menor valor que ainda faz sentido para quem pediu ao menos 1. */
internal fun percentOf(value: Int, percent: Int): Int = if (value <= 0) value else (value.toLong() * percent / 100).toInt().coerceAtLeast(1)
