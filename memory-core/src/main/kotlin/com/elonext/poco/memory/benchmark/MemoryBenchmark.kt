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

/** Memória do processo num instante. Campo que o sistema não informa fica vazio. */
@Serializable
public data class ProcessMemory(val pssKb: Long?, val rssKb: Long?, val javaUsedKb: Long?, val nativeKb: Long?)

/** Ciclos completos de um modelo: carregar, primeira execução, execuções seguintes e descarregar. */
@Serializable
public data class ModelCycleReport(
    val environment: MeasurementEnvironment,
    val cycles: Int,
    val load: MemoryPercentiles,
    /** Primeira execução depois de cada carga. */
    val cold: MemoryPercentiles,
    val warm: MemoryPercentiles,
    val unload: MemoryPercentiles,
    val before: ProcessMemory,
    /** O maior valor de cada campo, com o modelo carregado e já usado. */
    val peak: ProcessMemory,
    /** Depois do primeiro ciclo e do último: a diferença entre os dois mostra crescimento contínuo. */
    val afterFirst: ProcessMemory,
    val afterLast: ProcessMemory,
    val heldBytesAfter: Long,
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

    /**
     * [load] abre o modelo, [use] executa uma vez e [unload] fecha. A memória vem de [MemoryController.measure]; para uma leitura
     * por etapa, crie o controlador com `processSampleGapMs = 0`.
     */
    public suspend fun <T> model(cycles: Int, warmRuns: Int, load: suspend () -> T, use: suspend (T) -> Unit, unload: suspend (T) -> Unit): ModelCycleReport {
        require(cycles in 1..10_000 && warmRuns in 1..10_000) { "cycles=$cycles warmRuns=$warmRuns" }
        val times = List(4) { ArrayList<Long>() }
        val before = process()
        var peak = ProcessMemory(null, null, null, null)
        var first = before
        repeat(cycles) { n ->
            val start = clock.monotonicNs()
            val model = load()
            var opened = clock.monotonicNs()
            times[0] += opened - start
            try {
                repeat(warmRuns + 1) { run ->
                    opened = clock.monotonicNs()
                    use(model)
                    times[if (run == 0) 1 else 2] += clock.monotonicNs() - opened
                }
                peak = highest(peak, process())
            } finally {
                val closing = clock.monotonicNs()
                unload(model)
                times[3] += clock.monotonicNs() - closing
            }
            if (n == 0) first = process()
        }
        val (loads, cold, warm, unloads) = times.map { percentiles(it.toLongArray()) }
        return ModelCycleReport(environment, cycles, loads, cold, warm, unloads, before, peak, first, process(), controller.allocations.heldBytes)
    }

    private fun process() = controller.measure().let { ProcessMemory(it.pssBytes.kb(), it.rssBytes.kb(), it.javaUsedBytes.kb(), it.nativeAllocatedBytes.kb()) }

    private fun Long?.kb() = this?.div(1024)

    private fun highest(a: ProcessMemory, b: ProcessMemory): ProcessMemory {
        fun top(x: Long?, y: Long?) = listOfNotNull(x, y).maxOrNull()
        return ProcessMemory(top(a.pssKb, b.pssKb), top(a.rssKb, b.rssKb), top(a.javaUsedKb, b.javaUsedKb), top(a.nativeKb, b.nativeKb))
    }

    private fun cycle(request: MemoryRequest) { (controller.broker.tryReserve(request) as? MemoryGrant.Lease)?.close() }

    private inline fun measure(samples: Int, block: () -> Unit): MemoryPercentiles {
        return percentiles(LongArray(samples) { val start = clock.monotonicNs(); block(); clock.monotonicNs() - start })
    }

    private fun percentiles(sorted: LongArray): MemoryPercentiles {
        val samples = sorted.size
        sorted.sort()
        return MemoryPercentiles(samples, sorted[(samples - 1) / 2], sorted[((samples * 95 + 99) / 100 - 1).coerceAtLeast(0)])
    }

    private companion object { const val REFRESHES = 200 }
}
