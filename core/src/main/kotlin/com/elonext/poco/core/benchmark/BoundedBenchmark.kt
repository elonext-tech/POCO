package com.elonext.poco.core.benchmark

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineProvider
import kotlinx.serialization.Serializable

/** Onde a medição aconteceu. Só PHYSICAL_DEVICE pode ser citado como desempenho de um POCO. */
@Serializable
public enum class MeasurementEnvironment { PHYSICAL_DEVICE, EMULATOR, HOST_JVM, UNKNOWN }

@Serializable
public data class MeasurementContext(
    val environment: MeasurementEnvironment,
    val deviceModel: String,
    val systemBuild: String,
    val engineVersion: String,
    val conditions: Map<String, String> = emptyMap(),
    /** O aparelho medido foi identificado como POCO. */
    val isPoco: Boolean = false,
)

@Serializable
public data class Measurement(
    val name: String,
    val iterations: Int,
    /** Primeira execução, antes do aquecimento. */
    val coldNs: Long,
    val medianNs: Long,
    val p95Ns: Long,
    val minNs: Long,
    val maxNs: Long,
    val truncated: Boolean,
    val context: MeasurementContext,
) {
    val representsPhysicalPoco: Boolean get() = context.environment == MeasurementEnvironment.PHYSICAL_DEVICE && context.isPoco
}

public interface BenchmarkProvider : EngineProvider {
    /** Execução sob demanda; nunca é chamada pela inicialização. */
    public fun measure(name: String, block: () -> Unit): Measurement
}

/** Micro medição com teto de iterações e de tempo total. */
public class BoundedBenchmark(
    private val context: MeasurementContext,
    private val clock: EngineClock = EngineClock.System,
    private val warmup: Int = 20,
    private val iterations: Int = 200,
    private val budgetMs: Long = 1_000,
) : BenchmarkProvider {
    init {
        require(warmup in 0..1_000 && iterations in 5..5_000 && budgetMs in 1..5_000) { "Limites de medição inválidos" }
    }

    override fun measure(name: String, block: () -> Unit): Measurement {
        val start = clock.monotonicNs()
        fun exhausted() = clock.monotonicNs() - start >= budgetMs * 1_000_000
        fun once(): Long { val t = clock.monotonicNs(); block(); return clock.monotonicNs() - t }
        val cold = once()
        var i = 0
        while (i < warmup && !exhausted()) { block(); i++ }
        val samples = ArrayList<Long>(iterations)
        while (samples.size < iterations && (samples.isEmpty() || !exhausted())) samples += once()
        samples.sort()
        return Measurement(
            name, samples.size, cold,
            medianNs = percentile(samples, 50), p95Ns = percentile(samples, 95),
            minNs = samples.first(), maxNs = samples.last(),
            truncated = samples.size < iterations, context = context,
        )
    }

    public companion object {
        /** Percentil pelo método nearest-rank sobre lista ordenada. */
        public fun percentile(sorted: List<Long>, p: Int): Long {
            require(sorted.isNotEmpty() && p in 1..100)
            return sorted[(sorted.size * p + 99) / 100 - 1]
        }
    }
}
