package com.elonext.poco.thermal.governor

import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalRisk.ATTENTION
import com.elonext.poco.thermal.contracts.ThermalRisk.CRITICAL
import com.elonext.poco.thermal.contracts.ThermalRisk.ELEVATED
import com.elonext.poco.thermal.contracts.ThermalRisk.MODERATE
import com.elonext.poco.thermal.contracts.ThermalRisk.NORMAL
import com.elonext.poco.thermal.contracts.ThermalRisk.UNKNOWN
import com.elonext.poco.thermal.contracts.ThermalStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CooldownManagerTest {
    private val clock = ManualClock()
    private val cooldown = CooldownManager(clock)
    private var level = UNKNOWN

    private fun go(vararg levels: ThermalRisk) = levels.forEach {
        cooldown.onStep(ThermalStep(it, level, it != level, false))
        level = it
    }

    @Test fun `partida normal nao e recuperacao`() {
        assertEquals(Recovery.DONE, cooldown.recovery())
        go(UNKNOWN, NORMAL)
        assertFalse(cooldown.recovery().active)
        go(ATTENTION, NORMAL)
        assertFalse(cooldown.recovery().active)
    }

    @Test fun `orcamento volta em etapas com tempo minimo`() {
        go(NORMAL, MODERATE, ATTENTION)
        for ((stage, percent) in listOf(1 to 40, 2 to 60, 3 to 80)) {
            assertEquals(Recovery(stage, 4, percent, 30_000), cooldown.recovery())
            clock.seconds(29)
            assertEquals(Recovery(stage, 4, percent, 1_000), cooldown.recovery())
            clock.seconds(1)
        }
        assertEquals(Recovery.DONE, cooldown.recovery())
    }

    @Test fun `descer mais um nivel nao reinicia a etapa`() {
        go(NORMAL, MODERATE, ATTENTION)
        clock.seconds(30)
        go(NORMAL)
        assertEquals(60, cooldown.recovery().percent)
    }

    @Test fun `parada em nivel alto e recomeca ao sair dele`() {
        go(NORMAL, CRITICAL, ELEVATED)
        clock.seconds(3_600)
        assertEquals(Recovery(1, 4, 40, 30_000), cooldown.recovery())
        go(MODERATE)
        assertEquals(Recovery(1, 4, 40, 30_000), cooldown.recovery())
        clock.seconds(30)
        assertEquals(60, cooldown.recovery().percent)
    }

    @Test fun `nova alta volta a primeira etapa na hora e conta uma recaida`() {
        go(NORMAL, ELEVATED, MODERATE)
        clock.seconds(65)
        assertEquals(80, cooldown.recovery().percent)
        go(ELEVATED, CRITICAL)
        assertEquals(40, cooldown.recovery().percent)
        assertEquals(60_000, cooldown.recovery().remainingMs)
    }

    @Test fun `recaidas alongam ate o teto e estabilidade longa perdoa`() {
        go(NORMAL)
        for (seconds in listOf(30L, 60L, 120L, 120L)) {
            go(MODERATE, ATTENTION)
            assertEquals(seconds * 1_000, cooldown.recovery().remainingMs)
        }
        clock.seconds(360)
        assertFalse(cooldown.recovery().active)
        // Alta logo depois de terminar ainda é recaída.
        go(MODERATE, ATTENTION)
        assertEquals(120_000, cooldown.recovery().remainingMs)
        clock.seconds(360 + 480)
        assertFalse(cooldown.recovery().active)
        go(MODERATE, ATTENTION)
        assertEquals(30_000, cooldown.recovery().remainingMs)
    }

    @Test fun `reset apaga recuperacao e penalidade`() {
        go(NORMAL, MODERATE, ATTENTION, MODERATE, ATTENTION)
        cooldown.reset()
        level = UNKNOWN
        assertEquals(Recovery.DONE, cooldown.recovery())
        go(NORMAL, MODERATE, ATTENTION)
        assertEquals(30_000, cooldown.recovery().remainingMs)
    }
}
