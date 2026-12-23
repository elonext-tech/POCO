@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.store.LayeredModelRepository
import com.elonext.poco.thermal.benchmark.ThermalBenchmark
import com.elonext.poco.thermal.benchmark.ThermalBenchmarkReport
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NeuralIntegrationTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 11_000, androidApi = 36,
    )

    @Test
    fun `Neural Engine real muda o orcamento na hora e so para menos`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val base = GovernedHost()
            val models = LayeredModelRepository(emptyList())
            NeuralEngine(NeuralPlatform(base, { hardware }), models, emptyList()).use { alone ->
                NeuralEngine(NeuralPlatform(thermal.guard(base), { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(thermal = thermal.control))).use { governed ->
                    val free = alone.budget()
                    assertTrue(Backend.GPU in governed.budget().backends)
                    var last = governed.budget()
                    listOf(ThermalState.LIGHT, ThermalState.MODERATE, ThermalState.SEVERE, ThermalState.CRITICAL, ThermalState.EMERGENCY).forEach { state ->
                        platform.emit(state)
                        val now = governed.budget()
                        assertTrue("$state", now.memoryMb <= last.memoryMb && now.concurrency <= last.concurrency && now.threads <= last.threads && now.timeoutMs <= last.timeoutMs)
                        assertTrue("$state", now.memoryMb <= free.memoryMb && free.backends.containsAll(now.backends) && Backend.CPU_BASIC in now.backends)
                        last = now
                    }
                    assertTrue(last.memoryMb < free.memoryMb)
                    assertFalse(Backend.GPU in last.backends)
                }
            }
        }
    }

    /** Custo do monitor neste computador. O número só é publicado com -Ppoco.thermal.report, sempre rotulado como de computador. */
    @Test
    fun `custo do monitor e medido com relogio real`(): Unit = runBlocking {
        val profile = ThermalProfile.of(NeuralProfile.F)
        ThermalController(Bench(), profile, EngineClock.System, Dispatchers.Default).use { thermal ->
            thermal.start()
            ThermalBenchmark(thermal, EngineClock.System, MeasurementEnvironment.HOST_JVM).monitorCost(5_000)
            val memory = { Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1024 } }
            var sum = 0.0
            val report = ThermalBenchmark(thermal, EngineClock.System, MeasurementEnvironment.HOST_JVM, memory)
                .run(1_500, 3, 50) { repeat(20_000) { sum += it * 0.5 } }
            assertEquals(MeasurementEnvironment.HOST_JVM, report.environment)
            assertTrue(report.sustained.completed > 0)
            assertTrue(report.sustained.maxSimultaneous <= profile.limits(ThermalRisk.NORMAL).maxHeavy)
            assertTrue("limits() em ${report.monitor.limits.p95Ns} ns", report.monitor.limits.p95Ns < 1_000_000)
            System.getProperty("poco.thermal.report")?.let {
                File(it).apply { mkdirs() }.resolve("host.json").writeText(PRETTY.encodeToString(ThermalBenchmarkReport.serializer(), report) + "\n")
            }
        }
    }

    private companion object { val PRETTY = Json { prettyPrint = true } }
}
