package com.elonext.poco.neural

import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.benchmark.EnergyProbe
import com.elonext.poco.neural.benchmark.MemoryProbe
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.ProcMemoryProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeuralBenchmarkTest {
    private val host = MeasurementContext(MeasurementEnvironment.HOST_JVM, "", "", NeuralInfo.VERSION)

    @Test fun `mede tudo e identifica o ambiente`() {
        val cpu = FakeBackend(Backend.CPU_OPTIMIZED, openDelayMs = 2)
        val m = NeuralBenchmark(host, iterations = 50).measure(identity(), cpu)
        assertTrue(m.loadNs >= 2_000_000 && m.firstNs > 0 && m.medianNs > 0 && m.p95Ns >= m.medianNs && m.releaseNs >= 0 && m.inferencesPerSecond > 0)
        assertEquals(50, m.iterations); assertTrue(m.repeatable); assertTrue(m.spread >= 1.0); assertTrue(m.peakResidentKb!! > 0)
        assertEquals(MeasurementEnvironment.HOST_JVM, m.context.environment); assertFalse(m.context.isPoco)
        assertEquals(1, cpu.closed.get())
    }

    @Test fun `o que nao da para medir fica ausente`() {
        val m = NeuralBenchmark(host, memory = MemoryProbe { null }, iterations = 5).measure(identity(), FakeBackend(Backend.CPU_OPTIMIZED))
        assertNull(m.peakResidentKb); assertNull(m.residentGrowthKb); assertNull(m.energyMwhPer1000)
        var mwh = 0.0
        val e = NeuralBenchmark(host, energy = EnergyProbe { mwh.also { mwh += 1.0 } }, warmup = 4, iterations = 5).measure(identity(), FakeBackend(Backend.CPU_OPTIMIZED))
        assertEquals(100.0, e.energyMwhPer1000!!, 0.001)
    }

    @Test fun `saida que varia e apontada e a sessao fecha mesmo com falha`() {
        val random = FakeBackend(Backend.CPU_OPTIMIZED).apply { behavior = { it.bias = System.nanoTime().toFloat() } }
        assertFalse(NeuralBenchmark(host, iterations = 5).measure(identity(), random).repeatable)
        val bad = FakeBackend(Backend.CPU_OPTIMIZED).apply { behavior = { error("x") } }
        runCatching { NeuralBenchmark(host).measure(identity(), bad) }
        assertEquals(1, bad.closed.get())
    }

    @Test fun `memoria do processo e lida do sistema`() { assertTrue(ProcMemoryProbe.residentKb()!! > 1_000) }
}
