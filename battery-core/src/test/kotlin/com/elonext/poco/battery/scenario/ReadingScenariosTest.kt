package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Cenário 3: leituras defeituosas nunca viram bateria cheia (BI-02, BI-04). */
class ReadingScenariosTest {
    private fun assertCareful(lab: Lab, message: String = "") {
        assertTrue("$message: ${lab.level}", lab.level.severity >= EnergyLevel.UNKNOWN.severity)
        assertEquals(lab.level, lab.controller.limits().level)
    }

    @Test fun `leitura vazia e nivel desconhecido`() = scenario({ percent = null; status = null; plug = null; millivolts = null }) { lab ->
        assertEquals(EnergyLevel.UNKNOWN, lab.level)
        assertTrue(EnergyReason.NO_READING in lab.snapshot.reasons)
        assertTrue(ReadingIssue.NO_READING in lab.snapshot.issues)
        assertEquals(ChargePhase.UNKNOWN, lab.snapshot.phase)
        assertNull(lab.snapshot.autonomy)
        assertNull(lab.snapshot.consumption.milliwatts)
    }

    @Test fun `campo ausente continua ausente`() = scenario({ millivolts = null; plug = null }) { lab ->
        val sample = checkNotNull(lab.snapshot.sample)
        assertNull(sample.millivolts); assertNull(sample.chargeUah); assertNull(sample.energyNwh); assertNull(sample.plug); assertNull(sample.lowFlag)
        assertEquals(80, sample.percent)
    }

    @Test fun `porcentagem fora da faixa e apagada com motivo`() {
        for (bad in listOf(-1, 101, 255, Int.MIN_VALUE, Int.MAX_VALUE)) {
            scenario({ percent = bad }) { lab ->
                assertEquals("$bad", EnergyLevel.UNKNOWN, lab.level)
                assertTrue("$bad: ${lab.snapshot.issues}", ReadingIssue.INVALID_VALUE in lab.snapshot.issues)
                assertNull(lab.snapshot.sample?.percent)
            }
            scenario({ percent = 4 }) { lab -> lab.percent(bad); lab.advance(5 * MINUTE); assertEquals("$bad não melhora", EnergyLevel.CRITICAL, lab.level) }
        }
    }

    @Test fun `tensao e contadores impossiveis sao apagados`() = scenario({ millivolts = 0; chargeUah = -5; energyNwh = Long.MIN_VALUE }) { lab ->
        val sample = checkNotNull(lab.snapshot.sample)
        assertNull(sample.millivolts); assertNull(sample.chargeUah); assertNull(sample.energyNwh)
        assertTrue(ReadingIssue.INVALID_VALUE in lab.snapshot.issues)
    }

    @Test fun `leitura do futuro, velha ou fora de ordem e descartada`() {
        for ((skew, issue) in listOf(HOUR to ReadingIssue.FUTURE_TIMESTAMP, -11 * MINUTE to ReadingIssue.STALE, -30 * SECOND to ReadingIssue.OUT_OF_ORDER)) {
            scenario({ percent = 4 }) { lab ->
                lab.advance(10 * SECOND)
                lab.change { percent = 100; skewMs = skew }
                assertEquals("$issue", EnergyLevel.CRITICAL, lab.level)
                assertTrue("$issue em ${lab.snapshot.issues}", issue in lab.snapshot.issues)
                lab.advance(5 * MINUTE)
                assertEquals("$issue: não melhora com o tempo", EnergyLevel.CRITICAL, lab.level)
            }
            if (issue != ReadingIssue.OUT_OF_ORDER) scenario({ percent = 100; skewMs = skew }) { lab ->
                assertEquals("$issue no começo", EnergyLevel.UNKNOWN, lab.level)
                assertTrue("$issue em ${lab.snapshot.issues}", issue in lab.snapshot.issues)
            }
        }
    }

    @Test fun `relogio do aparelho que recua nao trava leituras futuras`() = scenario({ percent = 50 }) { lab ->
        lab.advance(MINUTE)
        lab.change { percent = 90; skewMs = HOUR }
        lab.change { percent = 10; skewMs = 0 }
        assertEquals("a leitura boa depois da ruim volta a valer", EnergyLevel.LOW, lab.level)
    }

    @Test fun `sinais contraditorios sao marcados e nao melhoram o nivel`() {
        val lies = listOf<FakeBattery.() -> Unit>(
            { percent = 90; plug = PlugSource.NONE; status = ChargeStatus.CHARGING },
            { percent = 20; plug = PlugSource.AC; status = ChargeStatus.FULL },
        )
        lies.forEachIndexed { i, lie ->
            scenario({ percent = 4 }) { lab ->
                lab.change(lie)
                assertTrue("caso $i: ${lab.snapshot.issues}", ReadingIssue.CONTRADICTION in lab.snapshot.issues)
                assertTrue("caso $i", EnergyReason.CONTRADICTION in lab.snapshot.reasons)
                repeat(10) { lab.advance(MINUTE); lab.emit(); assertEquals("caso $i", EnergyLevel.CRITICAL, lab.level) }
            }
        }
    }

