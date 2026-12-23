package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import com.elonext.poco.thermal.contracts.Reduction
import com.elonext.poco.thermal.contracts.ThermalRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InferenceOptimizerTest {
    private var level = ThermalRisk.NORMAL
    private val optimizer = InferenceOptimizer { ThermalProfile.of(NeuralProfile.F).limits(level) }
    private val every = InferenceKnob.entries.toSet()
    private val full = InferenceTuning(8, 16, 4096, 1024, 2000, 8, WorkPriority.CRITICAL)

    @Test fun `todos os parametros caem no nivel elevado e sao relatados`() {
        level = ThermalRisk.ELEVATED
        val out = optimizer.tune(full, every)
        assertEquals(InferenceTuning(1, 2, 2048, 512, 800, 2, WorkPriority.USER_VISIBLE), out.tuning)
        assertEquals(every, out.reductions.map { it.knob }.toSet())
        assertEquals(setOf(InferenceKnob.CONTEXT, InferenceKnob.GENERATION, InferenceKnob.MODEL_SIZE), out.reductions.filter { it.changesAnswer }.map { it.knob }.toSet())
        assertTrue(Reduction(InferenceKnob.CONTEXT, "4096", "2048", ThermalRisk.ELEVATED, true) in out.reductions)
        assertTrue(out.mustInform)
    }

    @Test fun `ausente continua ausente`() {
        level = ThermalRisk.EMERGENCY
        val out = optimizer.tune(InferenceTuning(), every)
        assertEquals(InferenceTuning(), out.tuning)
        assertTrue(out.reductions.isEmpty())
    }

    @Test fun `so mexe no que o motor suporta`() {
        level = ThermalRisk.CRITICAL
        assertEquals(full, optimizer.tune(full, emptySet()).tuning)
        val out = optimizer.tune(full, setOf(InferenceKnob.THREADS))
        assertEquals(full.copy(threads = 1), out.tuning)
        assertFalse(out.mustInform)
    }

    @Test fun `nunca passa do pedido nem cai abaixo de um`() {
        for (risk in ThermalRisk.entries) for (value in listOf(1, 2, 3, 100, Int.MAX_VALUE)) {
            level = risk
            val t = optimizer.tune(InferenceTuning(value, value, value, value, value, value), every).tuning
            for (it in listOf(t.threads, t.batch, t.contextTokens, t.maxOutputTokens, t.modelMemoryMb, t.concurrency)) assertTrue("$risk $value $it", it!! in 1..value)
        }
    }

    @Test fun `prioridade nunca sobe`() {
        for (risk in ThermalRisk.entries) for (priority in WorkPriority.entries) {
            level = risk
            assertTrue(optimizer.tune(InferenceTuning(priority = priority), every).tuning.priority!! >= priority)
        }
    }
}
