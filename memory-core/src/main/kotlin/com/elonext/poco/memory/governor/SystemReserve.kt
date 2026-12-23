package com.elonext.poco.memory.governor

import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.RamProfile

/**
 * Memória que a IA não toca. Parte do limite de pouca memória do Android e cresce com a maior queda de memória disponível já
 * vista na janela: um aparelho que costuma perder 300 MB de repente precisa dessa folga.
 */
public class SystemReserve(private val profile: RamProfile, private val windowMs: Long = 600_000) {
    private class Point(val atNs: Long, val bytes: Long)

    private val lock = Any()
    private val points = ArrayDeque<Point>()
    /** Parte da memória da IA que as leituras já mostram como ocupada. */
    private var visible = 0L

    init { require(windowMs > 0) { "Janela inválida" } }

    /** [ownBytes] é o que a própria IA ocupa: carregar um modelo não é queda causada pelo aparelho. */
    public fun observe(sample: MemorySample, ownBytes: Long = 0): Unit = synchronized(lock) {
        val seen = sample.availableBytes ?: return
        // Reservar e ocupar não acontecem no mesmo instante: na dúvida, vale o total mais próximo do anterior.
        val available = points.lastOrNull()?.bytes?.coerceIn(seen + minOf(visible, ownBytes), seen + maxOf(visible, ownBytes)) ?: (seen + ownBytes)
        if (points.isNotEmpty() && sample.atNs <= points.last().atNs) return
        visible = available - seen
        points += Point(sample.atNs, available)
        while (points.size > MAX_POINTS || sample.atNs - points.first().atNs > windowMs * 1_000_000) points.removeFirst()
    }

    /** Maior queda entre um ponto e outro posterior, na janela. */
    public fun largestDrop(): Long = synchronized(lock) {
        var top = 0L
        var drop = 0L
        for (point in points) { top = maxOf(top, point.bytes); drop = maxOf(drop, top - point.bytes) }
        drop
    }

    public fun bytes(sample: MemorySample?, mode: ForegroundMode = ForegroundMode.NORMAL): Long {
        val threshold = sample?.thresholdBytes ?: 0
        // Sem a RAM física, o próprio limite do Android serve de escala.
        val physical = sample?.physicalBytes ?: return threshold + minOf(largestDrop(), threshold) + threshold / 100 * extra(mode)
        val share = maxOf(threshold, physical / 100 * profile.reservePercent)
        return share + minOf(largestDrop(), physical / 100 * MAX_DROP_PERCENT) + physical / 100 * extra(mode)
    }

    private fun extra(mode: ForegroundMode) = when (mode) {
        ForegroundMode.NORMAL -> 0
        ForegroundMode.OTHER_APP -> 3
        ForegroundMode.CAMERA -> 5
        ForegroundMode.GAME -> 8
    }

    internal companion object {
        const val MAX_POINTS = 600
        const val MAX_DROP_PERCENT = 10
    }
}
