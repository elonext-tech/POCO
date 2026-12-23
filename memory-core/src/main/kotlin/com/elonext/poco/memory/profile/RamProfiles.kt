package com.elonext.poco.memory.profile

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.RamLevelLimits
import com.elonext.poco.memory.contracts.RamProfile
import com.elonext.poco.memory.contracts.RamTier
import com.elonext.poco.memory.contracts.TaskClass

/**
 * Perfil a partir do que o aparelho informa, nunca do nome dele. É só o teto: a memória livre e o nível ainda reduzem, então RAM
 * total alta sozinha não libera modelo. Os números são ponto de partida, sem calibração em aparelho POCO.
 */
public object RamProfiles {
    private const val GIB = 1024.0 * 1024 * 1024

    /** Teto em pé de igualdade com a tabela do ResourcePolicyEngine (pilar 01), pelas mesmas faixas de RAM. */
    private class Ceiling(val belowGib: Double, val percent: Int, val capMb: Int, val heavy: Int)

    private val minimum = Ceiling(2.6, 3, 64, 0)
    private val ceilings = listOf(
        minimum,
        Ceiling(4.1, 5, 192, 1),
        Ceiling(6.1, 8, 512, 1),
        Ceiling(8.1, 12, 1024, 2),
        Ceiling(12.1, 16, 2048, 2),
        Ceiling(Double.MAX_VALUE, 20, 3072, 3),
    )

    /** Usado enquanto nada foi lido. */
    public val CONSERVATIVE: RamProfile = build(RamTier.ENTRY, minimum, null, listOf("Sem dados de memória: perfil mais conservador"))

    public fun of(sample: MemorySample?, memoryClassMb: Int?): RamProfile {
        val physical = sample?.physicalBytes?.takeIf { it > 0 }
        val threshold = sample?.thresholdBytes?.takeIf { it > 0 }
        val lowRam = sample?.lowRamDevice
        val restrictions = buildList {
            if (physical == null) add("RAM física não informada")
            if (threshold == null) add("Limite de pouca memória não informado")
            if (lowRam == null) add("Marca de pouca RAM não informada")
            if (lowRam == true) add("Android marca o aparelho como de pouca RAM")
            if (memoryClassMb == null) add("Classe de heap não informada")
            if (memoryClassMb != null && memoryClassMb < 192) add("Classe de heap de $memoryClassMb MB")
        }
        if (physical == null || threshold == null || restrictions.isNotEmpty()) {
            return build(RamTier.ENTRY, minimum, share(threshold, physical), restrictions)
        }
        val gib = physical / GIB
        val tier = when {
            gib < 3.5 -> RamTier.ENTRY
            gib < 5.5 -> RamTier.MID
            gib < 9 -> RamTier.HIGH
            else -> RamTier.FLAGSHIP
        }
        val reasons = listOf("RAM física visível: %.1f GB".format(java.util.Locale.ROOT, gib), "Classe de heap de $memoryClassMb MB")
        return build(tier, ceilings.first { gib < it.belowGib }, share(threshold, physical), reasons)
    }

    private fun share(threshold: Long?, physical: Long?): Int? =
        if (threshold == null || physical == null) null else (threshold.toDouble() / physical * 100).toInt()

    private fun build(tier: RamTier, ceiling: Ceiling, thresholdPercent: Int?, reasons: List<String>): RamProfile {
        val idleMs = when (tier) {
            RamTier.ENTRY -> 30_000L
            RamTier.MID -> 60_000L
            RamTier.HIGH -> 180_000L
            RamTier.FLAGSHIP -> 300_000L
        }
        val reserve = when (tier) {
            RamTier.ENTRY -> 25
            RamTier.MID -> 20
            RamTier.HIGH -> 15
            RamTier.FLAGSHIP -> 12
        }
        fun limits(percentOf: Int, cache: Int, heavy: Int, tasks: Set<TaskClass>, idleDivisor: Int, context: Int) = RamLevelLimits(
            // Pelo menos 1%: a voz continua permitida em todos os níveis e precisa de algum espaço.
            budgetPercent = (ceiling.percent * percentOf / 100).coerceAtLeast(1),
            budgetCapMb = (ceiling.capMb * percentOf / 100).coerceAtLeast(1),
            cachePercent = cache,
            maxHeavy = minOf(ceiling.heavy, heavy),
            tasks = tasks,
            idleModelMs = if (idleDivisor == 0) 0 else idleMs / idleDivisor,
            contextPercent = context,
        )
        val foreground = TaskClass.entries.toSet() - TaskClass.BACKGROUND
        val urgent = setOf(TaskClass.LOCAL_COMMAND, TaskClass.VOICE)
        return RamProfile(
            tier = tier,
            levels = mapOf(
                MemoryLevel.NORMAL to limits(100, 25, Int.MAX_VALUE, TaskClass.entries.toSet(), 1, 100),
                MemoryLevel.UNKNOWN to limits(60, 20, 1, foreground, 2, 75),
                MemoryLevel.MODERATE to limits(50, 15, 1, foreground, 4, 75),
                MemoryLevel.ELEVATED to limits(30, 5, 0, urgent + TaskClass.CONVERSATION, 10, 50),
                MemoryLevel.CRITICAL to limits(10, 0, 0, urgent, 0, 25),
            ),
            // O limite do próprio Android já é reserva mínima; a folga evita encostar nele.
            reservePercent = maxOf(reserve, (thresholdPercent ?: 0) + 5).coerceAtMost(90),
            reasons = reasons,
        )
    }
}
