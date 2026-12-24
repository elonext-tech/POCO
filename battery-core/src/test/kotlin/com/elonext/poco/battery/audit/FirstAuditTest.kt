@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery.audit

import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.CountedHost
import com.elonext.poco.battery.EnergyOutcome
import com.elonext.poco.battery.FakePhone
import com.elonext.poco.battery.Lab
import com.elonext.poco.battery.VirtualClock
import com.elonext.poco.battery.benchmark.BatteryBenchmark
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.StandbyBucket
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.battery.governor.EnergyNeed
import com.elonext.poco.battery.governor.Scheduling
import com.elonext.poco.battery.meter.TaskGap
import com.elonext.poco.battery.roomy
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Um teste por achado da primeira auditoria (reports/battery/audit/auditoria-1-*.md). */
class FirstAuditTest {
    private fun TestScope.wait(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `E1 trabalho pesado da fila e interrompido no nivel critico e aparece na protecao`() = runTest {
        val lab = Lab(this, percent = 50).also { it.battery.start() }
        var cancelled = false
        lab.battery.scheduler.submit("indice", EnergyNeed.BATTERY_OK, true) { try { awaitCancellation() } finally { cancelled = true } }
        runCurrent()
        assertEquals(listOf("indice"), lab.battery.critical.running())
        lab.percent(3); runCurrent()
        assertTrue(cancelled)
        assertEquals(listOf("indice"), lab.battery.scheduler.interrupted())
        assertEquals(emptyList<String>(), lab.battery.critical.running())
        lab.percent(90); wait(600_000)
        assertEquals("não recomeça sozinho", emptyList<String>(), lab.battery.scheduler.pending() + lab.battery.scheduler.running())
    }

    @Test
    fun `E1 leitura de menos de um minuto nao deixa trabalho da fila comecar no critico`() = runTest {
        val lab = Lab(this, percent = 50).also { it.battery.start() }
        wait(40_000)
        lab.phone.percent = 3
        var ran = 0
        assertTrue(lab.battery.scheduler.submit("indice", EnergyNeed.BATTERY_OK, true) { ran++ } is Scheduling.Deferred)
        runCurrent()
        assertEquals(0, ran)
        assertEquals(listOf("indice"), lab.battery.scheduler.pending())
    }

    @Test
    fun `E2 e C6 bloco pesado sem suspensao nao comeca com bateria critica ja detectada`() = runTest {
        val lab = Lab(this, percent = 50).also { it.battery.start() }
        wait(40_000)
        lab.phone.percent = 3
        var ran = 0
        assertTrue(lab.battery.heavy("nativo") { ran++ } is EnergyOutcome.Refused)
        assertEquals(0, ran)
    }

    @Test
    fun `E3 e C5 fila presa por condicao sem aviso do Android e solta`() = runTest {
        val rare = Lab(this).also { it.phone.power = PowerConditions(bucket = StandbyBucket.RARE); it.battery.start() }
        var ran = 0
        assertTrue(rare.battery.scheduler.submit("a", EnergyNeed.BATTERY_OK, false) { ran++ } is Scheduling.Deferred)
        rare.phone.power = PowerConditions(bucket = StandbyBucket.ACTIVE)
        wait(301_000)
        assertEquals("a classe de uso mudou sem aviso", 1, ran)
        val reads = rare.phone.samples
        wait(3_600_000)
        assertTrue("sem fila volta o repouso", rare.phone.samples - reads <= 1)

        val weak = Lab(this, percent = 60).also { it.phone.plugIn(); it.battery.start() }
        weak.percent(59)
        assertEquals(ChargePhase.PLUGGED_DRAINING, weak.battery.state.value.phase)
        assertTrue(weak.battery.scheduler.submit("b", EnergyNeed.CHARGING, false) { ran++ } is Scheduling.Deferred)
        weak.phone.percent = 70
        wait(301_000)
        assertEquals("o carregador fraco voltou a carregar", 2, ran)

        val deaf = Lab(this).also { it.phone.deaf = true; it.battery.start() }
        deaf.battery.scheduler.submit("c", EnergyNeed.CHARGING, false) { ran++ }
        deaf.phone.plug = PlugSource.AC; deaf.phone.status = ChargeStatus.CHARGING
        wait(301_000)
        assertEquals("aparelho sem ouvinte", 3, ran)
    }

    @Test
    fun `E4 e C3 parar e encerrar nao soltam a fila de um aparelho dormindo`() = runTest {
        for (close in listOf(false, true)) {
            val lab = Lab(this).also { it.phone.power = PowerConditions(deviceIdle = true); it.battery.start() }
            var ran = 0
            lab.battery.scheduler.submit("x", EnergyNeed.BATTERY_OK, false) { ran++ }
            if (close) lab.battery.close() else lab.battery.stop()
            wait(600_000)
            assertEquals("close=$close", 0, ran)
            if (!close) {
                assertEquals(listOf("x"), lab.battery.scheduler.pending())
                lab.phone.power = PowerConditions(deviceIdle = false)
                lab.battery.start(); runCurrent()
                assertEquals("volta ao iniciar acordado", 1, ran)
            }
        }
    }

    @Test
    fun `E5 trabalho que nao chegou a comecar volta a fila`() = runTest {
        val lab = Lab(this).also { it.battery.start() }
        var ran = 0
        lab.battery.scheduler.submit("treino", EnergyNeed.CHARGING, true) { ran++ }
        lab.phone.plugIn()
        // O aviso soltou a fila, mas o cabo cai antes de o trabalho ganhar a thread.
        lab.phone.unplug()
        runCurrent()
        assertEquals(0, ran)
        assertEquals(listOf("treino"), lab.battery.scheduler.pending())
        assertEquals(0, lab.battery.scheduler.interruptedCount)
        assertEquals(emptyList<String>(), lab.battery.critical.running())
        lab.phone.plugIn(); wait(3_000)
        assertEquals(1, ran)
    }

    @Test
    fun `E6 outra atividade de IA durante a medicao a invalida`() = runTest {
        val lab = Lab(this).also { it.phone.chargeUah = 4_000_001; it.battery.start() }
        fun drop() { lab.phone.chargeUah = lab.phone.chargeUah!! - 10_000 }
        val before = lab.battery.begin(EnergyActivity.HEAVY)
        val a = lab.battery.ledger.begin("resumo", Backend.GPU); wait(60_000); drop()
        assertEquals(TaskGap.SHARED, a.finish(1)!!.gap)
        val inside = lab.battery.ledger.begin("resumo", Backend.GPU, insideActivity = true); wait(60_000); drop()
        assertNull("a própria atividade não conta", inside.finish(1)!!.gap)
        before.close()
        val b = lab.battery.ledger.begin("resumo", Backend.GPU); wait(30_000)
        lab.battery.begin(EnergyActivity.LIGHT).close(); wait(30_000); drop()
        assertEquals("abriu e fechou no meio", TaskGap.SHARED, b.finish(1)!!.gap)
    }

    @Test
    fun `E7 degrau do contador e nivel diferente nao promovem motor`() = runTest {
        val lab = Lab(this).also { it.phone.chargeUah = 4_000_000; it.battery.start() }
        val both = listOf(Backend.GPU, Backend.CPU_OPTIMIZED)
        fun measure(backend: Backend, uah: Long) { val m = lab.battery.ledger.begin("resumo", backend); wait(60_000); lab.phone.chargeUah = lab.phone.chargeUah!! - uah; m.finish(1) }
        for (uah in listOf(20_000L, 20_000, 10_000)) measure(Backend.GPU, uah)
        for (uah in listOf(10_000L, 10_000, 20_000)) measure(Backend.CPU_OPTIMIZED, uah)
        assertEquals("uma diferença de um degrau não prova nada", both, lab.battery.accelerators.order("resumo", both))
        for (i in 1..3) measure(Backend.CPU_OPTIMIZED, 0)
        assertEquals("sem mover o contador, a faixa ainda se cruza", both, lab.battery.accelerators.order("resumo", both))

        val fine = Lab(this).also { it.phone.chargeUah = 4_000_001; it.battery.start() }
        fun run(backend: Backend, uah: Long) { val m = fine.battery.ledger.begin("resumo", backend); repeat(10) { wait(6_000); fine.phone.chargeUah = fine.phone.chargeUah!! - uah / 10; fine.battery.refresh() }; m.finish(1) }
        repeat(3) { run(Backend.GPU, 10_000) }
        fine.percent(25)
        repeat(3) { run(Backend.CPU_OPTIMIZED, 5_000) }
        fine.percent(80); wait(31_000)
        assertEquals(EnergyLevel.NORMAL, fine.level)
        assertEquals("medida em outro nível fez menos trabalho", both, fine.battery.accelerators.order("resumo", both))
        repeat(3) { run(Backend.CPU_OPTIMIZED, 5_000) }
        assertEquals("com prova no mesmo nível, sobe", both.reversed(), fine.battery.accelerators.order("resumo", both))
    }

    @Test
    fun `E9 cancelar um bloco que responde com outro erro nao e falha`() = runTest {
        val lab = Lab(this).also { it.battery.start() }
        lab.battery.scheduler.submit("a", EnergyNeed.BATTERY_OK, false) { try { awaitCancellation() } finally { error("fechou o arquivo") } }
        runCurrent()
        assertTrue(lab.battery.scheduler.cancel("a")); runCurrent()
        assertEquals(0, lab.battery.scheduler.failureCount)
        assertEquals(emptyList<String>(), lab.battery.scheduler.running())
    }

    @Test
    fun `E10 leitura que falha no fim nao vira energia de parte da tarefa`() = runTest {
        val lab = Lab(this).also { it.phone.chargeUah = 4_000_001; it.battery.start() }
        val m = lab.battery.ledger.begin("resumo", Backend.GPU)
        wait(60_000); lab.phone.chargeUah = 3_990_001; lab.battery.refresh()
        wait(60_000); lab.phone.broken = true
        assertEquals(TaskGap.NO_COUNTER, m.finish(1)!!.gap)
    }

    @Test
    fun `E11 medicao de custo exige controlador iniciado e trabalho aceito`() = runTest {
        val lab = Lab(this)
        val benchmark = BatteryBenchmark(lab.battery, lab.clock, MeasurementEnvironment.HOST_JVM)
        try { benchmark.run(CountedHost(), 10); fail("parado") } catch (_: IllegalStateException) { }
        lab.battery.start()
        benchmark.run(CountedHost(), 10)
        val full = CountedHost(roomy(concurrency = 1, heavy = 1))
        full.admit(WorkRequest("ocupa", WorkPriority.CRITICAL, 1))
        try { benchmark.run(full, 10); fail("recusado") } catch (_: IllegalStateException) { }
    }

    @Test
    fun `C1 critico com economia ligada nao melhora sem leitura da carga`() = runTest {
        val lab = Lab(this, percent = 4).also { it.phone.power = PowerConditions(powerSave = true); it.battery.start() }
        assertEquals(EnergyLevel.CRITICAL, lab.level)
        lab.percent(null)
        repeat(20) { wait(60_000); lab.battery.refresh(); assertEquals(EnergyLevel.CRITICAL, lab.level) }
        lab.battery.stop(); wait(60_000); lab.battery.start()
        assertEquals("nem depois de parar", EnergyLevel.CRITICAL, lab.level)
    }

    @Test
    fun `C4 perfil automatico nao alterna durante a descarga`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock)
        val battery = BatteryController(phone, clock, backgroundScope.coroutineContext, hardware = EnergyHardware(cores = 8, physicalMemoryMb = 8_000))
        fun at(tenths: Int) { phone.percent = tenths / 10; phone.chargeUah = 4_450L * tenths }
        at(400); battery.start(); wait(31_000)
        val sizes = HashSet<Any>(); val levels = ArrayList<EnergyLevel>()
        for (tenths in 399 downTo 60) {
            at(tenths); battery.refresh(); wait(60_000)
            sizes += battery.state.value.profile.size
            if (levels.lastOrNull() != battery.state.value.level) levels += battery.state.value.level
        }
        assertEquals(1, sizes.size)
        assertEquals("só piora: $levels", levels.sortedBy { it.severity }.distinct(), levels)
    }

    @Test
    fun `C7 consulta que demorou nao desfaz a mais nova`() = runTest {
        val clock = VirtualClock(this)
        val phone = FakePhone(clock)
        lateinit var battery: BatteryController
        var slow = false
        val platform = object : BatteryPlatform by phone {
            override fun conditions(): PowerConditions {
                val old = phone.conditions()
                // Enquanto esta consulta demora, o aparelho dorme e outra leitura termina antes.
                if (slow) { slow = false; phone.power = PowerConditions(deviceIdle = true); battery.refresh() }
                return old
            }
        }
        battery = BatteryController(platform, clock, backgroundScope.coroutineContext)
        phone.power = PowerConditions(deviceIdle = false)
        battery.start()
        slow = true
        battery.refresh()
        assertEquals(true, battery.state.value.conditions.deviceIdle)
        assertTrue(battery.scheduler.submit("x", EnergyNeed.BATTERY_OK, false) { } is Scheduling.Deferred)
    }

    @Test
    fun `C8 na tomada cheia com economia ligada nada fica agendado`() = runTest {
        val lab = Lab(this, percent = 100).also { it.phone.power = PowerConditions(powerSave = true); it.phone.status = ChargeStatus.FULL; it.phone.plug = PlugSource.AC; it.battery.start() }
        assertEquals(EnergyLevel.LOW, lab.level)
        val reads = lab.phone.samples
        wait(24 * 3_600_000L)
        assertEquals(reads, lab.phone.samples)
    }

    @Test
    fun `C9 parar por mais de 30 s nao dispensa a prova para melhorar`() = runTest {
        val lies = Lab(this, percent = 4).also { it.battery.start(); it.battery.stop() }
        wait(31_000)
        lies.phone.percent = 20; lies.phone.status = ChargeStatus.FULL; lies.phone.plug = PlugSource.AC
        lies.battery.start()
        assertEquals(EnergyLevel.CRITICAL, lies.level)
        val charging = Lab(this, percent = 4).also { it.battery.start(); it.battery.stop() }
        wait(31_000)
        charging.phone.status = ChargeStatus.CHARGING; charging.phone.plug = PlugSource.AC
        charging.battery.start()
        assertEquals("o alívio do carregador também espera", EnergyLevel.CRITICAL, charging.level)
        wait(31_000)
        assertEquals(EnergyLevel.LOW, charging.level)
    }
}
