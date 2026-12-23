@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.scenario

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.RiskReason
import com.elonext.poco.thermal.contracts.SensorIssue
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalSignal
import com.elonext.poco.thermal.sensing.SensorReliability
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenários 1 a 11: do sinal ao nível. */
class SignalScenariosTest {
    @Test fun `cenario 01 - temperatura normal mantem o nivel normal e o orcamento cheio`() = scenario {
        assertEquals(ThermalRisk.NORMAL, level)
        assertTrue(snapshot.running)
        assertFalse(snapshot.recovery.active)
        advance(600_000)
        assertEquals(ThermalRisk.NORMAL, level)
        assertEquals(ThermalRisk.NORMAL, controller.limits().risk)
        assertEquals(1, platform.listeners)
    }

    @Test fun `cenario 02 - aumento gradual do estado do Android sobe nivel a nivel na hora`() = scenario {
        for ((state, risk) in RISING) {
            heat(state)
            assertEquals(risk, level)
            assertEquals(risk, controller.limits().risk)
            advance(5_000)
            assertEquals(risk, level)
        }
    }

    @Test fun `cenario 02 - aumento gradual da margem e avisado antes do limiar severo e nunca recua`() = scenario {
        controller.begin(ThermalActivity.HEAVY).use {
            var margin = 0.30f
            var previous = level
            var warnedAt: Float? = null
            while (margin < 1.10f) {
                platform.margin = margin
                advance(15_000)
                assertTrue("recuou de $previous para $level em $margin", level.severity >= previous.severity)
                if (warnedAt == null && level.severity > ThermalRisk.NORMAL.severity) warnedAt = margin
                previous = level
                margin += 0.05f
            }
            assertTrue("aviso em $warnedAt", warnedAt != null && warnedAt < 0.99f)
            assertAtLeast(ThermalRisk.ELEVATED, level)
        }
    }

    @Test fun `cenario 03 - aumento repentino salta direto para o critico sem esperar`() = scenario {
        val before = scheduler.currentTime
        heat(ThermalState.CRITICAL)
        assertEquals(ThermalRisk.CRITICAL, level)
        assertEquals(before, scheduler.currentTime)
        assertTrue(RiskReason.ANDROID_STATUS in snapshot.assessment.reasons)
    }

    @Test fun `cenario 03 - pico isolado da margem abaixo do limiar nao leva a nivel alto`() = scenario {
        controller.begin(ThermalActivity.HEAVY).use {
            advance(60_000)
            platform.margin = 0.5f
            advance(12_000)
            platform.margin = 0.3f
            advance(12_000)
            assertTrue("nível $level", level.severity < ThermalRisk.ELEVATED.severity)
        }
    }

    @Test fun `cenario 06 - recuperacao gradual desce um nivel por vez e devolve o orcamento em etapas`() = scenario {
        heat(ThermalState.CRITICAL, 1.3f)
        var ran = false
        controller.background.submit("adiado", heavy = true) { ran = true }
        advance(20_000)
        assertFalse("trabalho pesado não pode rodar em crítico", ran)
        heat(ThermalState.NONE, 0.2f)
        assertEquals("a melhora não vale na hora", ThermalRisk.CRITICAL, level)
        var previous = level
        var changedAt = scheduler.currentTime
        var partial = false
        repeat(3_600) {
            advance(1_000)
            if (level != previous) {
                assertEquals("desceu mais de um nível", previous.severity - 1, level.severity)
                assertTrue("desceu cedo demais", scheduler.currentTime - changedAt >= 29_000)
                changedAt = scheduler.currentTime
                previous = level
            }
            if (snapshot.recovery.active) partial = true
        }
        assertEquals(ThermalRisk.NORMAL, level)
        assertTrue("o orçamento deveria voltar em etapas", partial)
        assertEquals(100, snapshot.recovery.percent)
        assertTrue("o trabalho adiado deveria voltar depois da recuperação", ran)
    }

    @Test fun `cenario 06 - nova alta durante a recuperacao vale na hora e reinicia a espera`() = scenario {
        heat(ThermalState.CRITICAL, 1.3f)
        heat(ThermalState.NONE, 0.2f)
        advance(90_000)
        assertTrue(level.severity < ThermalRisk.CRITICAL.severity)
        heat(ThermalState.EMERGENCY, 1.5f)
        assertEquals(ThermalRisk.EMERGENCY, level)
        heat(ThermalState.NONE, 0.2f)
        advance(20_000)
        assertEquals(ThermalRisk.EMERGENCY, level)
    }

    @Test fun `cenario 06 - sinal oscilando no limite nao alterna o nivel`() = scenario {
        heat(ThermalState.SEVERE)
        repeat(60) {
            heat(ThermalState.MODERATE); advance(5_000)
            assertEquals(ThermalRisk.ELEVATED, level)
            heat(ThermalState.SEVERE); advance(5_000)
            assertEquals(ThermalRisk.ELEVATED, level)
        }
    }

    @Test fun `cenario 07 - sensor indisponivel leva a desconhecido com limites de cautela`() = scenario(setup = {
        silently(ThermalState.UNKNOWN); margin = null; heat = null; acceptsListener = false
        capability = capability.copy(status = Support.UNSUPPORTED, headroom = Support.UNSUPPORTED, batteryTemperature = Support.UNSUPPORTED)
    }) {
        advance(60_000); refresh()
        assertEquals(ThermalRisk.UNKNOWN, level)
        assertFalse(snapshot.readings.reliable)
        assertTrue(RiskReason.NO_RELIABLE_READING in snapshot.assessment.reasons)
    }

