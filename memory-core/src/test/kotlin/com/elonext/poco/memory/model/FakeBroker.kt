package com.elonext.poco.memory.model

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicLong

/** Orçamento simples, sem fila: conta reservas e denuncia devolução repetida. */
internal class FakeBroker(@Volatile var budget: Long = Long.MAX_VALUE) : MemoryBroker {
    private val lock = Any()
    private var used = 0L
    var peak = 0L
        private set
    val requests = ArrayList<MemoryRequest>()
    val leases = ArrayList<FakeLease>()
    val held: Long get() = synchronized(lock) { used }

    /** Enquanto existir, tryReserve recusa e reserve espera por ele. */
    @Volatile var queue: CompletableDeferred<Unit>? = null
    @Volatile var refusal: RefusalReason? = null

    /** Roda entre a concessão e a volta ao chamador. */
    @Volatile var onGranted: () -> Unit = {}

    inner class FakeLease(override val request: MemoryRequest) : MemoryGrant.Lease {
        override var bytes = request.bytes
            private set
        var closes = 0
        var committed = false

        override fun shrink(toBytes: Long) = synchronized(lock) {
            require(toBytes in 0..bytes)
            check(closes == 0)
            used -= bytes - toBytes
            bytes = toBytes
        }

        override fun commit() = synchronized(lock) { committed = true }
        override fun close() = synchronized(lock) { if (closes++ == 0) used -= bytes }
    }

    override fun tryReserve(request: MemoryRequest): MemoryGrant = if (queue != null) MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "fila") else grant(request)

    private fun grant(request: MemoryRequest): MemoryGrant {
        val lease = synchronized(lock) {
            refusal?.let { return MemoryGrant.Refused(it, "teste") }
            if (request.bytes > budget - used) return MemoryGrant.Refused(RefusalReason.OVER_BUDGET, "teste")
            used += request.bytes
            peak = maxOf(peak, used)
            requests += request
            FakeLease(request).also { leases += it }
        }
        onGranted()
        return lease
    }

    override suspend fun reserve(request: MemoryRequest, timeoutMs: Long): MemoryGrant {
        queue?.await()
        return grant(request)
    }

    /** Toda reserva foi devolvida, e nenhuma mais de uma vez. */
    fun assertSettled() {
        synchronized(lock) {
            check(used == 0L) { "$used bytes ainda reservados" }
            check(leases.all { it.closes == 1 }) { "devoluções: ${leases.map { it.closes }}" }
        }
    }
}

internal class TestClock : EngineClock {
    private val ns = AtomicLong(1_000)
    override fun wallMs(): Long = 1_700_000_000_000 + ns.get() / 1_000_000
    override fun monotonicNs(): Long = ns.get()
    fun advanceMs(ms: Long) { ns.addAndGet(ms * 1_000_000) }
}

internal fun limits(level: MemoryLevel = MemoryLevel.NORMAL, idleMs: Long = 60_000, cache: Long = 1L shl 30, context: Int = 100) =
    MemoryLimits(level, 1L shl 40, null, cache, 1, TaskClass.entries.toSet(), idleMs, context)
