package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.ThermalControl
import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk

/** Orçamento vigente: o do nível, reduzido pela recuperação e pelas suspensões de GPU e NPU. Só restringe a política recebida. */
public class ThermalBudgetGovernor(
    private val profile: ThermalProfile,
    private val level: () -> ThermalRisk,
    private val recovery: () -> Recovery,
    private val accelerators: AcceleratorGovernor,
) : ThermalControl {
    public fun limits(): ThermalLimits = limits(level(), recovery())

    override fun adjust(policy: ResourcePolicy, thermal: ThermalState): ResourcePolicy {
        val own = level()
        val informed = ThermalRisk.of(thermal)
        // O pilar 01 sem leitura não anula um nível conhecido aqui.
        val risk = if (informed != ThermalRisk.UNKNOWN && informed.severity > own.severity) informed else own
        val recovery = recovery()
        val limits = limits(risk, recovery)
        val reason = if (recovery.active) "Temperatura: nível ${label(risk)}, recuperação em ${recovery.percent}%" else "Temperatura: nível ${label(risk)}"
        // A política que veio do ThermalHost já traz estes percentuais; aplicá-los de novo cortaria duas vezes.
        val applied = reason in policy.restrictions
        val concurrency = minOf(policy.maxConcurrency, limits.maxConcurrency)
        val adjusted = policy.copy(
            memoryBudgetMb = percentOf(policy.memoryBudgetMb.toLong(), if (applied) 100 else limits.memoryPercent).toInt(),
            maxConcurrency = concurrency,
            maxHeavyOperations = minOf(policy.maxHeavyOperations, limits.maxHeavy, concurrency),
            operationTimeoutMs = percentOf(policy.operationTimeoutMs, if (applied) 100 else limits.timeoutPercent),
            backendPreference = accelerators.allowed(policy.backendPreference, limits),
            allowedPriorities = policy.allowedPriorities intersect limits.priorities,
        )
        if (adjusted == policy) return policy
        return adjusted.copy(restrictions = (policy.restrictions + reason).distinct())
    }

    private fun limits(risk: ThermalRisk, recovery: Recovery): ThermalLimits {
        val full = profile.limits(risk)
        // Piso da recuperação: um nível mais severo já o permitia. Assim esfriar não corta mais que esquentar,
        // e subir de nível nunca encontra um limite maior que o vigente.
        val floor = profile.limits(floorOf(risk))
        fun scale(value: Int, floor: Int) = ((value * recovery.percent.coerceIn(0, 100) + 50) / 100).coerceIn(floor, value)
        val concurrency = scale(full.maxConcurrency, floor.maxConcurrency)
        return full.copy(
            memoryPercent = scale(full.memoryPercent, floor.memoryPercent),
            maxConcurrency = concurrency,
            maxHeavy = minOf(scale(full.maxHeavy, floor.maxHeavy), concurrency),
            maxThreads = scale(full.maxThreads, floor.maxThreads),
            gpuAllowed = full.gpuAllowed && !accelerators.held && accelerators.gpuSuspendedMs() == 0L,
            npuAllowed = full.npuAllowed && !accelerators.held && accelerators.npuSuspendedMs() == 0L,
        )
    }

    private fun floorOf(risk: ThermalRisk) = when (risk) {
        ThermalRisk.ELEVATED -> ThermalRisk.CRITICAL
        ThermalRisk.CRITICAL, ThermalRisk.EMERGENCY -> ThermalRisk.EMERGENCY
        else -> ThermalRisk.ELEVATED
    }

    private fun label(risk: ThermalRisk) = when (risk) {
        ThermalRisk.UNKNOWN -> "desconhecido"
        ThermalRisk.NORMAL -> "normal"
        ThermalRisk.ATTENTION -> "atenção"
        ThermalRisk.MODERATE -> "moderado"
        ThermalRisk.ELEVATED -> "elevado"
        ThermalRisk.CRITICAL -> "crítico"
        ThermalRisk.EMERGENCY -> "emergência"
    }
}

/** Percentual com mínimo 1, sem passar do valor original. */
internal fun percentOf(value: Long, percent: Int): Long = if (value <= 1) value else (value * percent / 100).coerceIn(1, value)
