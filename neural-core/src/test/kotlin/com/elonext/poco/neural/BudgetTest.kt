package com.elonext.poco.neural

import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.BatteryIntelligence
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.ThermalControl
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.neural.budget.accelerator
import com.elonext.poco.neural.hardware.NeuralHardware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetTest {
    private fun derive(p: ResourcePolicy = policy(), hw: NeuralHardware = STRONG, state: SystemState = SystemState(), controls: BudgetControls = BudgetControls()) =
        ResourceBudget.derive(p, hw, state, null, controls)

    @Test fun `orcamento nunca passa da politica em nenhuma combinacao`() {
        val devices = listOf(STRONG, NeuralHardware.UNKNOWN, STRONG.copy(cores = 1), STRONG.copy(physicalMemoryMb = 3_000), STRONG.copy(cpuFeatures = emptySet()))
        for (hw in devices) for (memory in listOf(1, 48, 300, 4_000)) for (concurrency in 1..4) for (heavy in 0..concurrency) for (thermal in ThermalState.entries) {
            val p = policy(memoryMb = memory, concurrency = concurrency, heavy = heavy, timeoutMs = 700)
            val b = derive(p, hw, SystemState(thermal = thermal))
            val what = "$hw $p $thermal"
            assertTrue(what, b.memoryMb in 1..memory && b.concurrency in 1..concurrency && b.threads in 1..concurrency && b.timeoutMs == 700L)
            assertTrue(what, p.backendPreference.containsAll(b.backends))
            if (heavy == 0 || thermal >= ThermalState.SEVERE) assertTrue(what, b.backends.none { it.accelerator })
        }
    }

    @Test fun `contratos de temperatura e bateria so conseguem restringir`() {
        val base = derive()
        val greedy = policy(memoryMb = 4_096, concurrency = 8, heavy = 8, timeoutMs = 30_000)
        val wider = derive(controls = BudgetControls(thermal = ThermalControl { _, _ -> greedy }, battery = BatteryIntelligence { _, _ -> greedy }))
        assertEquals(base.copy(restrictions = wider.restrictions), wider)
        val tight = derive(controls = BudgetControls(battery = BatteryIntelligence { _, _ -> policy(memoryMb = 20, concurrency = 1, heavy = 0) }))
        assertEquals(20, tight.memoryMb); assertEquals(1, tight.concurrency); assertTrue(tight.backends.none { it.accelerator })
    }

    @Test fun `perfil vem das capacidades e informacao ausente e conservadora`() {
        assertEquals(NeuralProfile.F, NeuralProfile.of(STRONG))
        assertEquals(NeuralProfile.X, NeuralProfile.of(STRONG.copy(cpuFeatures = setOf(CpuFeature.DOTPROD))))
        assertEquals(NeuralProfile.X, NeuralProfile.of(STRONG.copy(physicalMemoryMb = 5_500)))
        // GPU apenas anunciada não é acelerador comprovado.
        assertEquals(NeuralProfile.M, NeuralProfile.of(STRONG.copy(openGlEs = GraphicsStage.ANNOUNCED)))
        for (weak in listOf(NeuralHardware.UNKNOWN, STRONG.copy(arch = CpuArch.ARM32), STRONG.copy(physicalMemoryMb = null), STRONG.copy(cores = null), STRONG.copy(physicalMemoryMb = 2_900), STRONG.copy(cores = 2)))
            assertEquals("$weak", NeuralProfile.C, NeuralProfile.of(weak))
        assertEquals(1, derive(hw = NeuralHardware.UNKNOWN).concurrency)
    }

    /** Uma decisão só pode depender do que existe no retrato; ele não tem campo de identidade comercial. */
    @Test fun `retrato de hardware nao carrega nome, modelo nem codename`() {
        val fields = NeuralHardware::class.java.declaredFields.map { it.name.lowercase() }
        for (word in listOf("name", "model", "codename", "brand", "device", "product", "market", "poco")) assertTrue("$word em $fields", fields.none { word in it })
    }

    @Test fun `memoria do perfil limita mesmo com politica folgada`() {
        for (p in NeuralProfile.entries) assertTrue(p.memoryMb > 0)
        assertEquals(64, derive(policy(memoryMb = 4_096), NeuralHardware.UNKNOWN).memoryMb)
        assertEquals(listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC).toSet(), derive(hw = NeuralHardware.UNKNOWN).backends.filter { !it.accelerator }.toSet() - Backend.EXTERNAL)
    }
}
