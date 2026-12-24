package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.EnergyProfile
import com.elonext.poco.battery.contracts.ProfileSize
import com.elonext.poco.core.policy.WorkPriority

/** O que se sabe do aparelho; null = não informado. Nome e marca não entram. */
public data class EnergyHardware(val capacityMah: Int? = null, val cores: Int? = null, val physicalMemoryMb: Long? = null)

/** Os números são ponto de partida declarado, não medição: `calibrated` continua falso até haver aparelho. */
public object EnergyProfiles {
    public fun of(hardware: EnergyHardware?): EnergyProfile {
        val capacity = hardware?.capacityMah
        val cores = hardware?.cores
        val memory = hardware?.physicalMemoryMb
        return when {
            capacity == null || cores == null || memory == null -> COMPACT
            capacity >= 5_500 && cores >= 8 && memory >= 7_000 -> AMPLE
            capacity >= 4_500 && cores >= 8 && memory >= 3_500 -> STANDARD
            else -> COMPACT
        }
    }

    /** Capacidade aproximada pela carga restante; só com porcentagem alta o bastante para o erro de um ponto ser pequeno. */
    public fun capacityMah(percent: Int?, chargeUah: Long?): Int? =
        if (percent == null || chargeUah == null || percent !in MIN_PERCENT..100) null
        else (chargeUah * 100 / percent / 1000).toInt().takeIf { it in 1_000..15_000 }

    private val COMPACT = profile(ProfileSize.COMPACT, 35, 20, 7, concurrency = 2, heavy = 1, threads = 2)
    private val STANDARD = profile(ProfileSize.STANDARD, 30, 15, 5, concurrency = 3, heavy = 1, threads = 4)
    private val AMPLE = profile(ProfileSize.AMPLE, 25, 15, 5, concurrency = 4, heavy = 1, threads = 4)

    /** Os três últimos parâmetros são os tetos do nível de atenção. */
    private fun profile(size: ProfileSize, attention: Int, low: Int, critical: Int, concurrency: Int, heavy: Int, threads: Int): EnergyProfile {
        val careful = EnergyLimits(
            EnergyLevel.ATTENTION, 80, concurrency, heavy, threads, true, WorkPriority.entries.toSet() - WorkPriority.OPPORTUNISTIC, 4, 100, 100, 60_000,
        )
        val visible = setOf(WorkPriority.CRITICAL, WorkPriority.USER_VISIBLE)
        return EnergyProfile(
            size, attention, low, critical,
            mapOf(
                EnergyLevel.NORMAL to EnergyLimits(EnergyLevel.NORMAL, 100, UNLIMITED, UNLIMITED, UNLIMITED, true, WorkPriority.entries.toSet(), UNLIMITED, 100, 100, 30_000),
                EnergyLevel.ATTENTION to careful,
                EnergyLevel.UNKNOWN to careful.copy(level = EnergyLevel.UNKNOWN),
                EnergyLevel.LOW to EnergyLimits(EnergyLevel.LOW, 50, minOf(2, concurrency), 0, 2, false, visible, 1, 75, 75, 300_000),
                // Conversa leve continua: a pessoa pode precisar dela justamente agora.
                EnergyLevel.CRITICAL to EnergyLimits(EnergyLevel.CRITICAL, 25, 1, 0, 1, false, visible, 1, 50, 50, 900_000),
            ),
        )
    }

    private const val MIN_PERCENT = 20
    private const val UNLIMITED = 64
}
