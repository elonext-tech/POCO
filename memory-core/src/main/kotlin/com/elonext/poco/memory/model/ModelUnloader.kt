package com.elonext.poco.memory.model

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.TaskClass
import kotlin.math.pow

/** Modelo carregado e sem nenhuma referência. */
public data class IdleModel(
    val id: String,
    val bytes: Long,
    val idleMs: Long,
    /** Tarefa mais importante que o usou desde a carga. */
    val priority: TaskClass,
    /** Usos recentes com decaimento; ver [ModelUnloader.decay]. */
    val demand: Double,
    /** Última carga medida; null = nunca medida. */
    val reloadMs: Long?,
)

/** Decide quem sai, sem estado e sem relógio: a mesma entrada dá sempre a mesma ordem. */
public object ModelUnloader {
    /** Em quanto tempo um uso passa a valer metade. */
    public const val DEMAND_HALF_LIFE_MS: Long = 300_000

    /** Peso usado quando a recarga nunca foi medida; é só um neutro para ordenar, não uma medição. */
    private const val NEUTRAL_RELOAD_MS = 1_000L
    private const val MB = 1024.0 * 1024.0

    public fun decay(demand: Double, elapsedMs: Long): Double = demand * 0.5.pow(elapsedMs.coerceAtLeast(0).toDouble() / DEMAND_HALF_LIFE_MS)

    /**
     * Do primeiro ao último a sair. Sem pressão, a prioridade é um peso entre outros. A partir de ELEVATED ela vem antes de
     * tudo, e modelos grandes saem primeiro entre os equivalentes, para resolver com menos descargas.
     */
    public fun order(candidates: List<IdleModel>, level: MemoryLevel): List<String> {
        val pressed = level.severity >= MemoryLevel.ELEVATED.severity
        val byValue = compareBy<IdleModel> { value(it, pressed) }.thenByDescending { it.idleMs }.thenBy { it.id }
        val order = if (pressed) compareByDescending<IdleModel> { it.priority.ordinal }.then(byValue) else byValue
        return candidates.sortedWith(order).map { it.id }
    }

    private fun value(m: IdleModel, pressed: Boolean): Double {
        val weight = (TaskClass.entries.size - m.priority.ordinal).toDouble()
        val recency = 1.0 / (1.0 + m.idleMs.coerceAtLeast(0) / 60_000.0)
        val worth = weight * recency * (1.0 + m.demand) * (1.0 + (m.reloadMs ?: NEUTRAL_RELOAD_MS))
        return if (pressed) worth / (1.0 + m.bytes / MB) else worth
    }

    /** Prazo que vale agora; em nível crítico é sempre zero. */
    public fun deadlineMs(idleModelMs: Long, level: MemoryLevel): Long = if (level == MemoryLevel.CRITICAL) 0 else idleModelMs

    /** Vencidos, na ordem em que devem sair. */
    public fun expired(candidates: List<IdleModel>, idleModelMs: Long, level: MemoryLevel): List<String> {
        val deadline = deadlineMs(idleModelMs, level)
        return order(candidates.filter { it.idleMs >= deadline }, level)
    }
}
