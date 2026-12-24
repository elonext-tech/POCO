package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 1: descarga, bordas, piora imediata e melhora por etapas (BI-01, BI-03, BI-05, BI-10). */
class LevelScenariosTest {
    private fun expected(percent: Int) = when {
        percent > 30 -> EnergyLevel.NORMAL
        percent > 15 -> EnergyLevel.ATTENTION
        percent > 5 -> EnergyLevel.LOW
        else -> EnergyLevel.CRITICAL
    }

    @Test fun `descarga de 100 a 1 percorre os quatro niveis na hora e sem voltar`() = scenario({ percent = 100 }) { lab ->
        for (percent in 100 downTo 1) {
            lab.percent(percent)
            assertEquals("$percent%", expected(percent), lab.level)
            assertEquals("$percent%", lab.level, lab.controller.limits().level)
            assertTrue("$percent% sem motivo", lab.level == EnergyLevel.NORMAL || lab.snapshot.reasons.isNotEmpty())
            lab.advance(5 * MINUTE)
        }
        assertEquals(WORSENING.zipWithNext(), lab.controller.diagnostics.history().map { it.from to it.to }.filter { it.first != EnergyLevel.UNKNOWN })
    }

    @Test fun `cada nivel publicado informa os motivos`() {
        for (percent in listOf(3, 10, 25, null, 80)) scenario({ this.percent = percent }) { lab -> assertTrue("$percent% ${lab.level} sem motivo", lab.snapshot.reasons.isNotEmpty()) }
    }

    @Test fun `bordas de cada limite em todos os perfis`() {
        for (profile in PROFILES) {
            val edges = listOf(profile.attentionPercent to EnergyLevel.ATTENTION, profile.lowPercent to EnergyLevel.LOW, profile.criticalPercent to EnergyLevel.CRITICAL)
            for ((edge, worse) in edges) for ((percent, level) in listOf(edge + 1 to WORSENING[WORSENING.indexOf(worse) - 1], edge to worse, edge - 1 to worse)) {
                scenario({ this.percent = percent }, profile) { lab -> assertEquals("${profile.size} $percent%", level, lab.level) }
            }
        }
    }

    @Test fun `queda brusca pula direto para o pior nivel`() = scenario({ percent = 90 }) { lab ->
        assertEquals(EnergyLevel.NORMAL, lab.level)
        lab.percent(4)
        assertEquals(EnergyLevel.CRITICAL, lab.level)
        assertTrue(EnergyReason.PERCENT in lab.snapshot.reasons)
    }

    @Test fun `melhora exige margem de carga e tempo continuo`() = scenario({ percent = 15 }) { lab ->
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.percent(16); lab.advance(9 * MINUTE)
        assertEquals("um ponto acima do limite não basta", EnergyLevel.LOW, lab.level)
        lab.percent(25); lab.advance(29 * SECOND)
        assertEquals("faltou tempo", EnergyLevel.LOW, lab.level)
        assertTrue("a melhora segurada precisa aparecer", EnergyReason.HELD in lab.snapshot.reasons)
        lab.advance(2 * SECOND)
        assertEquals("melhora sem novo aviso do Android", EnergyLevel.ATTENTION, lab.level)
        lab.advance(HOUR)
        assertEquals(EnergyLevel.ATTENTION, lab.level)
    }

    @Test fun `melhora sobe um degrau por vez`() = scenario({ percent = 3 }) { lab ->
        lab.percent(100)
        val seen = mutableListOf(lab.nowMs to lab.level)
        repeat(300) { lab.advance(SECOND); if (lab.level != seen.last().second) seen += lab.nowMs to lab.level }
        assertEquals(WORSENING.reversed(), seen.map { it.second })
        seen.zipWithNext { a, b -> assertTrue("degraus em ${b.first - a.first} ms", b.first - a.first >= 30_000) }
    }

    @Test fun `piora no meio da espera zera o tempo de melhora`() = scenario({ percent = 10 }) { lab ->
        lab.percent(60); lab.advance(25 * SECOND)
        lab.percent(10); lab.advance(SECOND)
        lab.percent(60); lab.advance(25 * SECOND)
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.advance(6 * SECOND)
        assertEquals(EnergyLevel.ATTENTION, lab.level)
    }

    @Test fun `oscilar em torno do limite nao alterna o nivel`() {
        for ((edge, worse) in listOf(30 to EnergyLevel.ATTENTION, 15 to EnergyLevel.LOW, 5 to EnergyLevel.CRITICAL)) for (period in listOf(1 * SECOND, 10 * SECOND, 45 * SECOND, 3 * MINUTE)) {
            scenario({ percent = edge + 1 }) { lab ->
                val before = lab.controller.diagnostics.history().size
                repeat(80) { lab.percent(if (it % 2 == 0) edge else edge + 1); lab.advance(period); assertEquals("limite $edge, período $period", worse, lab.level) }
                assertEquals("limite $edge, período $period", 1, lab.controller.diagnostics.history().size - before)
            }
        }
    }

