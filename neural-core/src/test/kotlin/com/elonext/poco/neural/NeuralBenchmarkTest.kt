package com.elonext.poco.neural

import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.benchmark.EnergyProbe
import com.elonext.poco.neural.benchmark.MemoryProbe
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.ProcMemoryProbe
import com.elonext.poco.neural.benchmark.ThermalProbe
import com.elonext.poco.neural.benchmark.ThermalReading
import com.elonext.poco.neural.benchmark.sustain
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
        val random = FakeBackend(Backend.CPU_OPTIMIZED).apply { behavior = { it.bias = runs.get().toFloat() } }
        assertFalse(NeuralBenchmark(host, iterations = 5).measure(identity(), random).repeatable)
        val bad = FakeBackend(Backend.CPU_OPTIMIZED).apply { behavior = { error("x") } }
        runCatching { NeuralBenchmark(host).measure(identity(), bad) }
        assertEquals(1, bad.closed.get())
    }

    @Test fun `memoria do processo e lida do sistema`() { assertTrue(ProcMemoryProbe.residentKb()!! > 1_000) }

    /** Cada inferência custa 10 ms no relógio simulado; [slowAfter] simula a redução por calor. */
    private class Load(val slowAfter: Long = Long.MAX_VALUE) : EngineClock {
        var ns = 0L; var runs = 0L
        override fun monotonicNs(): Long = ns
        override fun wallMs(): Long = ns / 1_000_000
        fun infer() { runs++; ns += if (ns >= slowAfter) 20_000_000 else 10_000_000 }
        fun energy(milliwatts: Double) = EnergyProbe { milliwatts * ns / 3.6e12 }
    }

    @Test fun `carga prolongada mede energia, potencia e perda de velocidade`() {
        val load = Load(slowAfter = 10_000_000_000)
        val s = sustain(20_000, load.energy(1_800.0), { ThermalReading(30.0 + load.ns / 2e9, 0) }, load, load::infer)
        assertEquals(20_000, s.durationMs); assertEquals(load.runs, s.inferences); assertEquals(1_500, s.inferences)
        assertEquals(10.0, s.energyMwh!!, 0.01); assertEquals(1_800.0, s.averageMilliwatts!!, 0.1); assertEquals(20, s.energySteps)
        assertEquals(10_000_000, s.firstQuarterNs); assertEquals(20_000_000, s.lastQuarterNs)
        assertEquals(30.0, s.thermalBefore!!.batteryCelsius!!, 0.0); assertTrue(s.peakBatteryCelsius!! > 39); assertFalse(s.stoppedByHeat)
    }

    @Test fun `aquecimento interrompe a carga antes do prazo`() {
        val load = Load()
        val s = sustain(60_000, { null }, { ThermalReading(40.0 + load.ns / 1e9, 1) }, load, load::infer)
        assertTrue(s.stoppedByHeat); assertEquals(5_000, s.durationMs); assertEquals(45.0, s.peakBatteryCelsius!!, 0.01)
        val severe = Load()
        val none = sustain(60_000, { null }, { ThermalReading(status = 3) }, severe, severe::infer)
        assertTrue(none.stoppedByHeat); assertEquals(0, none.inferences); assertNull(none.energyMwh)
    }

    @Test fun `energia sem resolucao ou interrompida pelo cabo fica ausente`() {
        val coarse = Load()
        val steps = sustain(20_000, { if (coarse.ns < 15_000_000_000) 0.0 else 4.0 }, { null }, coarse, coarse::infer)
        assertNull(steps.energyMwh); assertEquals(1, steps.energySteps)
        val plugged = Load(); val gauge = plugged.energy(2_000.0)
        val lost = sustain(20_000, { gauge.consumedMwh().takeIf { plugged.ns !in 5_000_000_000..6_000_000_000 } }, { null }, plugged, plugged::infer)
        assertNull(lost.energyMwh); assertNull(lost.averageMilliwatts)
    }

    @Test fun `com carga prolongada o consumo sai so dela`() {
        var mwh = 0.0
        val m = NeuralBenchmark(host, energy = EnergyProbe { mwh.also { mwh += 1.0 } }, thermal = ThermalProbe { ThermalReading(31.0) }, warmup = 0, iterations = 5, sustainedMs = 200)
            .measure(identity(), FakeBackend(Backend.CPU_OPTIMIZED))
        assertNull(m.energyMwhPer1000); assertEquals(1, m.sustained!!.energySteps); assertEquals(31.0, m.thermalAfter!!.batteryCelsius!!, 0.0)
        assertNull(NeuralBenchmark(host, iterations = 5).measure(identity(), FakeBackend(Backend.CPU_OPTIMIZED)).sustained)
    }
}
