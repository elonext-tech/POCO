package com.elonext.poco.battery.meter

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.Confidence
import com.elonext.poco.battery.contracts.MeterGap
import com.elonext.poco.battery.contracts.MeterSource
import com.elonext.poco.core.runtime.Backend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MeterTest {
    private val minute = 60_000_000_000L
    private fun ConsumptionMeter.feed(at: Long, charge: Long?, mv: Int? = 4_000, percent: Int? = 50, phase: ChargePhase = ChargePhase.ON_BATTERY) =
        add(BatterySample(at * minute, percent, millivolts = mv, chargeUah = charge), phase)

    @Test
    fun `consumo sai da carga e da tensao com a faixa de um degrau`() {
        val m = ConsumptionMeter { false }
        // 5 mAh por minuto a 4 V = 1200 mW.
        for (i in 0L..10) m.feed(i, 2_000_000 - i * 5_000)
        val c = m.consumption()
        assertEquals(1_200, c.milliwatts)
        assertEquals(1_080, c.minMilliwatts)
        assertEquals(1_320, c.maxMilliwatts)
        assertEquals(MeterSource.CHARGE_COUNTER, c.source)
        assertEquals(Confidence.HIGH, c.confidence)
        val a = m.autonomy()!!
        // Restam 1950 mAh a 4 V = 7800 mWh.
        assertTrue("$a", 390 in a.minMinutes..a.maxMinutes)
    }

    @Test
    fun `tensao oscilando sem carga saindo nao e consumo`() {
        val m = ConsumptionMeter { false }
        for (i in 0L..10) m.feed(i, 2_000_000, mv = 4_200 - i.toInt() * 40)
        assertEquals(MeterGap.NO_CHANGE, m.consumption().gap)
        assertNull(m.consumption().milliwatts)
    }

    @Test
    fun `sem dado suficiente fica vazio com o motivo`() {
        val m = ConsumptionMeter { false }
        assertEquals(MeterGap.NOT_ON_BATTERY, m.consumption().gap)
        m.feed(0, null)
        assertEquals(MeterGap.NO_COUNTER, m.consumption().gap)
        m.feed(1, 2_000_000, phase = ChargePhase.CHARGING)
        assertEquals(MeterGap.NOT_ON_BATTERY, m.consumption().gap)
        assertNull(m.autonomy())
        m.feed(2, 2_000_000)
        m.add(BatterySample(2 * minute + 1, 50, millivolts = 4_000, chargeUah = 1_990_000), ChargePhase.ON_BATTERY)
        assertEquals("a janela recomeçou ao sair da tomada", MeterGap.SHORT_WINDOW, m.consumption().gap)
        val emulator = ConsumptionMeter { true }
        for (i in 0L..10) emulator.feed(i, 2_000_000 - i * 5_000)
        assertEquals(MeterGap.VIRTUAL_DEVICE, emulator.consumption().gap)
        assertNull(emulator.autonomy())
    }

    @Test
    fun `contador que sobe na bateria recomeca a janela`() {
        val m = ConsumptionMeter { false }
        for (i in 0L..5) m.feed(i, 2_000_000 - i * 5_000)
        m.feed(6, 2_500_000)
        assertEquals(MeterGap.SHORT_WINDOW, m.consumption().gap)
    }

    @Test
    fun `sem contador a autonomia sai da porcentagem com baixa confianca`() {
        val m = ConsumptionMeter { false }
        m.feed(0, null, percent = 50); m.feed(10, null, percent = 49)
        assertNull("um ponto não basta", m.autonomy())
        m.feed(20, null, percent = 48)
        val a = m.autonomy()!!
        assertEquals(MeterSource.PERCENT, a.source)
        assertEquals(Confidence.LOW, a.confidence)
        assertTrue("$a", 480 in a.minMinutes..a.maxMinutes)
    }

    private class Reader { var at = 0L; var charge = 4_000_000L; var phase = ChargePhase.ON_BATTERY; var epoch = 0; var virtual = false
        fun point() = MeterPoint(BatterySample(at, 50, millivolts = 4_000, chargeUah = charge), phase, epoch, virtual) }

    private fun TaskEnergyLedger.measured(r: Reader, workload: String, backend: Backend, uah: Long, units: Int = 1): TaskEnergy? {
        val m = begin(workload, backend)
        r.at += minute; r.charge -= uah
        return m.finish(units)
    }

    @Test
    fun `energia por tarefa com mediana so depois de tres medicoes`() {
        val r = Reader(); val ledger = TaskEnergyLedger(r::point)
        assertEquals(4.0, ledger.measured(r, "modelo", Backend.GPU, 1_000, 2)!!.milliwattHours!!, 1e-9)
        ledger.measured(r, "modelo", Backend.GPU, 3_000, 2)
        assertNull(ledger.medianPerUnit("modelo", Backend.GPU))
        ledger.measured(r, "modelo", Backend.GPU, 2_000, 2)
        assertEquals(4.0, ledger.medianPerUnit("modelo", Backend.GPU)!!, 1e-9)
        assertNull(ledger.medianPerUnit("modelo", Backend.CPU_BASIC))
    }

    @Test
    fun `motivos de falta de valor`() {
        val r = Reader(); val ledger = TaskEnergyLedger(r::point)
        val a = ledger.begin("a", Backend.GPU); val b = ledger.begin("b", Backend.GPU)
        r.at += minute; r.charge -= 1_000
        assertEquals(TaskGap.SHARED, a.finish(1)!!.gap)
        assertEquals("quem terminou por último também dividiu", TaskGap.SHARED, b.finish(1)!!.gap)
        assertEquals(TaskGap.NO_CHANGE, ledger.measured(r, "a", Backend.GPU, 0)!!.gap)
        val short = ledger.begin("a", Backend.GPU); r.at += 1_000; r.charge -= 1_000
        assertEquals(TaskGap.SHORT, short.finish(1)!!.gap)
        val plugged = ledger.begin("a", Backend.GPU); r.at += minute; r.charge -= 1_000; r.epoch += 2
        assertEquals("ligou e desligou no meio", TaskGap.NOT_ON_BATTERY, plugged.finish(1)!!.gap)
        r.virtual = true
        assertEquals(TaskGap.VIRTUAL_DEVICE, ledger.measured(r, "a", Backend.GPU, 1_000)!!.gap)
        r.virtual = false
        val dropped = ledger.begin("a", Backend.GPU); dropped.close()
        assertNull(dropped.finish(1))
        assertNull(ledger.measured(r, "a", Backend.GPU, 1_000)!!.gap)
        repeat(200) { ledger.measured(r, "a", Backend.GPU, 1_000) }
        assertEquals(128, ledger.records().size)
        ledger.clear()
        assertEquals(0, ledger.records().size)
        for (bad in listOf("Texto da pessoa", "", "a".repeat(65), "João")) try { ledger.begin(bad, Backend.GPU); fail(bad) } catch (_: IllegalArgumentException) { }
    }
}
