package com.elonext.poco.voice.benchmark

import com.elonext.poco.voice.TurnMetrics
import com.elonext.poco.voice.VoiceTurn
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.model.SecondPass
import kotlinx.serialization.Serializable

/** De onde vieram os números. Computador e emulador nunca são desempenho de POCO. */
@Serializable
public enum class MeasuredOn { PHYSICAL_POCO, OTHER_DEVICE, EMULATOR, COMPUTER }

@Serializable
public data class VoiceReport(
    val measuredOn: MeasuredOn,
    val device: String,
    val turns: Int,
    val outcomes: Map<String, Int>,
    val reasons: Map<VoiceReason, Int>,
    val secondPasses: Int,
    val lostSamples: Long,
    val retries: Int,
    val firstPartialMs: Percentiles,
    val endWaitMs: Percentiles,
    val finalMs: Percentiles,
    val actionMs: Percentiles,
    val speechToActionMs: Percentiles,
    val speechToVoiceMs: Percentiles,
    val processCpuMs: Percentiles = Percentiles.of(emptyList()),
    val reservedModelBytes: Percentiles = Percentiles.of(emptyList()),
    val failedAttempts: Percentiles = Percentiles.of(emptyList()),
)

/** Últimos turnos, só em memória e só com tempos e motivos: nem áudio, nem texto, nem nome de aplicativo. */
public class VoiceDiagnostics(private val measuredOn: MeasuredOn, private val device: String, private val size: Int = 200) {
    private class Entry(val kind: String, val reason: VoiceReason?, val metrics: TurnMetrics)
    private val entries = ArrayDeque<Entry>()

    init { require(size in 1..10_000) { "size=$size" } }

    @Synchronized public fun record(turn: VoiceTurn) {
        entries += Entry(turn.outcome.javaClass.simpleName, turn.reason, turn.metrics)
        if (entries.size > size) entries.removeFirst()
    }

    @Synchronized public fun clear(): Unit = entries.clear()

    @Synchronized public fun report(): VoiceReport {
        fun of(value: (TurnMetrics) -> Long?) = Percentiles.of(entries.mapNotNull { value(it.metrics)?.toDouble() })
        return VoiceReport(
            measuredOn, device, entries.size, entries.groupingBy { it.kind }.eachCount(), entries.mapNotNull { it.reason }.groupingBy { it }.eachCount(), entries.count { it.metrics.secondPass == SecondPass.USED },
            entries.sumOf { it.metrics.lostSamples }, entries.sumOf { (it.metrics.captureAttempts - 1).coerceAtLeast(0) + (it.metrics.recognitionAttempts - 1).coerceAtLeast(0) },
            of { it.firstPartialMs }, of { it.endWaitMs }, of { it.finalMs }, of { it.actionMs }, of { it.speechToActionMs }, of { it.speechToVoiceMs },
            of { it.processCpuMs }, of { it.reservedModelBytes },
            Percentiles.of(entries.map {
                val retries = (it.metrics.captureAttempts - 1).coerceAtLeast(0) + (it.metrics.recognitionAttempts - 1).coerceAtLeast(0)
                val failed = it.reason == VoiceReason.MICROPHONE || it.reason == VoiceReason.FAILED || it.metrics.voiceProblem != null
                retries.toDouble() + if (failed) 1 else 0
            }),
        )
    }
}
