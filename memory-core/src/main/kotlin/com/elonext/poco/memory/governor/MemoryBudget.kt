package com.elonext.poco.memory.governor

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.RamProfile
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.serialization.Serializable

/** O que a pessoa está fazendo, informado pelo aplicativo ou pelo próprio processo; nunca descoberto espiando outros aplicativos. */
@Serializable
public enum class ForegroundMode { NORMAL, OTHER_APP, CAMERA, GAME }

/** Limite de memória da IA agora. Função pura: as mesmas entradas dão sempre o mesmo limite. */
public object MemoryBudget {
    private const val MB = 1L shl 20
    /** Sem saber a RAM física, vale o teto da política conservadora do pilar 01. */
    private const val BLIND_BYTES = 32 * MB

    public fun limits(
        profile: RamProfile,
        level: MemoryLevel,
        sample: MemorySample?,
        reserveBytes: Long,
        /** Já reservado pela IA: essa memória saiu do disponível e continua sendo dela. */
        heldBytes: Long = 0,
        /** Teto dos pilares 01, 02 e 04. */
        ceilingBytes: Long? = null,
        mode: ForegroundMode = ForegroundMode.NORMAL,
        recoveryPercent: Int = 100,
    ): MemoryLimits {
        require(reserveBytes >= 0 && heldBytes >= 0 && recoveryPercent in 1..100) { "Entrada inválida" }
        val effective = effective(level, mode)
        val row = profile.of(effective)
        val physical = sample?.physicalBytes
        val free = sample?.availableBytes?.let { (it - reserveBytes).coerceAtLeast(0) }
        var budget = minOf(row.budgetCapMb * MB, physical?.let { it / 100 * row.budgetPercent } ?: BLIND_BYTES)
        budget = budget / 100 * recoveryPercent
        ceilingBytes?.let { budget = minOf(budget, it.coerceAtLeast(0)) }
        if (free != null) budget = minOf(budget, free + heldBytes)
        return MemoryLimits(
            level = level, budgetBytes = budget, freeBytes = free, cacheBytes = budget / 100 * row.cachePercent,
            maxHeavy = row.maxHeavy, tasks = row.tasks + TaskClass.LOCAL_COMMAND, idleModelMs = row.idleModelMs, contextPercent = row.contextPercent,
        )
    }

    /** Jogo e câmera valem como um nível mais severo para os limites; o nível informado continua o medido. */
    internal fun effective(level: MemoryLevel, mode: ForegroundMode): MemoryLevel {
        val floor = when (mode) {
            ForegroundMode.NORMAL -> MemoryLevel.NORMAL
            ForegroundMode.OTHER_APP, ForegroundMode.CAMERA -> MemoryLevel.MODERATE
            ForegroundMode.GAME -> MemoryLevel.ELEVATED
        }
        return if (level.severity >= floor.severity) level else floor
    }
}