    @Test fun `sinais contraditorios na primeira leitura nao tiram do desconhecido para o normal`() {
        for ((plug, status) in listOf(PlugSource.NONE to ChargeStatus.CHARGING, PlugSource.NONE to ChargeStatus.FULL)) scenario({ percent = 95; this.plug = plug; this.status = status }) { lab ->
            if (ReadingIssue.CONTRADICTION in lab.snapshot.issues) assertCareful(lab, "$plug $status, ${lab.snapshot.issues}")
            lab.advance(5 * MINUTE); lab.emit()
            if (ReadingIssue.CONTRADICTION in lab.snapshot.issues) assertCareful(lab, "$plug $status depois")
        }
    }

    @Test fun `excecao do fabricante vira ausencia registrada sem o texto dela`() {
        scenario({ failSample = true; failConditions = true; failCapabilities = true; failListen = true }) { lab ->
            assertEquals(EnergyLevel.UNKNOWN, lab.level)
            assertTrue(lab.snapshot.capabilities.limitations.isNotEmpty())
            assertFalse(lab.controller.diagnostics.export().contains(FakeBattery.SECRET))
        }
        scenario({ percent = 4 }) { lab ->
            lab.change { failSample = true; percent = 100 }
            lab.advance(5 * MINUTE)
            assertEquals(EnergyLevel.CRITICAL, lab.level)
            lab.controller.refresh()
            assertFalse(lab.controller.diagnostics.export().contains(FakeBattery.SECRET))
        }
    }

    @Test fun `leitura boa que envelhece deixa de valer na proxima decisao`() = scenario({ percent = 90 }) { lab ->
        assertEquals(EnergyLevel.NORMAL, lab.level)
        lab.phone.failSample = true
        lab.advance(11 * MINUTE)
        val policy = lab.controller.control.adjust(roomy(), com.elonext.poco.core.contracts.SystemState())
        assertEquals(EnergyLevel.UNKNOWN, lab.level)
        assertTrue(policy.memoryBudgetMb < roomy().memoryBudgetMb)
    }

    @Test fun `leitura que falha no meio e volta se recupera`() = scenario({ percent = 90 }) { lab ->
        lab.change { failSample = true }; lab.advance(11 * MINUTE); lab.emit()
        assertCareful(lab)
        lab.change { failSample = false }; lab.advance(2 * MINUTE)
        assertEquals(EnergyLevel.NORMAL, lab.level)
    }

    @Test fun `corrente instantanea nao muda decisao nenhuma`() {
        val outcomes = listOf(null, 0L, -900_000L, 900_000L, 900L, Long.MIN_VALUE, Long.MAX_VALUE).map { current ->
            val seen = mutableListOf<Any?>()
            scenario({ percent = 60; currentUa = current; chargeUah = 3_000_000 }) { lab ->
                repeat(40) { lab.change { percent = 60 - it; chargeUah = 3_000_000L - it * 50_000 }; seen.add(listOf(lab.level, lab.snapshot.phase, lab.snapshot.consumption, lab.snapshot.autonomy, lab.snapshot.issues)); lab.advance(MINUTE) }
            }
            seen
        }
        assertEquals(1, outcomes.toSet().size)
    }

    @Test fun `leituras defeituosas sorteadas nunca viram bateria cheia`() {
        for (seed in 1..200) {
            val random = Random(seed)
            fun FakeBattery.corrupt() {
                failSample = false; skewMs = 0; percent = null
                when (random.nextInt(5)) {
                    0 -> failSample = true
                    1 -> percent = if (random.nextBoolean()) random.nextInt(101, 100_000) else -random.nextInt(1, 100_000)
                    2 -> { percent = 100; skewMs = random.nextLong(HOUR, 100 * HOUR) }
                    3 -> { percent = 100; skewMs = -random.nextLong(11 * MINUTE, HOUR) }
                    else -> { status = ChargeStatus.entries.random(random); plug = PlugSource.entries.random(random) }
                }
                millivolts = random.nextInt(); chargeUah = random.nextLong(); energyNwh = random.nextLong()
            }
            scenario({ corrupt() }) { lab -> repeat(20) { assertCareful(lab, "semente $seed"); lab.advance(random.nextLong(0, 3 * MINUTE)); lab.change { corrupt() } } }
        }
    }
}
