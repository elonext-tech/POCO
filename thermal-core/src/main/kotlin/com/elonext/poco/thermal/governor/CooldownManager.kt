package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalStep

/**
 * Devolve o orçamento em etapas depois que um nível MODERATE ou mais severo cai. Nova alta volta à primeira etapa. Em ELEVATED
 * ou acima a recuperação fica parada. Cada recaída dobra a etapa até [maxStageNs]; um período longo sem alta apaga a penalidade.
 */
public class CooldownManager(
    private val clock: EngineClock,
    private val stages: Int = 4,
    private val stageNs: Long = 30_000_000_000,
    private val maxStageNs: Long = 120_000_000_000,
) {
    private val lock = Any()
    private var level = ThermalRisk.UNKNOWN
    private var known = false
    /** 0 = sem recuperação em curso. */
    private var stage = 0
    private var stageStartNs = 0L
    private var relapses = 0
    private var relapseCounted = false
    /** Houve recuperação recente: nova alta conta como recaída. */
    private var probation = false
    private var stableSinceNs: Long? = null
    private val forgiveNs: Long

    init {
        require(stages in 2..20) { "stages=$stages" }
        require(stageNs > 0 && maxStageNs in stageNs..Long.MAX_VALUE / 64) { "Duração de etapa inválida" }
        forgiveNs = maxStageNs * stages
    }

    public fun onStep(step: ThermalStep): Unit = synchronized(lock) {
        val now = clock.monotonicNs()
        advance(now)
        val from = step.previous.severity
        val to = step.level.severity
        // A primeira leitura depois da partida não é esfriamento.
        val startup = !known && step.previous == ThermalRisk.UNKNOWN
        if (step.level != ThermalRisk.UNKNOWN) known = true
        level = step.level
        when {
            to > from -> rise(now, high = to >= MODERATE)
            to < from && from >= MODERATE && !startup -> {
                // Ao sair de um nível que travava a recuperação, a primeira etapa começa agora.
                if (stage == 0 || from >= FROZEN) restart(now)
                probation = true
                relapseCounted = false
                stableSinceNs = null
            }
        }
    }

    public fun recovery(): Recovery = synchronized(lock) {
        val now = clock.monotonicNs()
        advance(now)
        if (stage == 0) return@synchronized Recovery.DONE
        val elapsed = if (frozen()) 0 else (now - stageStartNs).coerceAtLeast(0)
        Recovery(stage, stages, FIRST_PERCENT + (100 - FIRST_PERCENT) * (stage - 1) / (stages - 1), ceilMs(duration() - elapsed))
    }

    public fun reset(): Unit = synchronized(lock) {
        level = ThermalRisk.UNKNOWN
        known = false
        stage = 0
        relapses = 0
        relapseCounted = false
        probation = false
        stableSinceNs = null
    }

    private fun rise(now: Long, high: Boolean) {
        val recovering = stage > 0
        // Uma alta em vários degraus é uma recaída só.
        if ((recovering || (probation && high)) && !relapseCounted) {
            relapses++
            relapseCounted = true
        }
        if (recovering) restart(now)
        stableSinceNs = if (probation && !recovering && !high) now else null
    }

    private fun restart(now: Long) {
        stage = 1
        stageStartNs = now
    }

    private fun advance(now: Long) {
        while (stage > 0 && !frozen() && now - stageStartNs >= duration()) {
            stageStartNs += duration()
            stage++
            if (stage == stages) {
                stage = 0
                relapseCounted = false
                stableSinceNs = stageStartNs
            }
        }
        if (stableSinceNs?.let { now - it >= forgiveNs } == true) {
            relapses = 0
            probation = false
            stableSinceNs = null
        }
    }

    private fun frozen() = level.severity >= FROZEN

    private fun duration(): Long {
        var ns = stageNs
        repeat(relapses.coerceAtMost(MAX_DOUBLINGS)) { ns = minOf(ns * 2, maxStageNs) }
        return ns
    }

    private companion object {
        const val FIRST_PERCENT = 40
        const val MAX_DOUBLINGS = 40
        val MODERATE = ThermalRisk.MODERATE.severity
        val FROZEN = ThermalRisk.ELEVATED.severity
    }
}
