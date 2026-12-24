package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 2: carregador (BI-06, BI-17). */
class ChargerScenariosTest {
    @Test fun `estados de carga distintos`() = scenario({ percent = 60 }) { lab ->
        assertEquals(ChargePhase.ON_BATTERY, lab.snapshot.phase)
        lab.change { plugged() }; assertEquals(ChargePhase.CHARGING, lab.snapshot.phase)
        lab.change { plugged(ChargeStatus.NOT_CHARGING) }; assertEquals(ChargePhase.PLUGGED_NOT_CHARGING, lab.snapshot.phase)
        lab.change { plugged(ChargeStatus.FULL, 100) }; assertEquals(ChargePhase.FULL, lab.snapshot.phase)
        lab.change { unplugged() }; assertEquals(ChargePhase.ON_BATTERY, lab.snapshot.phase)
    }

    @Test fun `ligar o carregador alivia um nivel so e depois de tempo continuo`() {
        for ((percent, before, after) in listOf(Triple(10, EnergyLevel.LOW, EnergyLevel.ATTENTION), Triple(4, EnergyLevel.CRITICAL, EnergyLevel.LOW))) scenario({ this.percent = percent }) { lab ->
            assertEquals(before, lab.level)
            lab.change { plugged() }
            assertEquals("na hora não muda", before, lab.level)
            lab.advance(29 * SECOND); assertEquals(before, lab.level)
            lab.advance(2 * SECOND); assertEquals(after, lab.level)
            repeat(20) { lab.emit(); lab.advance(MINUTE); assertEquals("mais de um nível", after, lab.level) }
            lab.change { unplugged() }
            assertEquals("tirar o carregador piora na hora", before, lab.level)
        }
    }

    @Test fun `na tomada sem carregar nao alivia`() = scenario({ percent = 10 }) { lab ->
        lab.change { plugged(ChargeStatus.NOT_CHARGING) }
        lab.advance(20 * MINUTE)
        assertEquals(EnergyLevel.LOW, lab.level)
    }

    @Test fun `na tomada com carga caindo vale como fora da tomada`() = scenario({ percent = 14 }) { lab ->
        lab.change { plugged() }
        for (percent in 13 downTo 9) { lab.advance(MINUTE); lab.percent(percent) }
        assertEquals(ChargePhase.PLUGGED_DRAINING, lab.snapshot.phase)
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.advance(20 * MINUTE)
        assertEquals("sem alívio enquanto cai", EnergyLevel.LOW, lab.level)
        val scheduling = lab.controller.scheduler.submit("longo", EnergyNeed.CHARGING, heavy = false) {}
        assertTrue("$scheduling", scheduling is Scheduling.Deferred)
        assertTrue(lab.controller.chargingFits(MINUTE) != WindowFit.YES)
    }

    @Test fun `carga que volta a subir deixa de ser tratada como caindo`() = scenario({ percent = 50 }) { lab ->
        lab.change { plugged() }
        for (percent in 49 downTo 46) { lab.advance(MINUTE); lab.percent(percent) }
        assertEquals(ChargePhase.PLUGGED_DRAINING, lab.snapshot.phase)
        for (percent in 47..52) { lab.advance(MINUTE); lab.percent(percent) }
        assertEquals(ChargePhase.CHARGING, lab.snapshot.phase)
    }

    @Test fun `cabo com mau contato nao alivia nem multiplica esperas`() = scenario({ percent = 10 }) { lab ->
        val before = lab.phone.samples
        repeat(240) {
            lab.change { if (it % 2 == 0) plugged() else unplugged() }
            assertEquals("troca $it", EnergyLevel.LOW, lab.level)
            assertTrue("esperas: ${lab.waits}", lab.waits <= 1)
            assertEquals(1, lab.phone.listeners)
            lab.advance(5 * SECOND)
        }
        assertTrue("leituras: ${lab.phone.samples - before}", lab.phone.samples - before <= 3 * 240)
        lab.change { unplugged() }; lab.advance(MINUTE)
        assertEquals(0, lab.waits)
    }

    @Test fun `leitura do sistema que chega depois do aviso e percebida sem novo aviso`() = scenario({ plugged(percent = 10) }) { lab ->
        lab.advance(5 * MINUTE)
        lab.emit() // o cabo saiu, mas o Android ainda devolve o valor antigo
        assertEquals(ChargePhase.CHARGING, lab.snapshot.phase)
        lab.advance(SECOND)
        lab.phone.unplugged()
        lab.advance(3 * SECOND)
        assertEquals(ChargePhase.ON_BATTERY, lab.snapshot.phase)
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.advance(MINUTE)
        assertEquals("a conferência não vira consulta periódica", 0, lab.waits)
    }

    @Test fun `abrir o aplicativo ja na tomada com pouca carga nunca vale como normal`() = scenario({ plugged(percent = 10) }) { lab ->
        repeat(30) { assertTrue("${lab.level}", lab.level.severity >= EnergyLevel.ATTENTION.severity); lab.advance(MINUTE) }
    }

    @Test fun `janela de carga responde sim, nao ou desconhecido`() = scenario({ plugged(percent = 50); chargeRemainingMs = HOUR }) { lab ->
        assertEquals(WindowFit.YES, lab.controller.chargingFits(20 * MINUTE))
        assertEquals(WindowFit.NO, lab.controller.chargingFits(2 * HOUR))
        lab.change { chargeRemainingMs = null }
        assertEquals("sem previsão", WindowFit.UNKNOWN, lab.controller.chargingFits(MINUTE))
        lab.change { plugged(ChargeStatus.FULL, 100) }
        assertEquals(WindowFit.YES, lab.controller.chargingFits(5 * HOUR))
        lab.change { plugged(ChargeStatus.NOT_CHARGING, 50); chargeRemainingMs = HOUR }
        assertTrue(lab.controller.chargingFits(MINUTE) != WindowFit.YES)
        lab.change { unplugged(50) }
        assertTrue(lab.controller.chargingFits(MINUTE) != WindowFit.YES)
    }

    @Test fun `previsao antiga do Android desconta o tempo que ja passou`() = scenario({ plugged(percent = 50); chargeRemainingMs = HOUR }) { lab ->
        lab.advance(50 * MINUTE)
        lab.phone.failSample = true // sem leitura nova, a janela de 1 h já não existe
        assertTrue(lab.controller.chargingFits(50 * MINUTE) != WindowFit.YES)
    }

    @Test fun `condicoes para o agendador do Android`() {
        for (heavy in listOf(false, true)) for (network in listOf(false, true)) {
            val charging = ChargingWindow.constraints(EnergyNeed.CHARGING, heavy, network)
            assertTrue(charging.requiresCharging)
            val light = ChargingWindow.constraints(EnergyNeed.BATTERY_OK, heavy, network)
            assertTrue(light.requiresBatteryNotLow)
            assertEquals(false, light.requiresCharging)
            assertEquals(network, charging.requiresUnmeteredNetwork)
        }
    }
}
