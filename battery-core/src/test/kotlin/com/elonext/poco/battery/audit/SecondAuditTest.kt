@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery.audit

import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.EnergyOutcome
import com.elonext.poco.battery.FakePhone
import com.elonext.poco.battery.Lab
import com.elonext.poco.battery.VirtualClock
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.ReadingIssue
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.battery.governor.EnergyNeed
import com.elonext.poco.battery.governor.Scheduling
import com.elonext.poco.core.runtime.Backend
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Um teste por achado da segunda auditoria (reports/battery/audit/auditoria-2-*.md). */
class SecondAuditTest {
    private fun TestScope.wait(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `D1 bloco pesado nao comeca se a leitura da propria atividade revela nivel baixo`() = runTest {
        val lab = Lab(this, percent = 50).also { it.battery.start() }
        wait(40_000)
        lab.phone.percent = 10
        var ran = 0
        assertTrue(lab.battery.heavy("indice") { ran++ } is EnergyOutcome.Refused)
        assertEquals(EnergyLevel.LOW, lab.level)
        assertEquals(0, ran)
        assertEquals(emptyList<String>(), lab.battery.critical.running())
    }

    @Test
    fun `D2 fila esperando o carregador respeita o intervalo do nivel critico`() = runTest {
        val lab = Lab(this, percent = 4).also { it.battery.start() }
        assertTrue(lab.battery.scheduler.submit("x", EnergyNeed.CHARGING, false) { } is Scheduling.Deferred)
        runCurrent()
        val reads = lab.phone.samples
        wait(3_600_000)
        val extra = lab.phone.samples - reads
        assertTrue("$extra leituras em uma hora", extra in 1..(3_600_000 / lab.battery.limits().minWakeMs))
    }

    @Test
    fun `D3 contador recalibrado corrige o perfil na recarga seguinte`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock)
        val battery = BatteryController(phone, clock, backgroundScope.coroutineContext, hardware = EnergyHardware(cores = 8, physicalMemoryMb = 8_000))
        phone.percent = 100; phone.chargeUah = 6_000_000
        battery.start()
        val wrong = battery.state.value.profile.size
        phone.percent = 50; phone.chargeUah = 2_225_000; wait(60_000); battery.refresh()
        assertEquals("a descarga não refaz o perfil", wrong, battery.state.value.profile.size)
        phone.plugIn(); wait(3_000)
        phone.percent = 100; phone.chargeUah = 4_450_000; battery.refresh()
        assertNotEquals(wrong, battery.state.value.profile.size)
    }

    @Test
    fun `leitura que chega depois de uma mais nova e descartada com o motivo`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock).also { it.percent = 50 }
        lateinit var battery: BatteryController
        var slow = false
        val platform = object : BatteryPlatform by phone {
            override fun sample() = phone.sample().also { if (slow) { slow = false; phone.percent = 49; advanceTimeBy(1_000); battery.refresh() } }
        }
        battery = BatteryController(platform, clock, backgroundScope.coroutineContext)
        battery.start()
        slow = true
        battery.refresh()
        assertEquals(49, battery.state.value.sample?.percent)
        assertTrue("${battery.state.value.issues}", ReadingIssue.OUT_OF_ORDER in battery.state.value.issues)
        battery.refresh()
        assertEquals("a próxima leitura em ordem limpa o aviso", emptySet<ReadingIssue>(), battery.state.value.issues)
    }

    @Test
    fun `G1 parar e iniciar de novo refaz a estimativa da capacidade`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock)
        val battery = BatteryController(phone, clock, backgroundScope.coroutineContext, hardware = EnergyHardware(cores = 8, physicalMemoryMb = 8_000))
        phone.percent = 100; phone.chargeUah = 6_000_000
        battery.start()
        val wrong = battery.state.value.profile.size
        battery.stop(); wait(60_000)
        phone.chargeUah = 4_450_000
        battery.start()
        assertNotEquals(wrong, battery.state.value.profile.size)
    }

    @Test
    fun `F2 contador derivado da porcentagem nao promove motor de consumo igual`() = runTest {
        val lab = Lab(this, percent = 80)
        fun gauge(percent: Int) { lab.phone.percent = percent; lab.phone.chargeUah = 4_873_123L * percent / 100 }
        gauge(95); lab.battery.start()
        for (p in 94 downTo 80) { gauge(p); lab.battery.refresh(); wait(60_000) }
        fun measure(backend: Backend, end: Int) { val m = lab.battery.ledger.begin("resumo", backend); wait(60_000); gauge(end); m.finish(1) }
        measure(Backend.GPU, 80); measure(Backend.GPU, 79); measure(Backend.GPU, 79)
        repeat(3) { measure(Backend.CPU_OPTIMIZED, 79) }
        val both = listOf(Backend.GPU, Backend.CPU_OPTIMIZED)
        assertEquals("um único degrau não prova consumo menor", both, lab.battery.accelerators.order("resumo", both))
        // Recalibrações pequenas e raras também não estreitam o degrau.
        repeat(3) { lab.phone.chargeUah = lab.phone.chargeUah!! - 7; lab.battery.refresh() }
        assertEquals(both, lab.battery.accelerators.order("resumo", both))
    }

    @Test
    fun `F1 e D4 vaga devolvida atende quem chegou nesse meio tempo`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock).also { it.percent = 80; it.plugIn() }
        lateinit var battery: BatteryController
        var during: (() -> Unit)? = null
        val platform = object : BatteryPlatform by phone {
            override fun conditions(): PowerConditions = phone.conditions().also { during?.let { run -> during = null; run() } }
        }
        battery = BatteryController(platform, clock, backgroundScope.coroutineContext)
        battery.start()
        battery.scheduler.submit("a", EnergyNeed.BATTERY_OK, false) { awaitCancellation() }
        runCurrent()
        var y = 0
        // Enquanto "x" abre a atividade, "y" chega e o cabo sai.
        during = {
            assertTrue(battery.scheduler.submit("y", EnergyNeed.BATTERY_OK, false) { y++ } is Scheduling.Deferred)
            phone.plug = PlugSource.NONE
            phone.status = ChargeStatus.DISCHARGING
            battery.refresh()
        }
        battery.scheduler.submit("x", EnergyNeed.CHARGING, false) { }
        runCurrent()
        assertEquals(1, y)
        assertEquals(listOf("x"), battery.scheduler.pending())
    }

    @Test
    fun `C3 encerrar nao solta a fila nem com despachante imediato`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock).also { it.power = PowerConditions(deviceIdle = true) }
        val battery = BatteryController(phone, clock, backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        battery.start()
        var ran = 0
        battery.scheduler.submit("x", EnergyNeed.BATTERY_OK, false) { ran++ }
        battery.close()
        assertEquals(0, ran)
        battery.begin(EnergyActivity.LIGHT).close()
        assertEquals(0, ran)
    }
}
