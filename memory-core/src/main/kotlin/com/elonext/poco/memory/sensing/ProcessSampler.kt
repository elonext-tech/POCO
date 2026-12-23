package com.elonext.poco.memory.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.SampleDepth

/**
 * PSS e RSS só a pedido e com intervalo mínimo, porque o kernel percorre todos os mapas do processo. Dentro do intervalo devolve a
 * leitura anterior com o [MemorySample.atNs] original, para que ninguém a tome por nova.
 */
public class ProcessSampler(private val platform: MemoryPlatform, private val clock: EngineClock, private val minIntervalMs: Long = 10_000) {
    private val lock = Any()
    private var last: MemorySample? = null
    private var startedNs = 0L

    init { require(minIntervalMs >= 0) { "minIntervalMs=$minIntervalMs" } }

    public fun measure(): MemorySample {
        val now = clock.monotonicNs()
        synchronized(lock) {
            last?.takeIf { now - startedNs in 0 until minIntervalMs * 1_000_000 }?.let { return it }
            startedNs = now
        }
        val sample = platform.sample(SampleDepth.PROCESS)
        synchronized(lock) { if ((last?.atNs ?: Long.MIN_VALUE) <= sample.atNs) last = sample }
        return sample
    }
}
