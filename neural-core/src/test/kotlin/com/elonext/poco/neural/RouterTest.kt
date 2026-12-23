package com.elonext.poco.neural

import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.BatteryIntelligence
import com.elonext.poco.core.policy.ThermalControl
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.routing.EngineFacts
import com.elonext.poco.neural.routing.Router
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterTest {
    private val budget = ResourceBudget.derive(policy(), STRONG)
    private val basic = EngineFacts("basic", Backend.CPU_BASIC)
    private fun cpu(ns: Long? = null, energy: Double? = null) = EngineFacts("cpu", Backend.CPU_OPTIMIZED, medianNs = ns, energyMwhPer1000 = energy)
    private fun gpu(ns: Long? = null, accepted: Boolean? = true, energy: Double? = null) = EngineFacts("gpu", Backend.GPU, accepted = accepted, medianNs = ns, energyMwhPer1000 = energy)
    private fun order(vararg f: EngineFacts, state: SystemState = SystemState()) = Router.order(f.toList(), budget, state).order.map { it.engine }

    @Test fun `acelerador so passa a frente com medicao melhor que a da CPU`() {
        assertEquals(listOf("cpu", "gpu", "basic"), order(basic, gpu(), cpu()))
        assertEquals(listOf("cpu", "gpu", "basic"), order(basic, gpu(5), cpu()))
        assertEquals(listOf("cpu", "gpu", "basic"), order(basic, gpu(50), cpu(10)))
        assertEquals(listOf("gpu", "cpu", "basic"), order(basic, gpu(5), cpu(10)))
    }

    @Test fun `CPU de referencia e sempre a ultima e nunca some`() {
        val fast = basic.copy(medianNs = 1, suspended = true, accepted = false)
        assertEquals(listOf("cpu", "basic"), order(fast, cpu(10)))
        assertEquals(listOf("basic"), Router.order(listOf(fast, cpu().copy(unavailable = "sem .so")), budget).order.map { it.engine })
        // Um acelerador mais lento que a referência não entra na rota.
        assertEquals(listOf("basic"), order(fast, gpu(5))); assertEquals(listOf("cpu", "basic"), order(fast, gpu(50), cpu(10)))
        assertEquals(listOf("gpu", "basic"), order(basic.copy(medianNs = 90), gpu(5))); assertEquals(listOf("gpu", "cpu", "basic"), order(fast, gpu(5), cpu(10)))
    }

    @Test fun `motivos de recusa sao especificos`() {
        val route = Router.order(listOf(gpu(accepted = null), cpu().copy(unsupported = setOf("CONV_2D", "ADD")), EngineFacts("npu", Backend.NPU_QUALCOMM, unavailable = "runtime ausente"), basic), budget)
        assertEquals(mapOf("gpu" to NeuralErrorCode.BACKEND_UNAVAILABLE, "cpu" to NeuralErrorCode.OPERATOR_UNSUPPORTED, "npu" to NeuralErrorCode.BACKEND_UNAVAILABLE), route.rejected.associate { it.engine to it.code })
        assertEquals("ADD, CONV_2D", route.rejected.first { it.engine == "cpu" }.reason)
        assertEquals(NeuralErrorCode.PRECISION_REJECTED, Router.order(listOf(gpu(1, accepted = false), basic), budget).rejected.single().code)
        assertEquals(NeuralErrorCode.BACKEND_SUSPENDED, Router.order(listOf(cpu().copy(suspended = true), basic), budget).rejected.single().code)
    }

    @Test fun `consumo medido decide so em economia e so com todos medidos`() {
        val saving = SystemState(powerSave = true)
        assertEquals(listOf("cpu", "gpu", "basic"), order(basic, gpu(5, energy = 9.0), cpu(10, energy = 2.0), state = saving))
        assertEquals(listOf("gpu", "cpu", "basic"), order(basic, gpu(5, energy = 9.0), cpu(10, energy = 2.0)))
        assertEquals(listOf("gpu", "cpu", "basic"), order(basic, gpu(5, energy = 9.0), cpu(10), state = saving))
        // Economia não coloca à frente um acelerador mais lento que a CPU.
        assertEquals(listOf("cpu", "gpu", "basic"), order(basic, gpu(50, energy = 1.0), cpu(10, energy = 2.0), state = saving))
    }

    @Test fun `escolhe a menor variante suficiente`() {
        val big = manifest("big", memoryMb = 40, quality = 0.96f)
        val small = manifest("small", memoryMb = 5, quality = 0.95f, baseline = "big")
        val lossy = manifest("lossy", memoryMb = 2, quality = 0.90f, baseline = "big")
        val unknown = manifest("unknown", memoryMb = 1, quality = null, baseline = "big")
        val all = listOf(big, small, lossy, unknown)
        assertEquals("small", Router.chooseModel(all, "t", budget).manifest.id)
        assertEquals("big", Router.chooseModel(all, "t", budget, minQuality = 0.955f).manifest.id)
        fun code(block: () -> Unit) = assertThrows(NeuralException::class.java) { block() }.error.code
        assertEquals(NeuralErrorCode.MODEL_REJECTED, code { Router.chooseModel(all, "t", budget, minQuality = 0.99f) })
        assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, code { Router.chooseModel(all, "outra", budget) })
        assertEquals(NeuralErrorCode.MODEL_OVER_BUDGET, code { Router.chooseModel(listOf(big), "t", budget.copy(memoryMb = 20)) })
        assertNull(Router.qualityProblem(big, null, null))
        // Outra família, sem origem, também não pode custar qualidade em silêncio; com o mínimo declarado, pode.
        val other = manifest("other", memoryMb = 1, quality = 0.92f)
        assertEquals("small", Router.chooseModel(all + other, "t", budget).manifest.id)
        assertEquals("other", Router.chooseModel(all + other, "t", budget, minQuality = 0.91f).manifest.id)
        assertEquals("other", Router.chooseModel(listOf(big, other), "t", budget.copy(memoryMb = 20)).manifest.id)
    }

    @Test fun `orcamento nunca passa da politica e aceita so restricao dos outros pilares`() {
        val p = policy(memoryMb = 100, concurrency = 2, timeoutMs = 500)
        val generous = BudgetControls(ThermalControl { x, _ -> x.copy(memoryBudgetMb = 4_000, maxConcurrency = 8, operationTimeoutMs = 60_000) })
        val b = ResourceBudget.derive(p, STRONG, controls = generous)
        assertTrue(b.memoryMb <= 100 && b.concurrency <= 2 && b.threads <= 2 && b.timeoutMs == 500L)
        val strict = BudgetControls(battery = BatteryIntelligence { x, _ -> x.copy(memoryBudgetMb = 20, maxHeavyOperations = 0) })
        val s = ResourceBudget.derive(p, STRONG, controls = strict)
        assertEquals(20, s.memoryMb); assertFalse(Backend.GPU in s.backends); assertTrue(Backend.CPU_BASIC in s.backends)
    }

    @Test fun `calor severo deixa so a CPU`() {
        val hot = ResourceBudget.derive(policy(), STRONG, SystemState(thermal = ThermalState.SEVERE))
        assertEquals(setOf(Backend.CPU_BASIC, Backend.CPU_OPTIMIZED), hot.backends.toSet())
        assertTrue(hot.restrictions.any { "SEVERE" in it })
    }

    @Test fun `perfil vem das capacidades e o desconhecido e o mais conservador`() {
        assertEquals(NeuralProfile.F, NeuralProfile.of(STRONG))
        assertEquals(NeuralProfile.X, NeuralProfile.of(STRONG.copy(physicalMemoryMb = 5_500)))
        assertEquals(NeuralProfile.M, NeuralProfile.of(STRONG.copy(openGlEs = com.elonext.poco.core.contracts.GraphicsStage.AVAILABLE)))
        assertEquals(NeuralProfile.C, NeuralProfile.of(STRONG.copy(physicalMemoryMb = 2_800)))
        for (unknown in listOf(NeuralHardware.UNKNOWN, STRONG.copy(physicalMemoryMb = null), STRONG.copy(cores = null))) assertEquals(NeuralProfile.C, NeuralProfile.of(unknown))
        assertFalse(Backend.GPU in ResourceBudget.derive(policy(), NeuralHardware.UNKNOWN).backends)
    }

    @Test fun `nenhum campo do retrato de hardware traz nome comercial ou codename`() {
        val names = NeuralHardware.serializer().descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName) }
        assertTrue(names.none { n -> listOf("name", "model", "codename", "brand", "commercial", "family").any { n.contains(it, true) } && n != "gpuFamily" })
    }
}
