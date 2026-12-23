package com.elonext.poco.instant.benchmark

import com.elonext.poco.core.benchmark.BoundedBenchmark
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.Stage
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.language.LanguageNormalizer
import kotlinx.serialization.Serializable

@Serializable
public data class StageLatency(val samples: Int, val p50Us: Double, val p95Us: Double, val p99Us: Double, val maxUs: Double)

@Serializable
public data class InstantMeasurement(
    val context: MeasurementContext,
    val iterations: Int,
    /** Motor novo, primeiro pedido, com a leitura do catálogo. É partida fria se nada do motor rodou antes neste processo. */
    val coldStartUs: Double,
    /** Motor novo com as classes já carregadas; mediana. */
    val warmStartUs: Double,
    val normalization: StageLatency,
    /** Etapas medidas dentro do motor. DISPATCH termina quando o Android aceita a ação; a espera pela prova fica em CONFIRMATION. Sem voz. */
    val stages: Map<Stage, StageLatency>,
    val total: StageLatency,
    /** Pico de memória residente do processo inteiro, em KB; null onde o sistema não informa. */
    val peakResidentKb: Long?,
    val failures: Int,
) {
    val representsPhysicalPoco: Boolean get() = context.environment == com.elonext.poco.core.benchmark.MeasurementEnvironment.PHYSICAL_DEVICE && context.isPoco
}

/** Mede só sob demanda. [create] monta um motor novo; quem chama garante que os comandos escolhidos podem rodar de verdade. */
public class InstantBenchmark(
    private val context: MeasurementContext,
    private val create: () -> InstantEngine,
    private val clock: EngineClock = EngineClock.System,
    private val peakResidentKb: () -> Long? = { null },
) {
    /** [lookups] são pedidos de aplicativos ausentes: percorrem o catálogo inteiro, medem a resolução e não abrem nada. */
    public suspend fun run(commands: List<String>, rounds: Int = 50, lookups: List<String> = emptyList()): InstantMeasurement {
        require(commands.isNotEmpty() && rounds in 1..1_000) { "Medição vazia ou longa demais" }
        val cold = start(commands.first())
        val warm = List(WARM_STARTS) { start(commands.first()) }.sorted()
        val stages = Stage.entries.associateWith { ArrayList<Long>() }
        val totals = ArrayList<Long>()
        val normalization = ArrayList<Long>()
        var failures = 0
        create().use { engine ->
            repeat(rounds + WARMUP) { round ->
                for (text in commands + lookups) {
                    val from = clock.monotonicNs()
                    LanguageNormalizer.normalize(text)
                    val normalized = clock.monotonicNs() - from
                    // Sem isto a segunda volta mediria só o cache.
                    engine.forget()
                    val result = engine.handle(InstantRequest(text))
                    if (round < WARMUP) continue
                    normalization += normalized
                    totals += result.totalNs
                    result.stagesNs.forEach { (stage, ns) -> stages.getValue(stage) += ns }
                    if (if (text in lookups) result.error?.reason != ActionReason.APP_NOT_INSTALLED else result.state !in DONE) failures++
                }
            }
        }
        return InstantMeasurement(
            context, rounds * (commands.size + lookups.size), cold / 1e3, warm[warm.size / 2] / 1e3, latency(normalization),
            stages.filterValues { it.isNotEmpty() }.mapValues { latency(it.value) }, latency(totals), peakResidentKb(), failures,
        )
    }

    private suspend fun start(text: String): Long {
        val from = clock.monotonicNs()
        create().use { it.handle(InstantRequest(text)); return clock.monotonicNs() - from }
    }

    private fun latency(samples: MutableList<Long>): StageLatency {
        samples.sort()
        fun us(p: Int) = BoundedBenchmark.percentile(samples, p) / 1e3
        return StageLatency(samples.size, us(50), us(95), us(99), samples.last() / 1e3)
    }

    private companion object {
        const val WARMUP = 5
        const val WARM_STARTS = 5
        val DONE = setOf(InstantState.DONE, InstantState.DISPATCHED)
    }
}
