package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import com.elonext.poco.thermal.contracts.Reduction
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.TunedInference

/** Reduz os parâmetros de uma inferência ao que o nível permite e relata cada redução. */
public class InferenceOptimizer(private val limits: () -> ThermalLimits) {
    public fun tune(requested: InferenceTuning, supported: Set<InferenceKnob>): TunedInference {
        val limits = limits()
        val reductions = mutableListOf<Reduction>()

        fun <T : Any> apply(knob: InferenceKnob, value: T?, changesAnswer: Boolean, reduce: (T) -> T): T? {
            if (value == null || knob !in supported) return value
            val reduced = reduce(value)
            if (reduced != value) reductions += Reduction(knob, value.toString(), reduced.toString(), limits.risk, changesAnswer)
            return reduced
        }
        fun percent(value: Int, percent: Int) = percentOf(value.toLong(), percent).toInt()

        val tuning = InferenceTuning(
            threads = apply(InferenceKnob.THREADS, requested.threads, false) { minOf(it, limits.maxThreads) },
            batch = apply(InferenceKnob.BATCH, requested.batch, false) { minOf(it, limits.maxBatch) },
            contextTokens = apply(InferenceKnob.CONTEXT, requested.contextTokens, true) { percent(it, limits.contextPercent) },
            maxOutputTokens = apply(InferenceKnob.GENERATION, requested.maxOutputTokens, true) { percent(it, limits.generationPercent) },
            modelMemoryMb = apply(InferenceKnob.MODEL_SIZE, requested.modelMemoryMb, true) { percent(it, limits.memoryPercent) },
            concurrency = apply(InferenceKnob.CONCURRENCY, requested.concurrency, false) { minOf(it, limits.maxConcurrency) },
            // Com o aparelho quente, inferência não disputa a vez com os comandos rápidos, únicos donos de CRITICAL.
            priority = apply(InferenceKnob.PRIORITY, requested.priority, false) {
                if (it == WorkPriority.CRITICAL && limits.risk.severity >= ThermalRisk.MODERATE.severity) WorkPriority.USER_VISIBLE else it
            },
        )
        return TunedInference(tuning, reductions)
    }
}
