package com.elonext.poco.memory.sensing

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLevel.CRITICAL
import com.elonext.poco.memory.contracts.MemoryLevel.ELEVATED
import com.elonext.poco.memory.contracts.MemoryLevel.MODERATE
import com.elonext.poco.memory.contracts.MemoryLevel.NORMAL
import com.elonext.poco.memory.contracts.MemoryLevel.UNKNOWN
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.PressureReason
import com.elonext.poco.memory.contracts.PressureStep
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.TrimKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SensingTest {
    private class Clock(var ms: Long = 1_000) : EngineClock {
        override fun wallMs() = ms
        override fun monotonicNs() = ms * 1_000_000
    }

    private val clock = Clock()
    private val mb = 1024L * 1024

    private fun sample(available: Long? = 4000 * mb, physical: Long? = 8000 * mb, threshold: Long? = 400 * mb, atMs: Long = clock.ms) =
        MemorySample(atMs * 1_000_000, physicalBytes = physical, availableBytes = available, thresholdBytes = threshold, lowMemory = false)

    // --- SampleGate ---

    @Test fun `leitura vence depois do prazo e so entao`() {
        val gate = SampleGate(clock, 100)
        assertNull(gate.current())
        assertFalse("ausência não é atraso", gate.stale())
        assertTrue(gate.accept(sample()))
        clock.ms += 100
        assertNotNull(gate.current())
        clock.ms += 1
        assertNull(gate.current())
        assertTrue(gate.stale())
    }

    @Test fun `resposta fora de ordem e recusada sem marcar inconsistencia`() {
        val gate = SampleGate(clock)
        val newest = sample()
        assertTrue(gate.accept(newest))
        assertFalse(gate.accept(sample(atMs = clock.ms - 1)))
        assertFalse(gate.inconsistent)
        assertSame(newest, gate.current())
    }

    @Test fun `campo impossivel derruba a leitura e a proxima boa recupera`() {
        val impossible = listOf(
            sample(available = 9000 * mb), sample(available = -1), sample(physical = 0, available = null), sample(physical = -1),
            sample(threshold = 0), sample(threshold = 9000 * mb), sample(atMs = clock.ms + 1), sample().copy(swapFreeBytes = -1),
            sample().copy(pssBytes = -1), sample().copy(javaUsedBytes = -1),
        )
        for (bad in impossible) {
            val gate = SampleGate(clock)
            assertFalse("$bad", gate.accept(bad))
            assertTrue("$bad", gate.inconsistent)
            assertNull(gate.current())
            assertTrue(gate.accept(sample()))
            assertFalse(gate.inconsistent)
        }
    }

    @Test fun `campo ausente nao e impossivel`() = assertTrue(SampleGate(clock).accept(MemorySample(clock.monotonicNs())))

    // --- PressureClassifier ---

    private fun level(s: MemorySample?, trim: TrimKind? = null) = PressureClassifier.assess(s, trim).level

    @Test fun `margens sobre o limite do Android`() {
        assertEquals(CRITICAL, level(sample(400 * mb, 4000 * mb)))
        assertEquals(ELEVATED, level(sample(600 * mb, 4000 * mb)))
        assertEquals(MODERATE, level(sample(1000 * mb, 4000 * mb)))
        assertEquals(NORMAL, level(sample(1000 * mb + 1, 4000 * mb)))
        assertEquals(CRITICAL, level(sample().copy(lowMemory = true)))
        assertEquals(CRITICAL, level(MemorySample(0, lowMemory = true)))
    }

    @Test fun `fracao da RAM fisica`() {
        assertEquals(ELEVATED, level(sample(800 * mb, 10_000 * mb, 100 * mb)))
        assertEquals(MODERATE, level(sample(1500 * mb, 10_000 * mb, 100 * mb)))
        assertEquals(NORMAL, level(sample(1600 * mb, 10_000 * mb, 100 * mb)))
    }

    @Test fun `heap Java so conta com uso e maximo`() {
        fun heap(used: Long?, max: Long?) = level(sample().copy(javaUsedBytes = used, javaMaxBytes = max))
        assertEquals(NORMAL, heap(89, 100))
        assertEquals(ELEVATED, heap(90, 100))
        assertEquals(CRITICAL, heap(97, 100))
        assertEquals(NORMAL, heap(97, null))
        assertEquals(NORMAL, heap(null, 100))
    }

    @Test fun `aviso do Android eleva e interface oculta nao`() {
        val expected = mapOf(
            TrimKind.UI_HIDDEN to NORMAL, TrimKind.BACKGROUND to NORMAL, TrimKind.RUNNING_MODERATE to MODERATE,
            TrimKind.RUNNING_LOW to ELEVATED, TrimKind.RUNNING_CRITICAL to CRITICAL, TrimKind.BACKGROUND_PRESSURE to ELEVATED,
        )
        assertEquals(expected, TrimKind.entries.associateWith { level(sample(), it) })
    }

    @Test fun `sem leitura confiavel nunca e normal e aviso mais grave prevalece`() {
        val good = sample()
        assertEquals(listOf(PressureReason.NO_READING), PressureClassifier.assess(null, null).reasons)
        assertEquals(listOf(PressureReason.STALE), PressureClassifier.assess(good, null, stale = true).reasons)
        assertEquals(listOf(PressureReason.INCONSISTENT), PressureClassifier.assess(good, null, inconsistent = true).reasons)
        for (s in listOf(null, sample(available = null), sample(threshold = null))) {
            assertEquals(UNKNOWN, level(s))
            assertEquals(UNKNOWN, level(s, TrimKind.UI_HIDDEN))
            assertEquals(CRITICAL, level(s, TrimKind.RUNNING_CRITICAL))
        }
        assertEquals(UNKNOWN, PressureClassifier.assess(good, null, stale = true).level)
        assertEquals(UNKNOWN, PressureClassifier.assess(good, null, inconsistent = true).level)
    }

    @Test fun `menos memoria nunca reduz o nivel e swap nao conta`() {
        var last = NORMAL.severity
        for (available in 8000L downTo 0L) {
            val now = level(sample(available * mb))
            assertTrue("$available MB", now.severity >= last)
            assertEquals(now, level(sample(available * mb).copy(swapTotalBytes = 16_000 * mb, swapFreeBytes = 16_000 * mb)))
            last = now.severity
        }
        assertEquals(CRITICAL.severity, last)
    }

    // --- PressureStateMachine ---

    private val machine = PressureStateMachine(clock, 100)

    @Test fun `comeca desconhecido e aceita normal direto`() {
        assertEquals(UNKNOWN, machine.level)
        assertEquals(PressureStep(NORMAL, UNKNOWN, changed = true, held = false), machine.update(NORMAL))
    }

    @Test fun `sobe na hora e desce um nivel por espera completa`() {
        machine.update(NORMAL)
        assertEquals(PressureStep(CRITICAL, NORMAL, changed = true, held = false), machine.update(CRITICAL))
        assertEquals(PressureStep(CRITICAL, CRITICAL, changed = false, held = true), machine.update(NORMAL))
        assertEquals(100L, machine.holdRemainingMs())
        clock.ms += 99
        assertEquals(CRITICAL, machine.update(NORMAL).level)
        assertEquals(1L, machine.holdRemainingMs())
        clock.ms += 1
        assertEquals(PressureStep(ELEVATED, CRITICAL, changed = true, held = true), machine.update(NORMAL))
        assertEquals(ELEVATED, machine.update(NORMAL).level)
        clock.ms += 100
        assertEquals(MODERATE, machine.update(NORMAL).level)
        clock.ms += 100
        assertEquals(PressureStep(NORMAL, MODERATE, changed = true, held = false), machine.update(NORMAL))
        assertNull(machine.holdRemainingMs())
    }

    @Test fun `recaida zera a espera`() {
        machine.update(ELEVATED)
        machine.update(NORMAL)
        clock.ms += 99
        machine.update(ELEVATED)
        clock.ms += 1
        assertEquals(ELEVATED, machine.update(NORMAL).level)
        assertEquals(100L, machine.holdRemainingMs())
    }

    @Test fun `perder a leitura mantem nivel alto e zera a espera`() {
        for (high in listOf(ELEVATED, CRITICAL)) {
            val m = PressureStateMachine(clock, 100)
            m.update(high)
            m.update(NORMAL)
            clock.ms += 1_000
            assertEquals(PressureStep(high, high, changed = false, held = true), m.update(UNKNOWN))
            assertNull(m.holdRemainingMs())
            assertEquals(high, m.update(NORMAL).level)
        }
    }

    @Test fun `moderado sem leitura vira desconhecido so depois da espera`() {
        machine.update(MODERATE)
        assertEquals(MODERATE, machine.update(UNKNOWN).level)
        clock.ms += 100
        assertEquals(UNKNOWN, machine.update(UNKNOWN).level)
    }

    @Test fun `pausa nao conta como estabilidade`() {
        machine.update(CRITICAL)
        machine.update(NORMAL)
        machine.pause()
        assertNull(machine.holdRemainingMs())
        clock.ms += 1_000
        assertEquals(CRITICAL, machine.update(NORMAL).level)
    }

    // --- SamplingPlanner ---

    @Test fun `repouso normal nao agenda leitura`() {
        assertNull(SamplingPlanner.nextMs(NORMAL, 0, null))
        assertNotNull(SamplingPlanner.nextMs(NORMAL, 1, null))
    }

    @Test fun `mais grave le mais vezes e nunca abaixo do minimo`() {
        val waits = MemoryLevel.entries.sortedBy { it.severity }.map { SamplingPlanner.nextMs(it, 1, null)!! }
        assertEquals(waits.sortedDescending(), waits)
        assertEquals(SamplingPlanner.MIN_MS, SamplingPlanner.nextMs(CRITICAL, 0, 0))
        assertEquals(3_000L, SamplingPlanner.nextMs(ELEVATED, 0, 3_000))
        assertTrue("a leitura não pode vencer entre duas amostras", waits.max() < 90_000)
    }

    // --- ProcessSampler ---

    @Test fun `PSS respeita o intervalo e a repeticao mantem a hora original`() {
        val depths = mutableListOf<SampleDepth>()
        val platform = object : MemoryPlatform {
            override fun capabilities(): MemoryCapabilities = error("não usado")
            override fun sample(depth: SampleDepth): MemorySample { depths += depth; return MemorySample(clock.monotonicNs(), pssBytes = 1) }
            override fun listen(listener: (MemorySignal) -> Unit): AutoCloseable? = null
            override fun exits(): List<ProcessExit> = emptyList()
            override fun close() = Unit
        }
        val sampler = ProcessSampler(platform, clock, 100)
        val first = sampler.measure()
        clock.ms += 99
        assertSame(first, sampler.measure())
        clock.ms += 1
        assertEquals(clock.monotonicNs(), sampler.measure().atNs)
        assertEquals(listOf(SampleDepth.PROCESS, SampleDepth.PROCESS), depths)
    }
}
