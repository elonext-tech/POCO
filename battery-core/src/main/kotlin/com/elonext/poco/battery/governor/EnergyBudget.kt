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
        val reason = "Bateria no nível ${limits.level}"
        // A política que veio do BatteryHost já traz este corte; repetir a porcentagem cortaria a memória duas vezes.
        val memoryPercent = if (reason in policy.restrictions) 100 else limits.memoryPercent
        return policy.restrict(policy.copy(
            memoryBudgetMb = percentOf(policy.memoryBudgetMb, memoryPercent),
            maxConcurrency = concurrency,
            maxHeavyOperations = minOf(policy.maxHeavyOperations, limits.maxHeavy, concurrency),
            backendPreference = policy.backendPreference.filter { limits.acceleratorsAllowed || it !in ACCELERATORS },
            allowedPriorities = policy.allowedPriorities intersect limits.priorities,
            restrictions = if (limits.level == EnergyLevel.NORMAL) policy.restrictions else (policy.restrictions + reason).distinct(),
        ))
    }
}

/** Nunca zera: 1 é o menor valor que ainda faz sentido para quem pediu ao menos 1. */
internal fun percentOf(value: Int, percent: Int): Int = if (value <= 0) value else (value.toLong() * percent / 100).toInt().coerceAtLeast(1)
