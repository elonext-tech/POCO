@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.audit

import com.elonext.poco.memory.*

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.memory.benchmark.MemoryBenchmark
import com.elonext.poco.memory.benchmark.MemoryCostReport
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.benchmark.ProcMemoryProbe
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

internal class ThirdControlAuditTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun TestScope.engine(lab: Lab, host: MemoryHost) =
        NeuralEngine(NeuralPlatform(host, { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(memory = lab.ram.control)))

    @Test fun `admissao concedida continua contada antes de a sessao abrir`() = runTest {
        val lab = Lab(this, 1_900)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost())
        engine(lab, host).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            val first = host.admit(com.elonext.poco.core.policy.WorkRequest("neural:m", com.elonext.poco.core.policy.WorkPriority.USER_VISIBLE, 400))
            assertTrue("$first", first is com.elonext.poco.core.policy.Admission.Granted)
            val free = lab.ram.limits().freeBytes!!
            val second = lab.ram.broker.tryReserve(com.elonext.poco.memory.contracts.MemoryRequest("d", free - 100 * MB, com.elonext.poco.memory.contracts.TaskClass.CONVERSATION, com.elonext.poco.memory.contracts.MemoryKind.TENSOR))
            lab.ram.close()
            assertTrue("livre ${free / MB} MB, 400 admitidos e mais ${free / MB - 100}: $second", second is com.elonext.poco.memory.contracts.MemoryGrant.Refused)
        }
    }

    @Test fun `carga que dura duas leituras nao parece queda do aparelho`() {
        val r = com.elonext.poco.memory.governor.SystemReserve(PROFILE)
        fun at(s: Long, free: Long, own: Long) = r.observe(com.elonext.poco.memory.contracts.MemorySample(s * 1_000_000_000, PHYSICAL_MB * MB, free * MB, THRESHOLD_MB * MB), own * MB)
        at(1, 5_000, 0); at(2, 5_000, 500); at(3, 5_000, 500); at(4, 4_500, 500)
        assertEquals(0L, r.largestDrop())
    }
}
