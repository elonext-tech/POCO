package com.elonext.poco.neural.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryEnergyTest {
    private fun probe(vararg readings: BatteryReading): BatteryEnergy {
        val next = readings.iterator()
        return BatteryEnergy { next.next() }
    }

    @Test fun `contador de energia tem prioridade`() {
        val p = probe(BatteryReading(9_000_000, 4_000_000, 4_000), BatteryReading(7_500_000, 3_000_000, 4_000))
        assertEquals(0.0, p.consumedMwh()!!, 0.0); assertEquals(1.5, p.consumedMwh()!!, 1e-9)
    }

    @Test fun `queda de tensao sem queda de carga nao conta como consumo`() {
        val p = probe(BatteryReading(null, 4_000_000, 4_200), BatteryReading(null, 4_000_000, 3_900), BatteryReading(null, 3_990_000, 3_900))
        p.consumedMwh(); assertEquals(0.0, p.consumedMwh()!!, 0.0); assertEquals(39.0, p.consumedMwh()!!, 1e-9)
    }

    @Test fun `leitura ausente devolve null e nao soma o trecho perdido`() {
        val p = probe(BatteryReading(null, 4_000_000, 4_000), BatteryReading(null, null, 4_000), BatteryReading(null, 3_000_000, 4_000), BatteryReading(null, 2_999_000, 4_000))
        assertEquals(0.0, p.consumedMwh()!!, 0.0); assertNull(p.consumedMwh())
        assertEquals(0.0, p.consumedMwh()!!, 0.0); assertEquals(4.0, p.consumedMwh()!!, 1e-9)
    }
}
