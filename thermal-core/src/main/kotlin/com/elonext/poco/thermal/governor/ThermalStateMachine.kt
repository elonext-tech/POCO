package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalStep

/**
 * Nível térmico com histerese. A subida vale na hora e pode saltar níveis. A descida é de um nível por chamada, depois de
 * [holdNs] seguidos com risco menor. Não agenda nada: quem chama usa [holdRemainingMs] para saber quando atualizar.
 */
public class ThermalStateMachine(private val clock: EngineClock, private val holdNs: Long = 30_000_000_000) {
    private val lock = Any()
    private var current = ThermalRisk.UNKNOWN
    private var started = false
    private var lowerSinceNs: Long? = null

    init { require(holdNs >= 0) { "holdNs negativo" } }

    public val level: ThermalRisk get() = synchronized(lock) { current }

    public fun update(risk: ThermalRisk): ThermalStep = synchronized(lock) {
        val now = clock.monotonicNs()
        val previous = current
        when {
            // Na partida não há o que segurar: a primeira leitura confiável vale direto.
            !started -> {
                current = risk
                started = risk != ThermalRisk.UNKNOWN
            }
            // Perder a leitura não é esfriar: o nível alto fica até um sensor confiável mostrar melhora.
            risk == ThermalRisk.UNKNOWN && current.severity > risk.severity -> lowerSinceNs = null
            risk.severity >= current.severity -> {
                current = risk
                lowerSinceNs = null
            }
            else -> {
                // Relógio que recua recomeça a espera, nunca a encurta.
                val since = lowerSinceNs?.takeIf { it <= now } ?: now
                lowerSinceNs = since
                if (now - since >= holdNs) {
                    current = below(current, risk)
                    lowerSinceNs = if (risk.severity < current.severity) now else null
                }
            }
        }
        ThermalStep(current, previous, current != previous, risk.severity < current.severity)
    }

    /** Tempo até a próxima descida possível; null quando não há descida pendente. */
    public fun holdRemainingMs(): Long? = synchronized(lock) {
        lowerSinceNs?.let { ceilMs(holdNs - (clock.monotonicNs() - it).coerceAtLeast(0)) }
    }

    /** Sem observação, o tempo não conta como estabilidade; o nível e o histórico ficam. */
    public fun pause(): Unit = synchronized(lock) { lowerSinceNs = null }

    public fun reset(): Unit = synchronized(lock) {
        current = ThermalRisk.UNKNOWN
        started = false
        lowerSinceNs = null
    }

    private fun below(level: ThermalRisk, target: ThermalRisk): ThermalRisk {
        val severity = level.severity - 1
        return if (target.severity == severity) target else ThermalRisk.entries.first { it != ThermalRisk.UNKNOWN && it.severity == severity }
    }
}

/** Arredonda para cima: acordar um instante antes do prazo não adiantaria nada. */
internal fun ceilMs(ns: Long): Long = if (ns <= 0) 0 else (ns - 1) / 1_000_000 + 1
