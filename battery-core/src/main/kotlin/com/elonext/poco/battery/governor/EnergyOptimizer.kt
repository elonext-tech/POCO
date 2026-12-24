package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.EnergyReduction
import com.elonext.poco.battery.contracts.EnergyTuning
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning

/** Reduz os parâmetros de uma inferência ao que a bateria permite e relata cada redução. Aceita o resultado do pilar 04 como entrada. */
public class EnergyOptimizer(private val limits: () -> EnergyLimits) {
    public fun tune(requested: InferenceTuning, supported: Set<InferenceKnob>): EnergyTuning {
        val limits = limits()
        val reductions = mutableListOf<EnergyReduction>()

        fun <T : Any> apply(knob: InferenceKnob, value: T?, changesAnswer: Boolean, reduce: (T) -> T): T? {
            if (value == null || knob !in supported) return value
            val reduced = reduce(value)
            if (reduced != value) reductions += EnergyReduction(knob, value.toString(), reduced.toString(), limits.level, changesAnswer)
            return reduced
        }

        val tuning = InferenceTuning(
            threads = apply(InferenceKnob.THREADS, requested.threads, false) { minOf(it, limits.maxThreads) },
            batch = apply(InferenceKnob.BATCH, requested.batch, false) { minOf(it, limits.maxBatch) },
            contextTokens = apply(InferenceKnob.CONTEXT, requested.contextTokens, true) { percentOf(it, limits.contextPercent) },
            maxOutputTokens = apply(InferenceKnob.GENERATION, requested.maxOutputTokens, true) { percentOf(it, limits.generationPercent) },
            modelMemoryMb = apply(InferenceKnob.MODEL_SIZE, requested.modelMemoryMb, true) { percentOf(it, limits.memoryPercent) },
            concurrency = apply(InferenceKnob.CONCURRENCY, requested.concurrency, false) { minOf(it, limits.maxConcurrency) },
            // Com pouca bateria, inferência não disputa a vez com os comandos rápidos, únicos donos de CRITICAL.
            priority = apply(InferenceKnob.PRIORITY, requested.priority, false) {
                if (it == WorkPriority.CRITICAL && limits.level.severity >= EnergyLevel.LOW.severity) WorkPriority.USER_VISIBLE else it
            },
        )
        return EnergyTuning(tuning, reductions)
    }
}
