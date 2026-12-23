package com.elonext.poco.thermal.sensing

import com.elonext.poco.thermal.contracts.SamplingPlan
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalTrend

/** Decide a próxima consulta. Os intervalos da margem ficam abaixo dos 30 s em que uma leitura vence. */
public object AdaptiveSampler {
    public fun plan(activity: ThermalActivity, level: ThermalRisk, trend: ThermalTrend, capabilities: ThermalCapabilities): SamplingPlan {
        val idle = activity == ThermalActivity.IDLE
        // Em repouso sem leitura confiável não há calor conhecido para acompanhar; os limites já são conservadores.
        if (idle && (level == ThermalRisk.NORMAL || level == ThermalRisk.UNKNOWN)) return SamplingPlan.NONE
        return SamplingPlan(
            headroomMs = support(capabilities.headroom, idle) { headroomMs(activity, level.severity, trend.rising) },
            batteryMs = support(capabilities.batteryTemperature, idle) {
                if (activity == ThermalActivity.HEAVY || trend.rising || level.severity >= ThermalRisk.ELEVATED.severity) 30_000 else RETRY_MS
            },
        )
    }

    /** Uma falha pode ser passageira: tenta de novo devagar, mas só enquanto há trabalho. */
    private inline fun support(support: Support, idle: Boolean, interval: () -> Long): Long? = when (support) {
        Support.UNSUPPORTED -> null
        Support.FAILED -> if (idle) null else RETRY_MS
        Support.SUPPORTED, Support.UNPROVEN -> interval()
    }

    private fun headroomMs(activity: ThermalActivity, severity: Int, rising: Boolean): Long = when (activity) {
        ThermalActivity.HEAVY -> if (rising || severity >= 1) SamplingPlan.MIN_HEADROOM_MS else 15_000
        ThermalActivity.LIGHT -> if (rising || severity >= 3) SamplingPlan.MIN_HEADROOM_MS else SLOW_MS - severity * 5_000L
        ThermalActivity.IDLE -> if (rising) 15_000 else SLOW_MS
    }

    private const val SLOW_MS = 25_000L
    private const val RETRY_MS = 60_000L
}
