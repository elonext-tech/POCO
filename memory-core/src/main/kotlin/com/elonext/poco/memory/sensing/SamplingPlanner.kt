package com.elonext.poco.memory.sensing

import com.elonext.poco.memory.contracts.MemoryLevel

/** Quando reler a memória. Em repouso nada é agendado: o Android avisa por evento, e acordar a CPU à toa gasta bateria. */
public object SamplingPlanner {
    public const val MIN_MS: Long = 1_000

    /** null = nada agendado. */
    public fun nextMs(level: MemoryLevel, activeReservations: Int, holdRemainingMs: Long?): Long? {
        val base = when (level) {
            MemoryLevel.NORMAL -> if (activeReservations > 0) 30_000L else return null
            MemoryLevel.UNKNOWN -> 30_000L
            MemoryLevel.MODERATE -> 15_000L
            MemoryLevel.ELEVATED -> 5_000L
            MemoryLevel.CRITICAL -> 2_000L
        }
        return minOf(base, holdRemainingMs ?: base).coerceAtLeast(MIN_MS)
    }
}
