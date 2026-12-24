@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery

import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyReason
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.ProfileSize
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.battery.governor.EnergyNeed
import com.elonext.poco.battery.governor.Scheduling
import com.elonext.poco.battery.governor.WindowFit
import com.elonext.poco.core.runtime.Backend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BatteryControllerTest {
    private fun TestScope.wait(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `antes de iniciar nada e lido e o nivel e desconhecido`() = runTest {
        val lab = Lab(this)
        assertEquals(0, lab.phone.samples)
        assertEquals(EnergyLevel.UNKNOWN, lab.level)
        lab.battery.freshen(); lab.battery.refresh()
        assertEquals("parado não consulta", 0, lab.phone.samples)
        lab.battery.start()
        assertEquals(EnergyLevel.NORMAL, lab.level)
        assertTrue(lab.battery.state.value.running)
    }

    @Test
    fun `em repouso estavel nada fica agendado nem e lido`() = runTest {
        for (percent in listOf(80, 25, 10, 3)) {
            val lab = Lab(this, percent = percent)
            lab.battery.start()
            val reads = lab.phone.samples
            wait(24 * 3_600_000L)
            assertEquals("com $percent%", reads, lab.phone.samples)
            lab.battery.close()
        }
    }

    @Test
    fun `com trabalho a leitura e periodica e para com ele`() = runTest {
        val lab = Lab(this)
        lab.battery.start()
        val work = lab.battery.begin(EnergyActivity.HEAVY)
        val before = lab.phone.samples
        wait(300_000)
        assertEquals(10, lab.phone.samples - before)
        work.close(); work.close()
        val after = lab.phone.samples
        wait(600_000)
        assertEquals(after, lab.phone.samples)
    }

    @Test
    fun `iniciar parar e fechar repetidos nao deixam ouvinte nem espera`() = runTest {
        val lab = Lab(this, percent = 10)
        repeat(20) {
            lab.battery.start(); lab.battery.start()
            assertEquals(1, lab.phone.listeners.size)
            lab.battery.begin(EnergyActivity.LIGHT).use { wait(1_000) }
            lab.battery.stop(); lab.battery.stop()
            assertEquals(0, lab.phone.listeners.size)
        }
        val reads = lab.phone.samples
        wait(3_600_000)
        assertEquals(reads, lab.phone.samples)
        lab.battery.close(); lab.battery.close()
        assertEquals(1, lab.phone.closed)
        try { lab.battery.start(); fail("fechado não volta") } catch (_: IllegalStateException) { }
        try { lab.battery.guard(CountedHost()); fail("fechado não hospeda") } catch (_: IllegalStateException) { }
    }

    @Test
    fun `parado um nivel bom vira desconhecido e um ruim continua`() = runTest {
        val good = Lab(this).also { it.battery.start(); it.battery.stop() }
        assertEquals(EnergyLevel.UNKNOWN, good.level)
        val bad = Lab(this, percent = 4).also { it.battery.start(); it.battery.stop() }
        assertEquals(EnergyLevel.CRITICAL, bad.level)
        bad.phone.percent = 60
        bad.battery.start()
        assertEquals("parar e iniciar não pula a espera", EnergyLevel.CRITICAL, bad.level)
        bad.battery.stop()
        wait(30_000)
        bad.battery.start()
        assertEquals("depois do prazo a leitura nova vale direto", EnergyLevel.NORMAL, bad.level)
    }

    @Test
    fun `aviso do sistema rele agora e de novo em seguida`() = runTest {
        val lab = Lab(this)
        lab.battery.start()
        val before = lab.phone.samples
        lab.phone.emit()
        lab.phone.plug = PlugSource.AC
        lab.phone.status = ChargeStatus.CHARGING
        assertEquals(ChargePhase.ON_BATTERY, lab.battery.state.value.phase)
        wait(2_000)
        assertEquals(ChargePhase.CHARGING, lab.battery.state.value.phase)
        assertEquals(2, lab.phone.samples - before)
        wait(3_600_000)
        assertEquals("com nível normal, na tomada nada fica agendado", 2, lab.phone.samples - before)
    }

    @Test
    fun `economia de bateria vale por evento com qualquer carga`() = runTest {
        val lab = Lab(this, percent = 100)
        lab.battery.start()
        lab.phone.power = PowerConditions(powerSave = true)
        lab.phone.emit()
        assertEquals(EnergyLevel.LOW, lab.level)
        assertTrue(EnergyReason.POWER_SAVE in lab.battery.state.value.reasons)
        lab.phone.power = PowerConditions(powerSave = false)
        lab.phone.emit()
        assertEquals("a melhora espera", EnergyLevel.LOW, lab.level)
        wait(32_000)
        assertEquals("um degrau por vez", EnergyLevel.ATTENTION, lab.level)
        wait(31_000)
        assertEquals(EnergyLevel.NORMAL, lab.level)
    }

    @Test
    fun `carregador alivia um nivel depois da espera e a carga recupera o resto`() = runTest {
        val lab = Lab(this, percent = 3)
        lab.battery.start()
        assertEquals(EnergyLevel.CRITICAL, lab.level)
        lab.phone.plugIn()
        assertEquals(EnergyLevel.CRITICAL, lab.level)
        wait(29_000)
        assertEquals(EnergyLevel.CRITICAL, lab.level)
        wait(2_000)
        assertEquals(EnergyLevel.LOW, lab.level)
        wait(600_000)
        assertEquals("com 3% só um degrau", EnergyLevel.LOW, lab.level)
        lab.phone.percent = 60
        wait(200_000)
        assertEquals("a carga subiu sem aviso do Android", EnergyLevel.NORMAL, lab.level)
        lab.phone.percent = 9
        lab.phone.unplug()
        assertEquals("tirar o carregador vale na hora", EnergyLevel.LOW, lab.level)
    }

    @Test
    fun `falha do fabricante vira limitacao fixa e aparelho surdo continua atendido`() = runTest {
        val lab = Lab(this)
        lab.phone.deaf = true
        lab.battery.start()
        assertEquals(EnergyLevel.NORMAL, lab.level)
        lab.phone.broken = true
        lab.battery.refresh()
        val limitations = lab.battery.state.value.capabilities.limitations
        assertEquals(listOf("Falha ao consultar ouvinte", "Falha ao consultar bateria", "Falha ao consultar economia e sono"), limitations)
        wait(601_000)
        lab.battery.refresh()
        assertEquals("a última leitura venceu", EnergyLevel.UNKNOWN, lab.level)
        lab.phone.broken = false
        lab.battery.refresh()
        assertEquals(listOf("Falha ao consultar ouvinte"), lab.battery.state.value.capabilities.limitations)
    }

    @Test
    fun `tarefa pesada e cancelada no nivel critico e nao recomeca`() = runTest {
        val lab = Lab(this, percent = 50)
        lab.battery.start()
        var starts = 0
        val outcome = async { lab.battery.heavy("modelo") { starts++; awaitCancellation() } }
        runCurrent()
        assertEquals(listOf("modelo"), lab.battery.critical.running())
        lab.percent(4)
        runCurrent()
        assertEquals(EnergyOutcome.Interrupted, outcome.await())
        assertEquals(emptyList<String>(), lab.battery.critical.running())
        assertTrue(lab.battery.heavy("outro") { starts++ } is EnergyOutcome.Refused)
        lab.percent(80)
        wait(600_000)
        assertEquals(1, starts)
        assertEquals(EnergyOutcome.Done(7), lab.battery.heavy("novo") { 7 })
    }

    @Test
    fun `heavy so volta depois que o bloco parou e repassa erro e cancelamento de quem pediu`() = runTest {
        val lab = Lab(this, percent = 50)
        lab.battery.start()
        val finished = CompletableDeferred<Unit>()
        val job = launch { lab.battery.heavy("a") { try { awaitCancellation() } finally { withContext(NonCancellable) { delay(5_000); finished.complete(Unit) } } } }
        runCurrent()
        lab.percent(4)
        runCurrent()
        assertEquals(listOf("a"), lab.battery.critical.stuck())
        assertTrue(job.isActive)
        wait(5_001)
        assertTrue(finished.isCompleted && job.isCompleted)
        val other = Lab(this).also { it.battery.start() }
        try { other.battery.heavy("b") { error("falhou") }; fail() } catch (e: IllegalStateException) { assertEquals("falhou", e.message) }
        val cancelled = launch { other.battery.heavy("c") { awaitCancellation() } }
        runCurrent(); cancelled.cancel(); runCurrent()
        assertEquals(emptyList<String>(), other.battery.critical.running())
    }

    @Test
    fun `perfil automatico sai da capacidade medida e nunca se diz calibrado`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock)
        val battery = BatteryController(phone, clock, backgroundScope.coroutineContext, hardware = EnergyHardware(cores = 8, physicalMemoryMb = 12_000))
        battery.start()
        assertEquals(ProfileSize.COMPACT, battery.state.value.profile.size)
        phone.chargeUah = 5_200_000
        battery.refresh()
        assertEquals("6500 mAh", ProfileSize.AMPLE, battery.state.value.profile.size)
        assertFalse(battery.state.value.profile.calibrated)
    }

    @Test
    fun `janela de carga usa a previsao do Android`() = runTest {
        val lab = Lab(this)
        lab.battery.start()
        assertEquals(WindowFit.NO, lab.battery.chargingFits(1))
        lab.phone.plugIn()
        assertEquals(WindowFit.UNKNOWN, lab.battery.chargingFits(1))
        lab.phone.remainingMs = 600_000
        lab.battery.refresh()
        assertEquals(WindowFit.YES, lab.battery.chargingFits(600_000))
        assertEquals(WindowFit.NO, lab.battery.chargingFits(600_001))
        lab.phone.percent = 100
        lab.phone.plugIn(ChargeStatus.FULL)
        assertEquals(WindowFit.YES, lab.battery.chargingFits(Long.MAX_VALUE))
    }

    @Test
    fun `aparelho dormindo segura o segundo plano e acordar o libera`() = runTest {
        val lab = Lab(this)
        lab.battery.start()
        lab.phone.power = PowerConditions(deviceIdle = true)
        lab.phone.emit()
        var ran = false
        assertEquals(Scheduling.Deferred("Aparelho dormindo"), lab.battery.scheduler.submit("indice", EnergyNeed.BATTERY_OK, false) { ran = true })
        runCurrent()
        assertFalse(ran)
        lab.phone.power = PowerConditions()
        lab.phone.emit()
        runCurrent()
        assertTrue(ran)
    }

    @Test
    fun `diagnostico nao leva nome de trabalho e tem historico limitado`() = runTest {
        val lab = Lab(this, BatteryConfig(historySize = 3))
        lab.battery.start()
        lab.battery.scheduler.submit("texto-da-pessoa", EnergyNeed.CHARGING, false) { }
        repeat(5) { lab.percent(3); lab.battery.stop(); wait(31_000); lab.phone.percent = 80; lab.battery.start() }
        val report = lab.battery.diagnostics.report()
        assertEquals(3, report.history.size)
        assertEquals(1, report.deferred)
        val text = lab.battery.diagnostics.export()
        assertFalse(text.contains("texto-da-pessoa"))
        assertTrue(listOf("level", "reasons", "limits", "capabilities", "history").all { "\"$it\"" in text })
        lab.battery.diagnostics.clear()
        assertEquals(0, lab.battery.diagnostics.history().size)
    }

    @Test
    fun `coletor que chama o controlador nao trava e so ve ordem crescente`() = runTest {
        val lab = Lab(this)
        val seen = ArrayList<Long>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            lab.battery.state.collect { seen += it.sequence; if (seen.size < 50) lab.battery.refresh() }
        }
        lab.battery.start()
        for (p in listOf(50, 20, 10, 3, 60)) { lab.percent(p); wait(40_000) }
        assertEquals(seen.sorted().distinct(), seen)
    }

    @Test
    fun `medicao de tarefa pelo controlador usa leitura nova`() = runTest {
        val lab = Lab(this)
        lab.phone.chargeUah = 4_000_000
        lab.battery.start()
        val m = lab.battery.ledger.begin("digits", Backend.GPU)
        wait(60_000)
        lab.phone.chargeUah = 3_990_000
        assertEquals(40.0, m.finish(10)!!.milliwattHours!!, 0.001)
        assertNull(m.finish(1))
    }
}
