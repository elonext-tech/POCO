package com.elonext.poco.memory.policy

import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass

public data class VisionLimits(val maxFrames: Int, val maxPixels: Int)

/**
 * Contrato de memória para o futuro pilar 09. Aqui não há câmera, permissão nem motor de visão. Quadro sem vaga é recusado na
 * hora, porque um quadro atrasado não serve; nada entra em fila.
 */
public class VisionMemoryPolicy(private val broker: MemoryBroker, private val level: () -> MemoryLevel) : AutoCloseable {
    private val lock = Any()
    private val held = LinkedHashSet<Held>()
    private var frames = 0
    private var closed = false

    public val heldFrames: Int get() = synchronized(lock) { frames }

    public fun limits(): VisionLimits = when (level()) {
        MemoryLevel.NORMAL -> VisionLimits(3, 1920 * 1080)
        MemoryLevel.UNKNOWN, MemoryLevel.MODERATE -> VisionLimits(2, 1280 * 720)
        MemoryLevel.ELEVATED, MemoryLevel.CRITICAL -> VisionLimits(0, 0)
    }

    /** Reserva um quadro, com os bytes calculados antes de alocar. */
    public fun frame(width: Int, height: Int, bytesPerPixel: Int): MemoryGrant {
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE && bytesPerPixel in 1..16) { "Quadro inválido" }
        val limits = limits()
        val pixels = width * height
        if (pixels > limits.maxPixels) return MemoryGrant.Refused(RefusalReason.LEVEL, "Quadro de $pixels pixels, limite de ${limits.maxPixels}")
        synchronized(lock) {
            if (closed) return CLOSED
            if (frames >= limits.maxFrames) return MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "Limite de ${limits.maxFrames} quadros")
            frames++
        }
        return reserve(MemoryRequest("vision:frame", pixels.toLong() * bytesPerPixel, TaskClass.VISION, MemoryKind.FRAME), isFrame = true)
    }

    /** Buffer ou tensor de visão, devolvido junto com a câmera. */
    public fun tensor(bytes: Long): MemoryGrant = reserve(MemoryRequest("vision:tensor", bytes, TaskClass.VISION, MemoryKind.TENSOR), isFrame = false)

    /** Câmera fechada: devolve tudo, mesmo o que ninguém devolveu. */
    override fun close() {
        synchronized(lock) { closed = true; held.toList() }.forEach { it.close() }
    }

    private fun reserve(request: MemoryRequest, isFrame: Boolean): MemoryGrant {
        var kept = false
        try {
            val grant = broker.tryReserve(request)
            if (grant !is MemoryGrant.Lease) return grant
            val lease = Held(grant, isFrame)
            kept = synchronized(lock) { (!closed && held.size < MAX_HELD).also { if (it) held += lease } }
            if (kept) return lease
            grant.close()
            return if (synchronized(lock) { closed }) CLOSED else MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "Buffers de visão demais")
        } finally {
            if (!kept && isFrame) synchronized(lock) { frames-- }
        }
    }

    private inner class Held(private val lease: MemoryGrant.Lease, private val isFrame: Boolean) : MemoryGrant.Lease by lease {
        override fun close() {
            synchronized(lock) { if (held.remove(this) && isFrame) frames-- }
            lease.close()
        }
    }

    private companion object {
        const val MAX_SIDE = 16_384
        const val MAX_HELD = 64
        val CLOSED = MemoryGrant.Refused(RefusalReason.CLOSED, "Câmera fechada")
    }
}
