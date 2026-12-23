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

internal class SixthControlAuditTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun TestScope.engine(lab: Lab, host: MemoryHost) =
        NeuralEngine(NeuralPlatform(host, { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(memory = lab.ram.control)))

    /** Ordem forçada: A passa no coordenador; B, do mesmo modelo, passa no coordenador e no hospedeiro; A é recusado no hospedeiro. */
    @Test fun `recusa de um pedido nao desfaz a admissao concedida a outro do mesmo modelo`() = runTest {
        val lab = Lab(this, 1_900)
        lab.ram.start()
        val inner = GovernedHost(roomy(concurrency = 2))
        var hook: (() -> Unit)? = null
        val base = object : com.elonext.poco.core.policy.NeuralEngineHost by inner {
            override val policy get() = inner.policy.also { val h = hook; if (h != null && Thread.currentThread().stackTrace.any { it.className.endsWith("MemoryHost") && it.methodName == "admit" } && Thread.currentThread().stackTrace.none { it.methodName == "admit\$memory_core" || it.className.endsWith("MemoryController") }) { hook = null; h() } }
        }
        val host = lab.ram.guard(base)
        engine(lab, host).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            var b: com.elonext.poco.core.policy.Admission? = null
            hook = { b = host.admit(work(400)) }
            val a = host.admit(work(400))
            val held = lab.ram.allocations.heldBytes / MB
            val direct = lab.ram.broker.tryReserve(ask(600))
            lab.ram.close()
            assertTrue("B: $b", b is com.elonext.poco.core.policy.Admission.Granted)
            assertTrue("A: $a", a is com.elonext.poco.core.policy.Admission.Refused)
            assertTrue("700 livres, B admitido com 400, contados $held: $direct", direct is com.elonext.poco.memory.contracts.MemoryGrant.Refused)
        }
    }

    private fun work(mb: Int) = com.elonext.poco.core.policy.WorkRequest("neural:m", com.elonext.poco.core.policy.WorkPriority.USER_VISIBLE, mb)
    private fun ask(mb: Long) = com.elonext.poco.memory.contracts.MemoryRequest("d", mb * MB, com.elonext.poco.memory.contracts.TaskClass.CONVERSATION, com.elonext.poco.memory.contracts.MemoryKind.TENSOR)
}
