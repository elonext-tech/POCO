package com.elonext.poco.thermal.governor

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.ThermalRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceleratorGovernorTest {
    private val clock = ManualClock()
    private val governor = AcceleratorGovernor(clock)
    private fun limits(risk: ThermalRisk, name: NeuralProfile = NeuralProfile.X) = ThermalProfile.of(name).limits(risk)
    private val all = listOf(Backend.GPU, Backend.NPU_MEDIATEK, Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
    private val cpu = listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)

    @Test fun `GPU e NPU saem juntas no nivel elevado`() {
        for (risk in ThermalRisk.entries) assertEquals(if (risk.severity < 3) all else cpu, governor.allowed(all, limits(risk)))
        assertEquals(cpu, governor.allowed(all, limits(ThermalRisk.NORMAL, NeuralProfile.C)))
    }

    @Test fun `preserva a ordem e nao inclui o que nao foi comprovado`() {
        for (order in listOf(all, all.reversed())) assertEquals(order, governor.allowed(order, limits(ThermalRisk.NORMAL)))
        assertEquals(cpu, governor.allowed(cpu, limits(ThermalRisk.NORMAL)))
        assertFalse(Backend.GPU in governor.allowed(listOf(Backend.CPU_BASIC), limits(ThermalRisk.NORMAL)))
    }

    @Test fun `CPU basica fica mesmo quando so havia acelerador`() {
        assertEquals(listOf(Backend.CPU_BASIC), governor.allowed(listOf(Backend.NPU_QUALCOMM), limits(ThermalRisk.CRITICAL)))
        assertEquals(listOf(Backend.CPU_BASIC), governor.allowed(emptyList(), limits(ThermalRisk.NORMAL)))
    }

    @Test fun `suspensoes sao independentes e vencem sozinhas`() {
        governor.suspendGpu(2_000)
        governor.suspendNpu(4_000)
        assertEquals(cpu, governor.allowed(all, limits(ThermalRisk.NORMAL)))
        clock.seconds(2)
        assertEquals(0L, governor.gpuSuspendedMs())
        assertEquals(2_000L, governor.npuSuspendedMs())
        assertEquals(all - Backend.NPU_MEDIATEK, governor.allowed(all, limits(ThermalRisk.NORMAL)))
        clock.seconds(2)
        assertEquals(all, governor.allowed(all, limits(ThermalRisk.NORMAL)))
    }

    @Test fun `pedido menor nao encurta e prazo tem teto`() {
        governor.suspendGpu(10_000)
        governor.suspendGpu(1_000)
        governor.suspendGpu(-5)
        assertEquals(10_000L, governor.gpuSuspendedMs())
        governor.suspendNpu(Long.MAX_VALUE)
        assertTrue(governor.npuSuspendedMs() in 1..86_400_000L)
        governor.suspendNpu(Long.MAX_VALUE)
        assertEquals(86_400_000L, governor.npuSuspendedMs())
    }
}