    @Test fun `oscilacao grande e rapida fica no pior nivel`() = scenario({ percent = 15 }) { lab ->
        repeat(120) { lab.percent(if (it % 2 == 0) 90 else 15); assertEquals(EnergyLevel.LOW, lab.level); lab.advance(10 * SECOND) }
    }

    @Test fun `aviso de bateria fraca do Android eleva o cuidado`() = scenario({ percent = 60 }) { lab ->
        lab.change { lowFlag = true }
        assertTrue("${lab.level}", lab.level.severity >= EnergyLevel.LOW.severity)
        assertTrue(EnergyReason.ANDROID_LOW in lab.snapshot.reasons)
    }

    @Test fun `em repouso estavel nada fica agendado nem lido`() {
        for (percent in listOf(80, 25, 10, 3)) scenario({ this.percent = percent }) { lab ->
            lab.advance(10 * MINUTE)
            assertEquals("$percent%", 0, lab.waits)
            val reads = lab.phone.samples
            lab.advance(24 * HOUR)
            assertEquals("$percent%", reads, lab.phone.samples)
            assertEquals("$percent%", 0, lab.waits)
        }
    }

    @Test fun `com trabalho a leitura e periodica e para quando ele termina`() = scenario { lab ->
        for ((activity, floor) in listOf(EnergyActivity.LIGHT to 5, EnergyActivity.HEAVY to 5)) {
            val before = lab.phone.samples
            val work = lab.controller.begin(activity)
            lab.advance(10 * MINUTE)
            val made = lab.phone.samples - before
            assertTrue("$activity: $made leituras em 10 min", made in floor..61)
            assertEquals(1, lab.waits)
            work.close(); work.close(); lab.settle(); lab.advance(5 * MINUTE)
            val after = lab.phone.samples
            lab.advance(2 * HOUR)
            assertEquals("$activity", after, lab.phone.samples)
            assertEquals(0, lab.waits)
        }
    }

    @Test fun `iniciar e parar repetidas vezes deixa no maximo um ouvinte e nenhuma espera`() = scenario { lab ->
        repeat(50) {
            lab.controller.start(); lab.controller.start(); lab.settle()
            assertEquals(1, lab.phone.listeners)
            val work = lab.controller.begin(EnergyActivity.HEAVY)
            lab.advance(SECOND)
            assertTrue(lab.waits <= 1)
            lab.controller.stop(); lab.controller.stop(); lab.settle()
            assertEquals(0, lab.phone.listeners)
            assertEquals(0, lab.waits)
            assertFalse(lab.snapshot.running)
            work.close()
        }
        val reads = lab.phone.samples
        lab.phone.emit(); lab.controller.refresh(); lab.advance(HOUR)
        assertEquals("parado não lê", reads, lab.phone.samples)
    }

    @Test fun `parado o nivel nunca e normal e um nivel critico nao melhora`() {
        scenario({ percent = 90 }) { lab -> lab.controller.stop(); assertEquals(EnergyLevel.UNKNOWN, lab.level); assertEquals(EnergyLevel.UNKNOWN, lab.controller.limits().level) }
        scenario({ percent = 3 }) { lab -> lab.controller.stop(); assertEquals(EnergyLevel.CRITICAL, lab.level) }
    }

    @Test fun `aparelho que recusa o ouvinte continua atendido`() {
        for (throws in listOf(false, true)) scenario({ acceptsListener = false; failListen = throws; percent = 80 }) { lab ->
            assertEquals(EnergyLevel.NORMAL, lab.level)
            assertTrue("limitação não registrada", lab.snapshot.capabilities.limitations.isNotEmpty())
            val host = lab.controller.guard(FakeHost())
            lab.phone.percent = 3
            lab.advance(2 * MINUTE)
            host.admit(ask(heavy = true)).refused("a admissão relê sozinha")
            assertEquals(EnergyLevel.CRITICAL, lab.level)
        }
    }

    @Test fun `perfil sai dos dados informados e nunca se diz calibrado`() {
        assertEquals(ProfileSize.COMPACT, EnergyProfiles.of(null).size)
        val full = EnergyHardware(6_500, 8, 12_000)
        for (missing in listOf(full.copy(capacityMah = null), full.copy(cores = null), full.copy(physicalMemoryMb = null))) assertEquals(ProfileSize.COMPACT, EnergyProfiles.of(missing).size)
        assertTrue(PROFILES.none { it.calibrated })
        assertEquals(ProfileSize.entries, PROFILES.map { it.size })
        assertEquals("80% de 5 Ah", 5_000, EnergyProfiles.capacityMah(80, 4_000_000))
    }
}
