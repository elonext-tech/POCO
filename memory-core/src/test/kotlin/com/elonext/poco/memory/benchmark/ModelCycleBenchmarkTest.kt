package com.elonext.poco.memory.benchmark

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.MemoryConfig
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.profile.RamProfiles
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelCycleBenchmarkTest {
    private class Manual : EngineClock {
        var ms = 0L
        override fun wallMs() = ms
        override fun monotonicNs() = ms * 1_000_000
    }

    private val clock = Manual()
    private var modelKb = 0L
    private var leakKb = 0L

    private val phone = object : MemoryPlatform {
        override fun capabilities() = MemoryCapabilities(36, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN, Support.UNPROVEN)
        override fun sample(depth: SampleDepth) = MemorySample(
            clock.monotonicNs(), 8L shl 30, 5L shl 30, 400L shl 20,
            pssBytes = if (depth == SampleDepth.PROCESS) (1_000 + modelKb + leakKb) * 1024 else null, javaUsedBytes = 50 * 1024,
        )
        override fun listen(listener: (MemorySignal) -> Unit) = AutoCloseable { }
        override fun exits() = emptyList<ProcessExit>()
        override fun close() = Unit
    }

    @Test
    fun `mede carga, fria, quente, pico e memoria depois de descarregar`() = runTest {
        val ram = MemoryController(phone, RamProfiles.CONSERVATIVE, clock, backgroundScope.coroutineContext, MemoryConfig(processSampleGapMs = 0))
        var runs = 0
        val report = MemoryBenchmark(ram, clock, MeasurementEnvironment.HOST_JVM).model(
            cycles = 3, warmRuns = 4,
            load = { clock.ms += 200; modelKb = 700; runs = 0 },
            use = { clock.ms += if (runs++ == 0) 90 else 10 },
            unload = { clock.ms += 5; modelKb = 0; leakKb += 20 },
        )
        assertEquals(listOf(200L, 90L, 10L, 5L), listOf(report.load, report.cold, report.warm, report.unload).map { it.medianNs / 1_000_000 })
        assertEquals(listOf(3, 3, 12, 3), listOf(report.load, report.cold, report.warm, report.unload).map { it.samples })
        assertEquals(1_000L, report.before.pssKb)
        assertEquals("o pico é com o modelo carregado", 1_740L, report.peak.pssKb)
        assertEquals("o crescimento entre ciclos aparece", 40L, report.afterLast.pssKb!! - report.afterFirst.pssKb!!)
        assertEquals(50L, report.peak.javaUsedKb)
        assertNull("sem leitura, vazio", report.peak.rssKb)
        assertEquals(0L, report.heldBytesAfter)
    }

    @Test
    fun `falha na execucao descarrega o modelo e aparece`() {
        var open = 0
        assertThrows(IllegalStateException::class.java) {
            runTest {
                val ram = MemoryController(phone, RamProfiles.CONSERVATIVE, clock, backgroundScope.coroutineContext)
                MemoryBenchmark(ram, clock, MeasurementEnvironment.HOST_JVM).model(2, 1, { open++ }, { error("quebrou") }, { open-- })
            }
        }
        assertEquals(0, open)
    }
}
