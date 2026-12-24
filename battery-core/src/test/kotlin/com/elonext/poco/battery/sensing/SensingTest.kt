package com.elonext.poco.battery.sensing

import com.elonext.poco.battery.contracts.Autonomy
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.Confidence
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyReason
import com.elonext.poco.battery.contracts.MeterSource
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.ReadingIssue
import com.elonext.poco.battery.governor.EnergyProfiles
import com.elonext.poco.battery.STANDARD_HARDWARE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensingTest {
    private fun s(at: Long = 0, percent: Int? = 50, status: ChargeStatus? = ChargeStatus.DISCHARGING, plug: PlugSource? = PlugSource.NONE) = BatterySample(at, percent, status, plug)

    @Test
    fun `campos impossiveis sao apagados e o resto da leitura vale`() {
        val r = ReadingReliability(100)
        assertTrue(r.accept(BatterySample(0, 50, millivolts = 60_000, chargeUah = 5_000, energyNwh = 3), 0))
        val t = r.current(0)
        assertEquals(BatterySample(0, 50), t.sample)
        assertEquals(setOf(ReadingIssue.INVALID_VALUE), t.issues)
        assertFalse(r.accept(s(percent = 101), 0))
        assertNull(r.current(0).sample)
        assertEquals(setOf(ReadingIssue.INVALID_VALUE, ReadingIssue.NO_READING), r.current(0).issues)
    }

    @Test
    fun `leitura fora do tempo e descartada com o motivo`() {
        val r = ReadingReliability(100)
        assertEquals(TrustedBattery(null, setOf(ReadingIssue.NO_READING)), r.current(0))
        r.accept(s(50), 50)
        assertFalse(r.accept(s(60, 99), 55))
        assertFalse(r.accept(s(40, 99), 60))
        assertEquals(50, r.current(60).sample?.percent)
        assertEquals(setOf(ReadingIssue.FUTURE_TIMESTAMP, ReadingIssue.OUT_OF_ORDER), r.current(60).issues)
        assertFalse(r.accept(s(70, 99), 500))
        assertNull(r.current(500).sample)
        assertTrue(ReadingIssue.STALE in r.current(500).issues)
    }

    @Test
    fun `contradicoes sao marcadas`() {
        val r = ReadingReliability(100)
        r.accept(s(status = ChargeStatus.CHARGING), 0)
        assertTrue(r.current(0).contradictory)
        r.accept(s(1, 40, ChargeStatus.FULL, PlugSource.AC), 1)
        assertTrue(r.current(1).contradictory)
        r.accept(s(2, 95, ChargeStatus.FULL, PlugSource.AC), 2)
        assertFalse(r.current(2).contradictory)
    }

    @Test
    fun `fases da carga`() {
        val a = ChargeAnalyzer()
        assertEquals(ChargePhase.UNKNOWN, a.phase(null))
        assertEquals(ChargePhase.UNKNOWN, a.phase(s(plug = null)))
        assertEquals(ChargePhase.ON_BATTERY, a.phase(s()))
        assertEquals(ChargePhase.CHARGING, a.phase(s(1, 50, ChargeStatus.CHARGING, PlugSource.USB)))
        assertEquals("carregador fraco", ChargePhase.PLUGGED_DRAINING, a.phase(s(2, 49, ChargeStatus.CHARGING, PlugSource.USB)))
        assertEquals(ChargePhase.PLUGGED_DRAINING, a.phase(s(3, 49, ChargeStatus.CHARGING, PlugSource.USB)))
        assertEquals(ChargePhase.CHARGING, a.phase(s(4, 50, ChargeStatus.CHARGING, PlugSource.USB)))
        assertEquals(ChargePhase.PLUGGED_NOT_CHARGING, a.phase(s(5, 80, ChargeStatus.NOT_CHARGING, PlugSource.USB)))
        assertEquals(ChargePhase.PLUGGED_DRAINING, a.phase(s(6, 80, ChargeStatus.DISCHARGING, PlugSource.USB)))
        assertEquals(ChargePhase.FULL, a.phase(s(7, 100, ChargeStatus.FULL, PlugSource.USB)))
        assertEquals("manutenção no topo não é queda", ChargePhase.CHARGING, a.phase(s(8, 98, ChargeStatus.CHARGING, PlugSource.USB)))
    }

    @Test
    fun `bordas dos niveis e motivos`() {
        val c = LevelClassifier(EnergyProfiles.of(STANDARD_HARDWARE))
        fun level(p: Int?, phase: ChargePhase = ChargePhase.ON_BATTERY, margin: Int = 0) = c.classify(s(percent = p), phase, false, null, margin).level
        assertEquals(listOf(EnergyLevel.CRITICAL, EnergyLevel.LOW, EnergyLevel.LOW, EnergyLevel.ATTENTION, EnergyLevel.ATTENTION, EnergyLevel.NORMAL), listOf(5, 6, 15, 16, 30, 31).map { level(it) })
        assertEquals(EnergyLevel.ATTENTION, level(32, margin = 2))
        assertEquals(EnergyLevel.UNKNOWN, level(null))
        assertEquals("na tomada sem carregar não alivia", EnergyLevel.LOW, level(10, ChargePhase.PLUGGED_NOT_CHARGING))
        assertEquals(EnergyLevel.LOW, level(10, ChargePhase.PLUGGED_DRAINING))
        assertEquals(EnergyLevel.ATTENTION, level(10, ChargePhase.CHARGING))
        assertEquals(EnergyLevel.LOW, c.classify(s().copy(lowFlag = true), ChargePhase.ON_BATTERY, false, null).level)
        val saver = c.classify(null, ChargePhase.UNKNOWN, true, null)
        assertEquals(EnergyLevel.LOW, saver.level)
        assertEquals(listOf(EnergyReason.NO_READING, EnergyReason.POWER_SAVE), saver.reasons)
    }

    @Test
    fun `autonomia curta so eleva e so com alta confianca`() {
        val c = LevelClassifier(EnergyProfiles.of(STANDARD_HARDWARE))
        fun at(p: Int, minutes: Int, confidence: Confidence) = c.classify(s(percent = p), ChargePhase.ON_BATTERY, false, Autonomy(1, minutes, MeterSource.CHARGE_COUNTER, confidence)).level
        assertEquals(EnergyLevel.ATTENTION, at(50, 60, Confidence.HIGH))
        assertEquals(EnergyLevel.LOW, at(50, 20, Confidence.HIGH))
        assertEquals(EnergyLevel.NORMAL, at(50, 5, Confidence.LOW))
        assertEquals("muita autonomia não alivia", EnergyLevel.CRITICAL, at(3, 9_999, Confidence.HIGH))
    }

    @Test
    fun `maquina melhora um degrau por prazo e zera a espera a cada recaida`() {
        val m = LevelStateMachine(30)
        assertEquals(EnergyLevel.CRITICAL, m.update(EnergyLevel.CRITICAL, EnergyLevel.CRITICAL, 0))
        m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 10)
        assertEquals(30L, m.holdRemainingNs(10))
        m.update(EnergyLevel.CRITICAL, EnergyLevel.CRITICAL, 20)
        assertNull(m.holdRemainingNs(20))
        assertEquals(EnergyLevel.CRITICAL, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 30))
        assertEquals(EnergyLevel.CRITICAL, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 59))
        assertEquals(EnergyLevel.LOW, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 60))
        assertEquals(EnergyLevel.ATTENTION, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 90))
        assertEquals(EnergyLevel.NORMAL, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 120))
        assertNull(m.holdRemainingNs(120))
        assertEquals("sem leitura", EnergyLevel.UNKNOWN, m.update(EnergyLevel.UNKNOWN, EnergyLevel.UNKNOWN, 121))
        assertEquals("a leitura que volta espera o prazo", EnergyLevel.UNKNOWN, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 122))
        assertEquals(EnergyLevel.NORMAL, m.update(EnergyLevel.NORMAL, EnergyLevel.NORMAL, 152))
    }
}
