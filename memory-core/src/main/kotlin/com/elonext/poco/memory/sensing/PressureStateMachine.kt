package com.elonext.poco.memory.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.PressureStep

/** Piorar vale na hora; melhorar exige estabilidade, senão a IA recarrega o modelo que acabou de soltar. */
public class PressureStateMachine(private val clock: EngineClock, private val dwellMs: Long = 15_000) {
    private val lock = Any()
    private var current = MemoryLevel.UNKNOWN
    private var betterSinceNs: Long? = null

    init { require(dwellMs >= 0) { "dwellMs=$dwellMs" } }

    public val level: MemoryLevel get() = synchronized(lock) { current }

    public fun update(level: MemoryLevel): PressureStep {
        val now = clock.monotonicNs()
        return synchronized(lock) {
            val previous = current
            when {
                level.severity >= current.severity -> move(level, null)
                current == MemoryLevel.UNKNOWN -> move(level, null)
                // Perder a leitura não prova melhora.
                level == MemoryLevel.UNKNOWN && current.severity > MemoryLevel.MODERATE.severity -> betterSinceNs = null
                else -> {
                    val since = betterSinceNs?.takeIf { it <= now } ?: now
                    if (now - since >= dwellMs * 1_000_000) {
                        val next = below(level)
                        move(next, now.takeIf { level.severity < next.severity })
                    } else {
                        betterSinceNs = since
                    }
                }
            }
            PressureStep(current, previous, current != previous, level.severity < current.severity)
        }
    }

    /** Quanto falta para poder descer um nível; null quando nenhuma espera está em curso. */
    public fun holdRemainingMs(): Long? {
        val now = clock.monotonicNs()
        return synchronized(lock) { betterSinceNs }?.let { since ->
            // Arredonda para cima: acordar antes da hora exigiria outra leitura.
            (dwellMs - Math.floorDiv(now - since, 1_000_000L)).coerceIn(0, dwellMs)
        }
    }

    /** O monitor vai parar: tempo sem observação não conta como estabilidade. */
    public fun pause(): Unit = synchronized(lock) { betterSinceNs = null }

    private fun move(level: MemoryLevel, sinceNs: Long?) {
        current = level
        betterSinceNs = sinceNs
    }

    /** Desconhecido não é degrau de quem tem leitura boa: de moderado vai direto ao que foi lido. */
    private fun below(signal: MemoryLevel): MemoryLevel = when (current) {
        MemoryLevel.CRITICAL -> MemoryLevel.ELEVATED
        MemoryLevel.ELEVATED -> MemoryLevel.MODERATE
        else -> signal
    }
}
