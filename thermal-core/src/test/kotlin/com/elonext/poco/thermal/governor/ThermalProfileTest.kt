package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalProfileTest {
    private val strong = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 11_000,
    )

    @Test fun `perfil vem da capacidade comprovada`() {
        assertEquals(NeuralProfile.F, ThermalProfile.of(strong).name)
        assertEquals(NeuralProfile.M, ThermalProfile.of(strong.copy(openGlEs = GraphicsStage.ANNOUNCED)).name)
    }

    @Test fun `informacao ausente leva ao perfil C`() {
        for (hardware in listOf(null, NeuralHardware.UNKNOWN, strong.copy(physicalMemoryMb = null), strong.copy(cores = null)))
            assertEquals(NeuralProfile.C, ThermalProfile.of(hardware).name)
    }

    @Test fun `todo limite fica igual ou mais restrito quando o risco aumenta`() {
        for (name in NeuralProfile.entries) {
            val profile = ThermalProfile.of(name)
            for (mild in ThermalRisk.entries) for (severe in ThermalRisk.entries)
                if (mild.severity <= severe.severity) assertTrue("$name $mild $severe", profile.limits(severe).within(profile.limits(mild)))
        }
    }

    @Test fun `aceleradores pesados e prioridades seguem o nivel`() {
        for (name in NeuralProfile.entries) {
            val profile = ThermalProfile.of(name)
            for (risk in ThermalRisk.entries) with(profile.limits(risk)) {
                val accelerators = name != NeuralProfile.C && risk.severity < 3
                assertEquals(accelerators, gpuAllowed)
                assertEquals(accelerators, npuAllowed)
                assertTrue(WorkPriority.CRITICAL in priorities)
                assertEquals(risk.severity < 1, WorkPriority.OPPORTUNISTIC in priorities)
                assertEquals(risk.severity < 2, WorkPriority.BACKGROUND in priorities)
                assertEquals(risk.severity < 4, WorkPriority.USER_VISIBLE in priorities)
                if (risk.severity >= 4) assertEquals(0, maxHeavy)
            }
        }
        assertEquals(1, ThermalProfile.of(NeuralProfile.F).limits(ThermalRisk.ELEVATED).maxHeavy)
    }

    @Test fun `limites nao mencionam graus`() {
        assertFalse(ThermalLimits::class.java.declaredFields.any { it.name.contains("celsius", true) || it.name.contains("temperature", true) })
    }

    @Test fun `tabela incompleta ou que afrouxa e recusada`() {
        val good = ThermalRisk.entries.associateWith { ThermalProfile.of(NeuralProfile.M).limits(it) }
        assertThrows(IllegalArgumentException::class.java) { ThermalProfile(NeuralProfile.M, good - ThermalRisk.UNKNOWN) }
        for (risk in listOf(ThermalRisk.CRITICAL, ThermalRisk.UNKNOWN)) {
            val loose = good + (risk to good.getValue(risk).copy(memoryPercent = 100))
            assertThrows(IllegalArgumentException::class.java) { ThermalProfile(NeuralProfile.M, loose) }
        }
    }
}
