package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalRisk.ATTENTION
import com.elonext.poco.thermal.contracts.ThermalRisk.CRITICAL
import com.elonext.poco.thermal.contracts.ThermalRisk.ELEVATED
import com.elonext.poco.thermal.contracts.ThermalRisk.EMERGENCY
import com.elonext.poco.thermal.contracts.ThermalRisk.MODERATE
import com.elonext.poco.thermal.contracts.ThermalRisk.NORMAL
import com.elonext.poco.thermal.contracts.ThermalRisk.UNKNOWN
import com.elonext.poco.thermal.contracts.ThermalStep
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ManualClock(@Volatile var ns: Long = 1_000_000_000) : EngineClock {
    override fun wallMs(): Long = ns / 1_000_000
    override fun monotonicNs(): Long = ns
    fun seconds(value: Long) { ns += value * 1_000_000_000 }
}

class ThermalStateMachineTest {
    private val clock = ManualClock()
    private val machine = ThermalStateMachine(clock)

    @Test fun `parte de desconhecido e aceita direto a primeira leitura`() {
        assertEquals(UNKNOWN, machine.level)
        assertEquals(ThermalStep(UNKNOWN, UNKNOWN, changed = false, held = false), machine.update(UNKNOWN))
        assertEquals(ThermalStep(NORMAL, UNKNOWN, changed = true, held = false), machine.update(NORMAL))
        machine.reset()
        assertEquals(CRITICAL, machine.update(CRITICAL).level)
    }

    @Test fun `alta vale na hora e salta niveis`() {
        machine.update(NORMAL)
        assertEquals(ThermalStep(EMERGENCY, NORMAL, changed = true, held = false), machine.update(EMERGENCY))
    }

    @Test fun `desce um nivel por espera completa`() {
        machine.update(CRITICAL)
        assertTrue(machine.update(NORMAL).held)
        assertEquals(30_000L, machine.holdRemainingMs())
        for (expected in listOf(ELEVATED, MODERATE, ATTENTION, NORMAL)) {
            clock.seconds(29)
            assertFalse(machine.update(NORMAL).changed)
            clock.seconds(1)
            assertEquals(expected, machine.update(NORMAL).level)
        }
        assertNull(machine.holdRemainingMs())
    }

    @Test fun `atraso longo do relogio desce so um nivel`() {
        machine.update(EMERGENCY)
        machine.update(NORMAL)
        clock.seconds(86_400)
        assertEquals(CRITICAL, machine.update(NORMAL).level)
        assertEquals(CRITICAL, machine.update(NORMAL).level)
        assertEquals(30_000L, machine.holdRemainingMs())
    }

    @Test fun `sinal igual ou maior reinicia a espera e oscilacao nao alterna`() {
        machine.update(ELEVATED)
        repeat(50) {
            assertEquals(ELEVATED, machine.update(MODERATE).level)
            clock.seconds(20)
            assertEquals(ELEVATED, machine.update(ELEVATED).level)
            assertNull(machine.holdRemainingMs())
            clock.seconds(20)
        }
    }

    @Test fun `perder o sensor nunca relaxa um nivel alto`() {
        machine.update(CRITICAL)
        machine.update(NORMAL)
        repeat(100) {
            clock.seconds(30)
            assertEquals(CRITICAL, machine.update(UNKNOWN).level)
        }
        assertEquals(null, machine.holdRemainingMs())
        // A volta do sensor recomeça a espera inteira.
        assertEquals(CRITICAL, machine.update(NORMAL).level)
        clock.seconds(30)
        assertEquals(ELEVATED, machine.update(NORMAL).level)
        // Em nível baixo, perder o sensor sobe para desconhecido na hora.
        repeat(3) { clock.seconds(30); machine.update(NORMAL) }
        assertEquals(NORMAL, machine.level)
        assertEquals(UNKNOWN, machine.update(UNKNOWN).level)
    }

    @Test fun `relogio que recua recomeca a espera`() {
        machine.update(ELEVATED)
        machine.update(NORMAL)
        clock.ns -= 500_000_000
        machine.update(NORMAL)
        clock.ns += 29_999_999_999
        assertEquals(ELEVATED, machine.update(NORMAL).level)
        assertEquals(1L, machine.holdRemainingMs())
        clock.ns += 1
        assertEquals(MODERATE, machine.update(NORMAL).level)
    }

    @Test fun `mesma sequencia produz os mesmos niveis e nunca desce mais de um`() {
        fun run(seed: Int): List<ThermalStep> {
            val time = ManualClock()
            val target = ThermalStateMachine(time)
            val random = Random(seed)
            return List(500) {
                time.seconds(random.nextLong(0, 60))
                target.update(ThermalRisk.entries.random(random))
            }
        }
        for (seed in 0 until 20) {
            val steps = run(seed)
            assertEquals(steps, run(seed))
            for (step in steps.dropWhile { it.level == UNKNOWN }.drop(1)) assertTrue("$step", step.level.severity >= step.previous.severity - 1)
        }
    }
}
