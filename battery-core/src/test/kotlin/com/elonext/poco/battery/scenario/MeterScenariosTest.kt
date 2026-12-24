package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Cenário 5: consumo e autonomia (BI-07, BI-08). */
class MeterScenariosTest {
    /** [mah] por minuto na tensão atual. */
    private fun Lab.drain(minutes: Int, uahPerMinute: Long, afterEach: () -> Unit = {}) = repeat(minutes) {
        advance(MINUTE)
        change { chargeUah = checkNotNull(chargeUah) - uahPerMinute }
        afterEach()
    }
    private fun Consumption.contains(mw: Int) = mw in checkNotNull(minMilliwatts)..checkNotNull(maxMilliwatts)

    // 10 mAh por minuto = 600 mA; a 4,000 V, 2400 mW.
    @Test fun `consumo confere com a conta feita a mao`() = scenario({ chargeUah = 4_000_000 }) { lab ->
        lab.drain(10, 10_000)
        val c = lab.snapshot.consumption
        assertEquals("$c", 2_400.0, checkNotNull(c.milliwatts).toDouble(), 2.0)
        assertTrue("$c", c.contains(2_400))
        assertEquals(MeterSource.CHARGE_COUNTER, c.source)
        assertEquals(10 * MINUTE, c.windowMs)
        assertNull(c.gap)
        assertNotNull(c.confidence)
    }

    // 2 W por 10 min = 333,333 mWh.
    @Test fun `contador de energia tem preferencia e confere com a conta`() = scenario({ energyNwh = 15_000_000_000; chargeUah = 4_000_000 }) { lab ->
        repeat(10) { lab.advance(MINUTE); lab.change { energyNwh = checkNotNull(energyNwh) - 33_333_333; chargeUah = checkNotNull(chargeUah) - 50_000 } }
        val c = lab.snapshot.consumption
        assertEquals(MeterSource.ENERGY_COUNTER, c.source)
        assertEquals("$c", 2_000.0, checkNotNull(c.milliwatts).toDouble(), 2.0)
        assertTrue(c.contains(2_000))
    }

    @Test fun `faixa contem o consumo real com contador em degraus`() {
        for (seed in 1..60) {
            val random = Random(seed)
            val milliamps = random.nextInt(200, 1_500)
            val step = listOf(1_000L, 2_500L, 5_000L, 10_000L, 25_000L).random(random)
            val period = random.nextLong(20, 90) * SECOND
            scenario({ chargeUah = 4_000_000; millivolts = 3_900 }) { lab ->
                val startUah = 4_000_000 + random.nextLong(0, step)
                fun counter() = (startUah - milliamps * lab.scheduler.currentTime / 3_600) / step * step
                lab.change { chargeUah = counter() }
                val truth = milliamps * 3.9
                repeat((25 * MINUTE / period).toInt()) {
                    lab.advance(period); lab.change { chargeUah = counter() }
                    val c = lab.snapshot.consumption
                    if (c.milliwatts != null) assertTrue("semente $seed, degrau $step, ${it + 1}ª leitura de ${period / 1000} s: real $truth, $c", truth >= checkNotNull(c.minMilliwatts) * 0.99 - 1 && truth <= checkNotNull(c.maxMilliwatts) * 1.01 + 1)
                }
                assertNotNull("semente $seed sem valor após 25 min: ${lab.snapshot.consumption}", lab.snapshot.consumption.milliwatts)
            }
        }
    }

    @Test fun `tensao oscilando sem carga saindo nao e consumo`() = scenario({ chargeUah = 4_000_000 }) { lab ->
        repeat(20) {
            lab.advance(MINUTE); lab.change { millivolts = 4_100 - (it % 5) * 60 }
            assertNull("${lab.snapshot.consumption}", lab.snapshot.consumption.milliwatts)
        }
        assertEquals(MeterGap.NO_CHANGE, lab.snapshot.consumption.gap)
        assertNull(lab.snapshot.autonomy)
    }

    @Test fun `contador que sobe fora da tomada nunca gera valor errado`() = scenario({ chargeUah = 3_000_000 }) { lab ->
        lab.drain(10, 10_000)
        lab.advance(MINUTE); lab.change { chargeUah = checkNotNull(chargeUah) + 200_000 }
        val check = { lab.snapshot.consumption.let { c -> assertTrue("$c", c.milliwatts == null || c.contains(2_400)) } }
        check(); lab.drain(15, 10_000, check)
        assertNotNull(lab.snapshot.consumption.milliwatts)
    }

    @Test fun `trocar o carregador no meio recomeca e nao mistura periodos`() = scenario({ chargeUah = 3_000_000 }) { lab ->
        lab.drain(10, 10_000)
        lab.change { plugged() }
        assertEquals(MeterGap.NOT_ON_BATTERY, lab.snapshot.consumption.gap)
        assertNull(lab.snapshot.consumption.milliwatts); assertNull(lab.snapshot.autonomy)
        repeat(5) { lab.advance(MINUTE); lab.change { chargeUah = checkNotNull(chargeUah) + 30_000 }; assertNull(lab.snapshot.consumption.milliwatts) }
        lab.change { unplugged() }
        assertNull("período novo", lab.snapshot.consumption.milliwatts)
        // Agora a metade: 5 mAh por minuto = 1200 mW. Qualquer mistura aparece.
        lab.drain(10, 5_000) { lab.snapshot.consumption.let { c -> assertTrue("$c", c.milliwatts == null || c.contains(1_200) && !c.contains(2_400) || c.windowMs < 3 * MINUTE) } }
        assertEquals(1_200.0, checkNotNull(lab.snapshot.consumption.milliwatts).toDouble(), 2.0)
        assertEquals(10 * MINUTE, lab.snapshot.consumption.windowMs)
    }

