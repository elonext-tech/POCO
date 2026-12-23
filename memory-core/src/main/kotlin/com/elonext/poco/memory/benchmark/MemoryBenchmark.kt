package com.elonext.poco.memory.benchmark

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.serialization.Serializable

@Serializable
public data class MemoryPercentiles(val samples: Int, val medianNs: Long, val p95Ns: Long)

/** Custo do próprio Smart RAM. Sempre rotulado com o ambiente: computador e emulador não são desempenho de POCO. */
@Serializable
public data class MemoryCostReport(
    val environment: MeasurementEnvironment,
    val sdk: Int,
    val limits: MemoryPercentiles,
    /** Reservar e devolver, com a leitura ainda recente. */
    val reserve: MemoryPercentiles,
    /** Comando local, que não consulta o Android. */
    val localCommand: MemoryPercentiles,
    /** Leitura do Android e reavaliação completa. */
    val refresh: MemoryPercentiles,
    val residentBeforeKb: Long?,
    val residentAfterKb: Long?,
)

public class MemoryBenchmark(
    private val controller: MemoryController,
    private val clock: EngineClock,
    private val environment: MeasurementEnvironment,
    private val residentKb: () -> Long? = { null },
) {
    public fun run(samples: Int): MemoryCostReport {
        require(samples in 1..100_000) { "samples=$samples" }
        val before = residentKb()
        val work = MemoryRequest("benchmark", 1L shl 20, TaskClass.CONVERSATION, MemoryKind.TENSOR)
        val command = MemoryRequest("benchmark", 64 * 1024, TaskClass.LOCAL_COMMAND, MemoryKind.TENSOR)
        return MemoryCostReport(
            environment, controller.state.value.capabilities.sdk,
            measure(samples) { controller.limits() }, measure(samples) { cycle(work) }, measure(samples) { cycle(command) },
            measure(minOf(samples, REFRESHES)) { controller.refresh() }, before, residentKb(),
        )
    }

    private fun cycle(request: MemoryRequest) { (controller.broker.tryReserve(request) as? MemoryGrant.Lease)?.close() }

    private inline fun measure(samples: Int, block: () -> Unit): MemoryPercentiles {
        val sorted = LongArray(samples) { val start = clock.monotonicNs(); block(); clock.monotonicNs() - start }.apply { sort() }
        return MemoryPercentiles(samples, sorted[(samples - 1) / 2], sorted[((samples * 95 + 99) / 100 - 1).coerceAtLeast(0)])
    }

    private companion object { const val REFRESHES = 200 }
}
