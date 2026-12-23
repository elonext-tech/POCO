package com.elonext.poco.memory.contracts

import kotlinx.serialization.Serializable

@Serializable
public enum class RamTier { ENTRY, MID, HIGH, FLAGSHIP }

/** Limites por nível, antes de olhar a memória livre. [budgetPercent] incide sobre a RAM física. */
@Serializable
public data class RamLevelLimits(
    val budgetPercent: Int,
    val budgetCapMb: Int,
    val cachePercent: Int,
    val maxHeavy: Int,
    val tasks: Set<TaskClass>,
    val idleModelMs: Long,
    val contextPercent: Int,
)

/** Perfil adaptativo. Cada limite só fica igual ou mais restrito quando a severidade do nível aumenta. */
@Serializable
public data class RamProfile(val tier: RamTier, val levels: Map<MemoryLevel, RamLevelLimits>, val reservePercent: Int, val reasons: List<String>) {
    init {
        require(levels.keys == MemoryLevel.entries.toSet()) { "Perfil sem todos os níveis" }
        require(reservePercent in 1..90) { "Reserva fora de 1 a 90%" }
        MemoryLevel.entries.sortedBy { it.severity }.zipWithNext { a, b ->
            val x = levels.getValue(a)
            val y = levels.getValue(b)
            require(
                y.budgetPercent <= x.budgetPercent && y.budgetCapMb <= x.budgetCapMb && y.cachePercent <= x.cachePercent && y.maxHeavy <= x.maxHeavy &&
                    x.tasks.containsAll(y.tasks) && y.idleModelMs <= x.idleModelMs && y.contextPercent <= x.contextPercent,
            ) { "O nível $b afrouxa um limite de $a" }
        }
    }

    public fun of(level: MemoryLevel): RamLevelLimits = levels.getValue(level)
}
