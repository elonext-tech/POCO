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

internal class FourthControlAuditTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun TestScope.engine(lab: Lab, host: MemoryHost) =
        NeuralEngine(NeuralPlatform(host, { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(memory = lab.ram.control)))

    private fun work(mb: Int, model: String = "m") = com.elonext.poco.core.policy.WorkRequest("neural:$model", com.elonext.poco.core.policy.WorkPriority.USER_VISIBLE, mb)
    private fun ask(mb: Long) = com.elonext.poco.memory.contracts.MemoryRequest("d", mb * MB, com.elonext.poco.memory.contracts.TaskClass.CONVERSATION, com.elonext.poco.memory.contracts.MemoryKind.TENSOR)

    @Test fun `recusa de outro pedido nao apaga a admissao pendente`() = runTest {
        val lab = Lab(this, 1_900)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost(roomy(concurrency = 2)))
        engine(lab, host).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            val first = host.admit(work(400))
            val other = host.admit(work(50))
            val second = lab.ram.broker.tryReserve(ask(600))
            lab.ram.close()
            assertTrue("$first", first is com.elonext.poco.core.policy.Admission.Granted)
            assertTrue("$other", other is com.elonext.poco.core.policy.Admission.Refused)
            assertTrue("700 livres, 400 admitidos: $second", second is com.elonext.poco.memory.contracts.MemoryGrant.Refused)
        }
    }

    @Test fun `duas admissoes pendentes nao passam do disponivel`() = runTest {
        val lab = Lab(this, 1_900)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost())
        engine(lab, host).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            val free = lab.ram.limits().freeBytes!! / MB
            // Modelos diferentes: o Neural Engine mantém uma sessão só por modelo, e o segundo pedido dele espera por ela.
            val first = host.admit(work(400)); val second = host.admit(work(400, "n"))
            lab.ram.close()
            assertTrue("$first", first is com.elonext.poco.core.policy.Admission.Granted)
            assertTrue("$free livres, 800 admitidos: $second", second is com.elonext.poco.core.policy.Admission.Refused)
        }
    }

    @Test fun `admissao de outro modelo soma a sessao ja aberta`() = runTest {
        val limits = com.elonext.poco.memory.contracts.MemoryLimits(com.elonext.poco.memory.contracts.MemoryLevel.NORMAL, 2_000 * MB, 700 * MB, 0, 2, com.elonext.poco.memory.contracts.TaskClass.entries.toSet(), 1_000, 100)
        val clock = SchedulerClock(testScheduler)
        val c = com.elonext.poco.memory.governor.AllocationCoordinator({ limits }, clock, 32, { clock.monotonicNs() }, { null })
        c.hostedHeld(300 * MB)
        testScheduler.advanceTimeBy(5_000)
        (c.reserveNow(ask(400), hosted = true) as com.elonext.poco.memory.contracts.MemoryGrant.Lease).close()
        c.hostedHeld(300 * MB)
        val second = c.tryReserve(ask(600))
        assertTrue("700 livres além da sessão de 300, 400 admitidos: $second", second is com.elonext.poco.memory.contracts.MemoryGrant.Refused)
    }
}
