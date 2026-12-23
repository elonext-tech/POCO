package com.elonext.poco.memory.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemorySample

/** Só deixa passar leitura possível e recente: decidir com dado velho ou absurdo é pior do que admitir que não se sabe. */
public class SampleGate(private val clock: EngineClock, private val maxAgeMs: Long = 90_000) {
    private val lock = Any()
    private var last: MemorySample? = null
    private var broken = false

    init { require(maxAgeMs > 0) { "maxAgeMs=$maxAgeMs" } }

    /** A última leitura recebida era impossível; volta a false na próxima aceita. */
    public val inconsistent: Boolean get() = synchronized(lock) { broken }

    public fun accept(sample: MemorySample): Boolean {
        val now = clock.monotonicNs()
        return synchronized(lock) {
            val previous = last
            when {
                sample.atNs > now || impossible(sample) -> { broken = true; false }
                // Resposta atrasada de outra thread: não é defeito da leitura, só não vale mais.
                previous != null && sample.atNs < previous.atNs -> false
                else -> { last = sample; broken = false; true }
            }
        }
    }

    /** null quando não há leitura ou ela venceu. */
    public fun current(): MemorySample? = synchronized(lock) { last }?.takeUnless(::expired)

    /** Houve leitura, mas ela venceu. Sem nenhuma leitura é false: isso é ausência, não atraso. */
    public fun stale(): Boolean = synchronized(lock) { last }?.let(::expired) ?: false

    private fun expired(sample: MemorySample) = clock.monotonicNs() - sample.atNs > maxAgeMs * 1_000_000

    private fun impossible(s: MemorySample): Boolean {
        val physical = s.physicalBytes
        val available = s.availableBytes
        val threshold = s.thresholdBytes
        return physical == 0L || threshold == 0L ||
            listOf(
                physical, available, threshold, s.swapTotalBytes, s.swapFreeBytes, s.javaUsedBytes, s.javaMaxBytes,
                s.nativeAllocatedBytes, s.pssBytes, s.rssBytes, s.sharedBytes,
            ).any { it != null && it < 0 } ||
            (physical != null && ((available != null && available > physical) || (threshold != null && threshold > physical)))
    }
}