    @Test fun `emulador, janela curta e falta de contador deixam vazio com motivo`() {
        scenario({ chargeUah = 4_000_000; capabilities = capabilities.copy(virtual = true) }) { lab ->
            lab.drain(10, 10_000)
            assertNull(lab.snapshot.consumption.milliwatts)
            assertEquals(MeterGap.VIRTUAL_DEVICE, lab.snapshot.consumption.gap)
            assertNull("bateria simulada não tem autonomia", lab.snapshot.autonomy)
        }
        scenario({ chargeUah = 4_000_000 }) { lab ->
            lab.advance(30 * SECOND); lab.change { chargeUah = 3_990_000 }
            assertNull(lab.snapshot.consumption.milliwatts)
            assertEquals(MeterGap.SHORT_WINDOW, lab.snapshot.consumption.gap)
        }
        scenario { lab ->
            repeat(10) { lab.advance(MINUTE); lab.emit() }
            assertNull(lab.snapshot.consumption.milliwatts)
            assertEquals(MeterGap.NO_COUNTER, lab.snapshot.consumption.gap)
        }
    }

    @Test fun `parar e voltar nao emenda o periodo em que ninguem olhava`() = scenario({ chargeUah = 4_000_000 }) { lab ->
        lab.drain(5, 10_000)
        lab.controller.stop()
        lab.advance(3 * HOUR); lab.phone.chargeUah = 2_000_000
        lab.controller.start(); lab.settle()
        assertNull("${lab.snapshot.consumption}", lab.snapshot.consumption.milliwatts)
    }

    @Test fun `autonomia contem o tempo real de uma descarga sintetica pelo contador`() {
        for ((milliamps, step) in listOf(400 to 1_000L, 900 to 5_000L, 1_300 to 10_000L)) scenario({ percent = 100; chargeUah = 5_000_000; millivolts = 3_850 }) { lab ->
            val totalMs = 5_000L * HOUR / milliamps
            var checked = 0
            while (lab.scheduler.currentTime < totalMs * 95 / 100) {
                lab.advance(MINUTE)
                val left = 5_000_000 - milliamps * lab.scheduler.currentTime / 3_600
                lab.change { percent = (left / 50_000).toInt(); chargeUah = left / step * step }
                lab.snapshot.autonomy?.let {
                    val real = (totalMs - lab.scheduler.currentTime).toDouble() / MINUTE
                    checked++
                    assertTrue("$milliamps mA: real $real min, $it", real >= it.minMinutes - 1 && real <= it.maxMinutes + 1)
                    assertEquals(MeterSource.CHARGE_COUNTER, it.source)
                }
            }
            assertTrue("$milliamps mA: só $checked estimativas", checked > 50)
        }
    }

    @Test fun `autonomia so pela porcentagem contem o tempo real e tem confianca baixa`() = scenario({ percent = 100 }) { lab ->
        var checked = 0
        for (minute in 1..450) {
            lab.advance(MINUTE)
            // 1% a cada 5 min; o Android arredonda para cima.
            lab.change { percent = 100 - minute / 5 }
            lab.snapshot.autonomy?.let {
                checked++
                assertTrue("minuto $minute, real ${500 - minute}: $it", 500 - minute in it.minMinutes - 1..it.maxMinutes + 1)
                assertEquals(MeterSource.PERCENT, it.source); assertEquals(Confidence.LOW, it.confidence)
            }
        }
        assertTrue("só $checked estimativas", checked > 100)
    }

    // 1700 mAh a 4 V = 6800 mWh; 60 mAh por minuto = 14 400 mW: 28 min.
    @Test fun `autonomia curta comprovada eleva o cuidado`() = scenario({ percent = 60; chargeUah = 3_000_000 }) { lab ->
        lab.drain(22, 60_000)
        lab.change { percent = 40 }
        val autonomy = checkNotNull(lab.snapshot.autonomy)
        assertEquals("$autonomy", Confidence.HIGH, autonomy.confidence)
        assertTrue("$autonomy", 28 in autonomy.minMinutes..autonomy.maxMinutes)
        assertTrue("${lab.level}", lab.level.severity >= EnergyLevel.ATTENTION.severity)
        assertTrue(EnergyReason.SHORT_AUTONOMY in lab.snapshot.reasons)
    }

    @Test fun `autonomia longa nunca reduz o cuidado`() = scenario({ percent = 10; chargeUah = 500_000 }) { lab ->
        lab.drain(40, 200) { assertEquals(EnergyLevel.LOW, lab.level) }
        lab.drain(25, 1_000) { assertEquals(EnergyLevel.LOW, lab.level) }
        assertTrue("${lab.snapshot.autonomy}", checkNotNull(lab.snapshot.autonomy).minMinutes > 180)
    }

    @Test fun `carregando ou sem dados nao ha autonomia`() = scenario({ plugged(percent = 50); chargeUah = 2_000_000 }) { lab ->
        repeat(20) { lab.advance(MINUTE); lab.change { chargeUah = checkNotNull(chargeUah) + 20_000; percent = 50 + it }; assertNull(lab.snapshot.autonomy) }
        lab.change { unplugged() }
        assertNull(lab.snapshot.autonomy)
    }
}
