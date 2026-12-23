package com.elonext.poco.memory.profile

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.RamTier
import com.elonext.poco.memory.contracts.TaskClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RamProfilesTest {
    private val gib = 1024.0 * 1024 * 1024
    private fun sample(physicalGib: Double) =
        MemorySample(0, physicalBytes = (physicalGib * gib).toLong(), thresholdBytes = (0.2 * gib).toLong(), lowRamDevice = false)

    @Test fun `faixas de RAM fisica`() {
        val expected = mapOf(
            1.8 to RamTier.ENTRY, 3.4 to RamTier.ENTRY, 3.6 to RamTier.MID, 5.4 to RamTier.MID, 5.6 to RamTier.HIGH, 8.9 to RamTier.HIGH, 9.0 to RamTier.FLAGSHIP, 15.0 to RamTier.FLAGSHIP,
        )
        assertEquals(expected, expected.mapValues { RamProfiles.of(sample(it.key), 256).tier })
    }

    @Test fun `qualquer dado ausente ou restritivo leva ao perfil conservador`() {
        val s = sample(12.0)
        val profiles = listOf(
            RamProfiles.of(null, 256), RamProfiles.of(s, null), RamProfiles.of(s, 191), RamProfiles.of(s.copy(physicalBytes = null), 256),
            RamProfiles.of(s.copy(thresholdBytes = null), 256), RamProfiles.of(s.copy(lowRamDevice = null), 256), RamProfiles.of(s.copy(lowRamDevice = true), 256),
        )
        for (p in profiles) {
            assertEquals(RamTier.ENTRY, p.tier)
            assertEquals(RamProfiles.CONSERVATIVE.levels, p.levels)
            assertTrue(p.reasons.isNotEmpty())
        }
    }

    @Test fun `tarefas e modelos por nivel`() {
        val urgent = setOf(TaskClass.LOCAL_COMMAND, TaskClass.VOICE)
        for (physical in listOf(2.0, 3.0, 4.0, 6.0, 8.0, 12.0, 16.0)) {
            val p = RamProfiles.of(sample(physical), 256)
            assertEquals(TaskClass.entries.toSet(), p.of(MemoryLevel.NORMAL).tasks)
            for (l in listOf(MemoryLevel.UNKNOWN, MemoryLevel.MODERATE)) assertEquals(TaskClass.entries.toSet() - TaskClass.BACKGROUND, p.of(l).tasks)
            assertEquals(urgent + TaskClass.CONVERSATION, p.of(MemoryLevel.ELEVATED).tasks)
            assertEquals(urgent, p.of(MemoryLevel.CRITICAL).tasks)
            assertEquals(0, p.of(MemoryLevel.ELEVATED).maxHeavy)
            assertEquals(0, p.of(MemoryLevel.CRITICAL).maxHeavy)
            assertEquals(0L, p.of(MemoryLevel.CRITICAL).idleModelMs)
            assertTrue(p.of(MemoryLevel.CRITICAL).budgetPercent >= 1)
        }
    }

    /** Valores copiados da tabela do ResourcePolicyEngine; se ela mudar, este teste não percebe sozinho. */
    @Test fun `orcamento normal igual ao teto do pilar 01`() {
        val expected = mapOf(2.0 to (3 to 64), 3.0 to (5 to 192), 5.0 to (8 to 512), 7.0 to (12 to 1024), 11.0 to (16 to 2048), 15.0 to (20 to 3072))
        assertEquals(expected, expected.mapValues { RamProfiles.of(sample(it.key), 256).of(MemoryLevel.NORMAL).let { l -> l.budgetPercent to l.budgetCapMb } })
    }

    @Test fun `limite alto do Android aumenta a reserva`() {
        val s = sample(8.0).copy(thresholdBytes = (2 * gib).toLong())
        assertEquals(30, RamProfiles.of(s, 256).reservePercent)
        assertEquals(15, RamProfiles.of(sample(8.0), 256).reservePercent)
    }

    @Test fun `swap nao muda o perfil`() {
        val s = sample(3.0)
        assertEquals(RamProfiles.of(s, 256), RamProfiles.of(s.copy(swapTotalBytes = (8 * gib).toLong(), swapFreeBytes = (8 * gib).toLong()), 256))
    }
}
