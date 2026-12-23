package com.elonext.poco.thermal.benchmark

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.HeavyOutcome
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.ThermalSnapshot
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable

@Serializable
public data class Percentiles(val samples: Int, val medianNs: Long, val p95Ns: Long)

/** Custo do próprio Thermal Control. */
@Serializable
public data class MonitorCost(
    val limits: Percentiles,
    /** Reavaliação completa pedida pelo aplicativo, com as consultas que o intervalo mínimo permitir. */
    val refresh: Percentiles,
)

@Serializable
public data class SustainedRun(
    val environment: MeasurementEnvironment,
    val durationMs: Long,
    val completed: Long,
    val refused: Long,
    val interrupted: Long,
    val maxSimultaneous: Int,
    val latency: Percentiles,
    /** Mediana por bloco no primeiro e no último quarto: a diferença mostra a perda de desempenho sustentado. */
    val firstQuarterNs: Long,
    val lastQuarterNs: Long,
    val peakMemoryKb: Long?,
    val levelsSeen: List<ThermalRisk>,
    /** Só em aparelho físico; null em qualquer outro ambiente ou sem medidor. */
    val energyMwh: Double?,
    val batteryCelsiusBefore: Double?,
    val batteryCelsiusAfter: Double?,
    val headroomPeak: Float?,
)

@Serializable
public data class ThermalBenchmarkReport(
    val environment: MeasurementEnvironment,
    val sdk: Int,
    val monitor: MonitorCost,
    val sustained: SustainedRun,
    /** Tempo até o orçamento cheio no nível normal; null quando não houve aquecimento ou o prazo acabou antes. */
    val recoveryMs: Long?,
)

/** Mede com carga fornecida por quem chama. Resultado de computador ou emulador nunca traz temperatura nem energia. */
public class ThermalBenchmark(
    private val controller: ThermalController,
    private val clock: EngineClock,
    private val environment: MeasurementEnvironment,
    private val memoryKb: () -> Long? = { null },
    private val consumedMwh: () -> Double? = { null },
) {
    private val physical = environment == MeasurementEnvironment.PHYSICAL_DEVICE

    public suspend fun run(durationMs: Long, workers: Int, recoveryLimitMs: Long, block: () -> Unit): ThermalBenchmarkReport {
        val monitor = monitorCost(MONITOR_SAMPLES)
        val sustained = sustained(durationMs, workers, block)
        return ThermalBenchmarkReport(environment, controller.state.value.capabilities.sdk, monitor, sustained, recovery(recoveryLimitMs))
    }

    public fun monitorCost(samples: Int): MonitorCost = MonitorCost(
        percentiles(List(samples) { timed { controller.limits() } }),
        percentiles(List(samples) { timed { controller.refresh() } }),
    )

    /** Repete [block] pelo caminho normal do pilar: coordenador, pausas entre blocos e proteção de emergência. */
    public suspend fun sustained(durationMs: Long, workers: Int, block: () -> Unit): SustainedRun = coroutineScope {
        require(durationMs > 0 && workers in 1..8) { "Medição inválida" }
        val lock = Any()
        val times = ArrayList<Long>()
        val levels = LinkedHashSet<ThermalRisk>()
        var refused = 0L; var interrupted = 0L; var now = 0; var most = 0
        var memory: Long? = null; var hottest: Float? = null
        val before = controller.state.value.readings.batteryCelsius
        val energy = if (physical) consumedMwh() else null
        val start = clock.monotonicNs()
        val end = start + durationMs * 1_000_000
        List(workers) { worker ->
            async {
                while (clock.monotonicNs() < end) {
                    val outcome = controller.heavy(ResourceRequest("benchmark-$worker", setOf(ThermalResource.CPU_HEAVY), WorkPriority.USER_VISIBLE), WAIT_MS) {
                        synchronized(lock) { now++; most = maxOf(most, now) }
                        try { timed(block) } finally { synchronized(lock) { now-- } }
                    }
                    val state = controller.state.value
                    synchronized(lock) {
                        levels += state.level
                        hottest = listOfNotNull(hottest, state.readings.headroom, state.readings.forecast).maxOrNull()
                        when (outcome) {
                            is HeavyOutcome.Done -> { times += outcome.value; if (times.size % MEMORY_EVERY == 1) memory = listOfNotNull(memory, memoryKb()).maxOrNull() }
                            is HeavyOutcome.Refused -> refused++
                            is HeavyOutcome.Interrupted -> interrupted++
                        }
                    }
                    if (outcome is HeavyOutcome.Done) controller.cpu.pause() else kotlinx.coroutines.delay(REFUSED_WAIT_MS)
                    yield()
                }
            }
        }.awaitAll()
        val spent = if (physical) consumedMwh()?.let { last -> energy?.let { (last - it).takeIf { d -> d > 0 } } } else null
        val quarter = (times.size + 3) / 4
        SustainedRun(
            environment, (clock.monotonicNs() - start) / 1_000_000, times.size.toLong(), refused, interrupted, most, percentiles(times),
            percentiles(times.take(quarter)).medianNs, percentiles(times.takeLast(quarter)).medianNs, memory, levels.toList(), spent,
            before.takeIf { physical }, controller.state.value.readings.batteryCelsius.takeIf { physical }, hottest.takeIf { physical },
        )
    }

    /** Tempo até o nível normal com orçamento cheio, por evento. null se já estava assim: sem aquecimento não há recuperação. */
    public suspend fun recovery(limitMs: Long): Long? {
        if (full(controller.state.value)) return null
        val start = clock.monotonicNs()
        return withTimeoutOrNull(limitMs) {
            controller.state.first(::full)
            (clock.monotonicNs() - start) / 1_000_000
        }
    }

    private fun full(state: ThermalSnapshot) = state.level == ThermalRisk.NORMAL && !state.recovery.active

    private inline fun timed(block: () -> Unit): Long { val start = clock.monotonicNs(); block(); return clock.monotonicNs() - start }

    private fun percentiles(values: List<Long>): Percentiles {
        val sorted = values.sorted()
        return if (sorted.isEmpty()) Percentiles(0, 0, 0) else Percentiles(sorted.size, sorted[(sorted.size - 1) / 2], sorted[((sorted.size * 95 + 99) / 100 - 1).coerceAtLeast(0)])
    }

    private companion object {
        const val MONITOR_SAMPLES = 200
        const val WAIT_MS = 5_000L
        const val REFUSED_WAIT_MS = 500L
        const val MEMORY_EVERY = 50
    }
}
