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

internal class FifthControlAuditTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun TestScope.engine(lab: Lab, host: MemoryHost) =
        NeuralEngine(NeuralPlatform(host, { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(memory = lab.ram.control)))

    @Test fun `readmitir o mesmo modelo nao conta duas vezes`() = runTest {
        val lab = Lab(this, 1_900)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost())
        engine(lab, host).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            val first = host.admit(work(400))
            (first as com.elonext.poco.core.policy.Admission.Granted).close()
            val again = host.admit(work(400))
            lab.ram.close()
            assertTrue("vaga devolvida, 700 livres, mesmo modelo de 400: $again", again is com.elonext.poco.core.policy.Admission.Granted)
        }
    }

    @Test fun `arquivo carregado sem sessao nao encerra a admissao`() = runTest {
        val limits = com.elonext.poco.memory.contracts.MemoryLimits(com.elonext.poco.memory.contracts.MemoryLevel.NORMAL, 2_000 * MB, 2_000 * MB, 0, 2, com.elonext.poco.memory.contracts.TaskClass.entries.toSet(), 1_000, 100)
        val clock = SchedulerClock(testScheduler)
        val c = com.elonext.poco.memory.governor.AllocationCoordinator({ limits }, clock, 32, { clock.monotonicNs() }, { null })
        c.hostedHeld(0)
        for (id in listOf("neural:a", "neural:b")) (c.reserveNow(ask(400).copy(owner = id), hosted = true) as com.elonext.poco.memory.contracts.MemoryGrant.Lease).close()
        c.hostedHeld(400 * MB, setOf("neural:a", "neural:b"))
        assertEquals(800 * MB, c.heldBytes)
    }

    private fun work(mb: Int) = com.elonext.poco.core.policy.WorkRequest("neural:m", com.elonext.poco.core.policy.WorkPriority.USER_VISIBLE, mb)
    private fun ask(mb: Long) = com.elonext.poco.memory.contracts.MemoryRequest("d", mb * MB, com.elonext.poco.memory.contracts.TaskClass.CONVERSATION, com.elonext.poco.memory.contracts.MemoryKind.TENSOR)
}
