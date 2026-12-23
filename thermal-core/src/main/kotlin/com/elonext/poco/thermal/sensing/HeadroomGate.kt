package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.thermal.contracts.SamplingPlan

/**
 * Libera no máximo uma consulta à margem térmica por intervalo, mesmo com pedidos simultâneos. A previsão usa a mesma
 * API e por isso também precisa passar por aqui.
 */
public class HeadroomGate(private val clock: EngineClock, private val minIntervalNs: Long = SamplingPlan.MIN_HEADROOM_MS * NS_PER_MS) {
    private var last: Long? = null

    init { require(minIntervalNs >= SamplingPlan.MIN_HEADROOM_MS * NS_PER_MS) { "Intervalo menor que dez segundos" } }

    @Synchronized
    public fun tryAcquire(): Boolean {
        val now = clock.monotonicNs()
        if (remainingNs(now) > 0) return false
        last = now
        return true
    }

    /** Arredondado para cima: esperar este tempo basta para a próxima consulta. */
    @Synchronized
    public fun remainingMs(): Long = (remainingNs(clock.monotonicNs()) + NS_PER_MS - 1) / NS_PER_MS

    private fun remainingNs(now: Long): Long = last?.let { (minIntervalNs - (now - it)).coerceIn(0, minIntervalNs) } ?: 0
}

internal const val NS_PER_MS: Long = 1_000_000
internal const val NS_PER_SECOND: Long = 1_000_000_000
