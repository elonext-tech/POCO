package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk

/**
 * Limites de cada nível para um perfil. Os números são pontos de partida conservadores, ainda sem calibração em aparelho.
 * Nenhum deles é temperatura. A tabela é recusada se algum limite afrouxar quando o risco aumenta.
 */
public class ThermalProfile(public val name: NeuralProfile, table: Map<ThermalRisk, ThermalLimits>) {
    private val table = table.toMap()

    init {
        for (risk in ThermalRisk.entries) require(this.table[risk]?.risk == risk) { "Falta o limite de $risk" }
        for (mild in ThermalRisk.entries) for (severe in ThermalRisk.entries) {
            val ordered = mild.severity < severe.severity || (mild == ThermalRisk.MODERATE && severe == ThermalRisk.UNKNOWN)
            if (ordered) require(limits(severe).within(limits(mild))) { "O limite de $severe é mais folgado que o de $mild" }
        }
    }

    public fun limits(level: ThermalRisk): ThermalLimits = table.getValue(level)

    public companion object {
        /** O perfil vem do que o aparelho comprovou. Sem retrato do hardware vale o C, o mais conservador. */
        public fun of(hardware: NeuralHardware?): ThermalProfile = of(hardware?.let(NeuralProfile::of) ?: NeuralProfile.C)

        public fun of(name: NeuralProfile): ThermalProfile = ThermalProfile(name, table(name))

        private class Row(val concurrency: List<Int>, val heavy: List<Int>, val threads: List<Int>, val batch: List<Int>, val accelerators: Boolean)

        // Colunas: NORMAL, ATTENTION, MODERATE, ELEVATED, CRITICAL, EMERGENCY.
        private fun row(name: NeuralProfile) = when (name) {
            NeuralProfile.C -> Row(listOf(2, 2, 1, 1, 1, 1), listOf(1, 1, 1, 0, 0, 0), listOf(2, 2, 1, 1, 1, 1), listOf(2, 1, 1, 1, 1, 1), false)
            NeuralProfile.M -> Row(listOf(4, 3, 2, 1, 1, 1), listOf(1, 1, 1, 0, 0, 0), listOf(2, 2, 1, 1, 1, 1), listOf(4, 3, 2, 1, 1, 1), true)
            NeuralProfile.X -> Row(listOf(6, 4, 3, 2, 1, 1), listOf(2, 1, 1, 1, 0, 0), listOf(4, 3, 2, 1, 1, 1), listOf(8, 6, 4, 2, 1, 1), true)
            NeuralProfile.F -> Row(listOf(8, 6, 4, 2, 1, 1), listOf(3, 2, 1, 1, 0, 0), listOf(4, 3, 2, 1, 1, 1), listOf(8, 6, 4, 2, 1, 1), true)
        }

        private val memory = listOf(100, 85, 60, 40, 25, 10)
        private val timeout = listOf(100, 100, 80, 60, 40, 25)
        private val answer = listOf(100, 100, 75, 50, 25, 10)
        private val pause = listOf(0L, 10L, 50L, 150L, 500L, 1_000L)

        private fun table(name: NeuralProfile): Map<ThermalRisk, ThermalLimits> {
            val row = row(name)
            return ThermalRisk.entries.associateWith { risk ->
                val i = risk.severity
                // GPU e NPU saem no mesmo nível: não há prova de que uma aqueça menos que a outra.
                val accelerators = row.accelerators && i < ThermalRisk.ELEVATED.severity
                ThermalLimits(
                    risk = risk,
                    memoryPercent = memory[i],
                    maxConcurrency = row.concurrency[i],
                    maxHeavy = row.heavy[i],
                    maxThreads = row.threads[i],
                    timeoutPercent = timeout[i],
                    gpuAllowed = accelerators,
                    npuAllowed = accelerators,
                    priorities = WorkPriority.entries.filterTo(mutableSetOf()) { it.ordinal <= lowestPriority(i) },
                    maxBatch = row.batch[i],
                    contextPercent = answer[i],
                    generationPercent = answer[i],
                    pauseMs = pause[i],
                )
            }
        }

        private fun lowestPriority(severity: Int): Int = when (severity) {
            0 -> WorkPriority.OPPORTUNISTIC
            1 -> WorkPriority.BACKGROUND
            2, 3 -> WorkPriority.USER_VISIBLE
            else -> WorkPriority.CRITICAL
        }.ordinal
    }
}

/** Verdadeiro quando nenhum campo é mais folgado que em [other]. */
internal fun ThermalLimits.within(other: ThermalLimits): Boolean =
    memoryPercent <= other.memoryPercent && maxConcurrency <= other.maxConcurrency && maxHeavy <= other.maxHeavy &&
        maxThreads <= other.maxThreads && timeoutPercent <= other.timeoutPercent && (!gpuAllowed || other.gpuAllowed) &&
        (!npuAllowed || other.npuAllowed) && other.priorities.containsAll(priorities) && maxBatch <= other.maxBatch &&
        contextPercent <= other.contextPercent && generationPercent <= other.generationPercent && pauseMs >= other.pauseMs
