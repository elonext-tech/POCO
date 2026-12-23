package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.thermal.contracts.ThermalLimits

/**
 * Retira GPU e NPU conforme o nível ou por suspensão com prazo. Recebe o que já foi comprovado e preserva a ordem: não inclui
 * acelerador nem prefere um ao outro.
 */
public class AcceleratorGovernor(private val clock: EngineClock) {
    private val lock = Any()
    private var gpuUntilNs: Long? = null
    private var npuUntilNs: Long? = null

    /** O nível tirou os aceleradores e a recuperação ainda não terminou. */
    @Volatile internal var held: Boolean = false

    /** A CPU de referência é o último recurso e está sempre no resultado. */
    public fun allowed(proven: List<Backend>, limits: ThermalLimits): List<Backend> {
        val gpu = limits.gpuAllowed && !held && gpuSuspendedMs() == 0L
        val npu = limits.npuAllowed && !held && npuSuspendedMs() == 0L
        val kept = proven.filter {
            when (it) {
                Backend.GPU -> gpu
                Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK -> npu
                Backend.CPU_BASIC, Backend.CPU_OPTIMIZED, Backend.EXTERNAL -> true
            }
        }
        return if (Backend.CPU_BASIC in kept) kept else kept + Backend.CPU_BASIC
    }

    /** Suspende por [ms], até o máximo de 24 horas. Um pedido menor não encurta a suspensão em curso. */
    internal fun suspendGpu(ms: Long): Unit = synchronized(lock) { gpuUntilNs = extend(gpuUntilNs, ms) }
    internal fun suspendNpu(ms: Long): Unit = synchronized(lock) { npuUntilNs = extend(npuUntilNs, ms) }

    /** Tempo restante; 0 = não suspensa. */
    public fun gpuSuspendedMs(): Long = synchronized(lock) { remaining(gpuUntilNs) }
    public fun npuSuspendedMs(): Long = synchronized(lock) { remaining(npuUntilNs) }

    private fun extend(untilNs: Long?, ms: Long): Long? {
        if (ms <= remaining(untilNs)) return untilNs
        return clock.monotonicNs() + ms.coerceAtMost(MAX_MS) * 1_000_000
    }

    private fun remaining(untilNs: Long?): Long = if (untilNs == null) 0 else ceilMs(untilNs - clock.monotonicNs())

    private companion object { const val MAX_MS = 24 * 60 * 60 * 1_000L }
}
