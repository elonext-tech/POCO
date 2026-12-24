package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLimits
import kotlinx.serialization.Serializable

@Serializable
public data class WakeRequest(val name: String, val intervalMs: Long) { init { require(intervalMs > 0) { "intervalMs=$intervalMs" } } }

@Serializable
public data class WakeGrant(val name: String, val requestedMs: Long, val intervalMs: Long)

/** [before] e [after] são contas do plano, não medição do aparelho. */
@Serializable
public data class WakePlan(val quantumMs: Long, val grants: List<WakeGrant>, val before: Double, val after: Double) {
    /** Próximo instante, igual para todos os que têm o mesmo intervalo e coincidente com os múltiplos dele. */
    public fun next(grant: WakeGrant, nowMs: Long): Long = (Math.floorDiv(nowMs, grant.intervalMs) + 1) * grant.intervalMs
}

/** Junta consultas periódicas em múltiplos de um mesmo intervalo. Só planeja: não acorda o aparelho nem segura o sono. */
public class WakeupGovernor(private val limits: () -> EnergyLimits) {
    public fun plan(requests: List<WakeRequest>): WakePlan {
        val floor = limits().minWakeMs
        val before = requests.sumOf { HOUR_MS / it.intervalMs }
        if (requests.isEmpty()) return WakePlan(floor, emptyList(), before, 0.0)
        val quantum = requests.minOf { maxOf(it.intervalMs, floor) }
        val grants = requests.map { r ->
            val wanted = maxOf(r.intervalMs, floor)
            val steps = wanted / quantum + if (wanted % quantum == 0L) 0 else 1
            WakeGrant(r.name, r.intervalMs, Math.multiplyExact(steps, quantum))
        }
        return WakePlan(quantum, grants, before, HOUR_MS / quantum)
    }

    private companion object { const val HOUR_MS = 3_600_000.0 }
}
