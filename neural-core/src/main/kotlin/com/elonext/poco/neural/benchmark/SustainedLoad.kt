package com.elonext.poco.neural.benchmark

import com.elonext.poco.core.contracts.EngineClock
import kotlinx.serialization.Serializable

/** Leitura térmica; cada campo é null quando o aparelho não o informa. */
@Serializable
public data class ThermalReading(
    /** Temperatura da bateria. A do processador não é pública no Android. */
    val batteryCelsius: Double? = null,
    /** 0 (normal) a 6 (desligamento), na escala do Android. */
    val status: Int? = null,
    /** 1,0 é o limiar de redução severa de desempenho. */
    val headroom: Double? = null,
) {
    internal val tooHot: Boolean get() = (batteryCelsius ?: 0.0) >= MAX_BATTERY_CELSIUS || (status ?: 0) >= SEVERE

    private companion object { const val MAX_BATTERY_CELSIUS = 45.0; const val SEVERE = 3 }
}

/** null quando o ambiente não permite medir. */
public fun interface ThermalProbe { public fun read(): ThermalReading? }

/** Carga longa o bastante para o medidor da bateria e a temperatura responderem. */
@Serializable
public data class SustainedLoad(
    val durationMs: Long,
    val inferences: Long,
    /** Energia do aparelho inteiro, tela incluída; o consumo em repouso vem nas condições da medição. null sem medidor confiável. */
    val energyMwh: Double?,
    val averageMilliwatts: Double?,
    /** Quantas vezes o medidor avançou; com menos de 3 a resolução não basta e a energia fica null. */
    val energySteps: Int,
    /** Tempo por inferência no primeiro e no último quarto da carga: a diferença mostra a redução por calor. */
    val firstQuarterNs: Long,
    val lastQuarterNs: Long,
    val thermalBefore: ThermalReading?,
    val thermalAfter: ThermalReading?,
    val peakBatteryCelsius: Double?,
    val peakStatus: Int?,
    /** Interrompida por calor antes do prazo. */
    val stoppedByHeat: Boolean,
)

internal fun sustain(durationMs: Long, energy: EnergyProbe, thermal: ThermalProbe, clock: EngineClock, block: () -> Unit): SustainedLoad {
    val limit = durationMs * 1_000_000
    val before = thermal.read()
    val readings = mutableListOf(before)
    val perInference = ArrayList<Long>()
    var inferences = 0L
    var steps = 0
    val initial = energy.consumedMwh()
    var last = initial
    var hot = before?.tooHot == true
    val start = clock.monotonicNs()
    var now = start
    while (!hot && now - start < limit) {
        val blockStart = clock.monotonicNs()
        var runs = 0L
        do { block(); runs++; now = clock.monotonicNs() } while (now - blockStart < BLOCK_NS && now - start < limit)
        perInference += (now - blockStart) / runs
        inferences += runs
        // Uma leitura ausente, como o cabo ligado no meio, invalida a energia inteira.
        val consumed = energy.consumedMwh()
        last?.let { previous -> if (consumed != null && consumed > previous) steps++ }
        last = if (last == null) null else consumed
        thermal.read().let { readings += it; hot = it?.tooHot == true }
    }
    val elapsed = now - start
    val spent = if (initial != null && last != null) (last - initial).takeIf { it > 0 && steps >= MINIMUM_STEPS } else null
    val quarter = (perInference.size + 3) / 4
    return SustainedLoad(
        elapsed / 1_000_000, inferences, spent, spent?.let { it * 3.6e12 / elapsed }, steps,
        middle(perInference.take(quarter)), middle(perInference.takeLast(quarter)), before, readings.last(),
        readings.mapNotNull { it?.batteryCelsius }.maxOrNull(), readings.mapNotNull { it?.status }.maxOrNull(), hot,
    )
}

private fun middle(values: List<Long>): Long = if (values.isEmpty()) 0 else values.sorted()[(values.size - 1) / 2]

private const val BLOCK_NS = 1_000_000_000L
private const val MINIMUM_STEPS = 3