    @Test fun `cenario 07 - plataforma que lanca em tudo nao derruba o controlador nem deixa ouvinte`() = scenario(setup = {
        failCapabilities = true; failListen = true; failStatus = true; failHeadroom = true; failBattery = true
    }) {
        controller.begin(ThermalActivity.HEAVY).use { repeat(20) { refresh(); advance(10_000) } }
        assertNotEquals(ThermalRisk.NORMAL, level)
        assertEquals(0, platform.listeners)
    }

    @Test fun `cenario 07 - sem margem nem bateria o estado do Android continua valendo`() = scenario(setup = { failHeadroom = true; failBattery = true }) {
        for ((state, risk) in RISING) { heat(state); refresh(); assertEquals(risk, level) }
    }

    @Test fun `cenario 08 - margem invalida e falta de leitura e nunca margem segura`() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) scenario(setup = {
            silently(ThermalState.UNKNOWN); margin = invalid; acceptsListener = false
        }) {
            controller.begin(ThermalActivity.HEAVY).use {
                repeat(6) {
                    refresh(); advance(10_000)
                    assertNull("margem $invalid aceita", snapshot.readings.headroom)
                    assertEquals("margem $invalid", ThermalRisk.UNKNOWN, level)
                }
            }
            assertNotEquals("valor inválido não comprova suporte", Support.SUPPORTED, snapshot.capabilities.headroom)
        }
    }

    @Test fun `cenario 08 - margem NaN nao baixa o nivel dado pelo Android`() = scenario(setup = { margin = Float.NaN }) {
        heat(ThermalState.SEVERE)
        controller.begin(ThermalActivity.HEAVY).use { advance(120_000) }
        assertEquals(ThermalRisk.ELEVATED, level)
    }

    @Test fun `cenario 09 - margem vencida deixa de valer durante o trabalho`() = scenario(setup = { silently(ThermalState.UNKNOWN); acceptsListener = false }) {
        controller.begin(ThermalActivity.HEAVY).use {
            advance(30_000)
            assertEquals(0.3f, snapshot.readings.headroom)
            platform.margin = Float.NaN
            advance(90_000); refresh()
            assertNull(snapshot.readings.headroom)
            assertNotEquals(ThermalRisk.NORMAL, level)
            assertTrue("motivo em ${snapshot.readings.issues}", snapshot.readings.issues.any { it == SensorIssue.STALE || it == SensorIssue.NO_READING || it == SensorIssue.INVALID_VALUE })
        }
    }

    @Test fun `cenario 09 - em repouso o normal obtido so pela margem tambem vence`() = scenario(setup = { silently(ThermalState.UNKNOWN); acceptsListener = false }) {
        refresh()
        platform.margin = Float.NaN
        advance(300_000)
        assertNotEquals("dado de cinco minutos atrás não comprova normalidade", ThermalRisk.NORMAL, level)
    }

    @Test fun `cenario 09 - estado recebido por ouvinte ativo nao vence por idade`() = scenario {
        advance(3_600_000)
        assertEquals(ThermalState.NONE, snapshot.readings.status)
        assertEquals(ThermalRisk.NORMAL, level)
    }

    @Test fun `cenario 10 - evento fora de ordem ou do futuro e descartado e registrado`() = runTest {
        Lab(testScheduler).use { lab ->
            lab.advance(100_000)
            val now = lab.clock.monotonicNs()
            fun ago(ms: Long) = now - ms * 1_000_000
            val sensors = SensorReliability(lab.clock)
            assertTrue(sensors.accept(ThermalSignal.Status(ThermalState.CRITICAL, ago(1_000))))
            assertFalse(sensors.accept(ThermalSignal.Status(ThermalState.NONE, ago(5_000))))
            assertEquals(ThermalState.CRITICAL, sensors.readings(true).status)
            assertTrue(SensorIssue.OUT_OF_ORDER in sensors.readings(true).issues)

            sensors.reset()
            assertTrue(sensors.accept(ThermalSignal.Headroom(1.2f, 0, ago(1_000))))
            assertFalse(sensors.accept(ThermalSignal.Headroom(0.1f, 0, ago(9_000))))
            assertEquals(1.2f, sensors.readings(true).headroom)

            sensors.reset()
            assertFalse(sensors.accept(ThermalSignal.Status(ThermalState.NONE, now + 60_000_000_000)))
            assertNull(sensors.readings(true).status)
            assertTrue(SensorIssue.FUTURE_TIMESTAMP in sensors.readings(true).issues)
        }
    }

    @Test fun `cenario 11 - Android frio e margem estourada resultam no maior risco com registro`() = scenario {
        controller.begin(ThermalActivity.HEAVY).use {
            platform.margin = 1.3f
            advance(30_000)
            assertAtLeast(ThermalRisk.ELEVATED, level)
            assertTrue(SensorIssue.CONTRADICTION in snapshot.readings.issues || RiskReason.CONTRADICTORY_SIGNALS in snapshot.assessment.reasons)
        }
    }

    @Test fun `cenario 11 - margem folgada e bateria fria nao baixam o critico do Android`() = scenario(setup = { margin = 0.05f; heat = BatteryHeat(20.0, false) }) {
        heat(ThermalState.CRITICAL)
        controller.begin(ThermalActivity.HEAVY).use { advance(120_000) }
        assertEquals(ThermalRisk.CRITICAL, level)
    }

    @Test fun `cenario 11 - bateria quente sozinha nao vira critico`() = scenario(setup = { heat = BatteryHeat(58.0, false) }) {
        controller.begin(ThermalActivity.HEAVY).use { advance(120_000) }
        assertTrue("nível $level", level.severity < ThermalRisk.CRITICAL.severity)
    }
}
