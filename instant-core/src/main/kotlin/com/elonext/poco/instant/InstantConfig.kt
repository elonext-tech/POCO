package com.elonext.poco.instant

import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy

public class InstantConfig(
    /** Certeza mínima para executar sem perguntar. */
    public val highConfidence: Float = 0.85f,
    /** Abaixo disto o pedido é tratado como não entendido. */
    public val lowConfidence: Float = 0.6f,
    public val confirmationMs: Long = 20_000,
    public val contextMs: Long = 120_000,
    /** Mesma transcrição repetida pelo reconhecedor de voz dentro desta janela não executa de novo. */
    public val speechRepeatMs: Long = 800,
    public val actionTimeoutMs: Long = 5_000,
    public val specialistTimeoutMs: Long = 30_000,
) {
    init {
        require(lowConfidence in 0f..1f && highConfidence in lowConfidence..1f) { "Confiança inválida" }
        require(listOf(confirmationMs, contextMs, actionTimeoutMs, specialistTimeoutMs).all { it > 0 } && speechRepeatMs >= 0) { "Prazo inválido" }
    }
}

/** Limites por capacidade medida pelo POCO Engine, não pela letra da família comercial. */
public data class InstantLimits(val concurrency: Int, val queue: Int, val cacheEntries: Int, val history: Int) {
    public companion object {
        public fun of(policy: ResourcePolicy): InstantLimits {
            val base = when (policy.profile) {
                PerformanceProfile.ULTRA_LITE, PerformanceProfile.LITE -> InstantLimits(1, 2, 16, 20)
                PerformanceProfile.BALANCED -> InstantLimits(2, 3, 32, 40)
                PerformanceProfile.PERFORMANCE -> InstantLimits(2, 4, 64, 60)
                PerformanceProfile.PRO, PerformanceProfile.ULTRA -> InstantLimits(3, 4, 128, 100)
            }
            return base.copy(concurrency = minOf(base.concurrency, policy.maxConcurrency))
        }
    }
}
