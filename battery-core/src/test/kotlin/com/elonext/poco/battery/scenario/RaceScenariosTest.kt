package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.*
import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.EnergyNeed
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.runtime.Backend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Cenário 10, parte com threads reais (BI-03.3, BI-23.1, BI-25.3). */
class RaceScenariosTest {
    private class Real(config: BatteryConfig = BatteryConfig(freshMs = 0, holdMs = 2)) {
        val phone = FakeBattery(EngineClock.System)
        val parent = SupervisorJob()
        val controller = BatteryController(phone, EngineClock.System, Dispatchers.Default + parent, config, STANDARD)

        /** Depois de encerrar, nada pode sobrar nem voltar a ler. */
        suspend fun assertGone(message: String) {
            withTimeoutOrNull(5_000) { while (parent.children.any()) delay(1) }
            assertEquals("$message: corrotinas", 0, parent.children.count())
            assertEquals("$message: ouvintes", 0, phone.listeners)
            assertEquals("$message: tarefas", emptyList<String>(), controller.critical.running() + controller.scheduler.pending() + controller.scheduler.running())
            val reads = phone.samples
            phone.emit(); controller.refresh(); delay(5)
            assertEquals("$message: leitura depois do fim", reads, phone.samples)
        }
    }

    @Test fun `inicio, fim, eventos, admissoes e tarefas ao mesmo tempo sem deixar nada para tras`() {
        for (seed in 1..25) realTime {
            val lab = Real(); val base = FakeHost(roomy(concurrency = 8, heavy = 4)); val host = lab.controller.guard(base)
            List(8) { worker ->
                launch(Dispatchers.Default) {
                    val random = Random(seed * 100 + worker)
                    repeat(150) {
                        when (random.nextInt(12)) {
                            0 -> lab.controller.start()
                            1 -> lab.controller.stop()
                            2, 3 -> { lab.phone.percent = listOf(3, 10, 25, 90, null).random(random); lab.phone.emit() }
                            4 -> { if (random.nextBoolean()) lab.phone.plugged() else lab.phone.unplugged(); lab.phone.emit() }
                            5, 6 -> (host.admit(ask(WorkPriority.entries.random(random), random.nextInt(0, 200), random.nextBoolean())) as? Admission.Granted)?.close()
                            7 -> withTimeoutOrNull(2) { lab.controller.heavy("h$worker") { if (random.nextBoolean()) awaitCancellation() } }
                            8 -> { lab.controller.scheduler.submit("s$worker-$it", EnergyNeed.entries.random(random), random.nextBoolean()) { delay(1) }; if (random.nextBoolean()) lab.controller.scheduler.cancel("s$worker-$it") }
                            9 -> lab.controller.begin(EnergyActivity.HEAVY).close()
                            10 -> lab.controller.ledger.begin("t$worker", Backend.CPU_BASIC).use { m -> m.finish(1) }
                            else -> { lab.controller.refresh(); lab.controller.diagnostics.export() }
                        }
                        val s = lab.controller.state.value
                        check(s.level == s.limits.level) { "retrato misturado" }
                    }
                }
            }.joinAll()
            lab.controller.close()
            lab.assertGone("semente $seed")
            base.assertFree("semente $seed")
        }
    }

    @Test fun `iniciar, parar e encerrar disputando nunca deixa ouvinte`() {
        repeat(200) { round ->
            realTime {
                val lab = Real()
                List(6) { i -> launch(Dispatchers.Default) {
                    // Iniciar depois de encerrado é erro de uso, recusado com esta exceção e nenhuma outra.
                    fun start() = try { lab.controller.start() } catch (e: IllegalStateException) { assertEquals("Controlador encerrado", e.message) }
                    when (i % 3) { 0 -> start(); 1 -> { lab.phone.emit(); lab.controller.stop() }; else -> { start(); lab.controller.close() } }
                } }.joinAll()
                lab.assertGone("rodada $round")
            }
        }
    }

    @Test fun `depois de disputa o estado final e o da ultima leitura`() {
        for (round in 1..100) realTime {
            val lab = Real(BatteryConfig()); lab.controller.start()
            List(4) { i -> launch(Dispatchers.Default) { repeat(10) { lab.phone.percent = 20 + i; lab.phone.emit() } } }.joinAll()
            lab.phone.percent = 3; lab.phone.emit()
            val s = lab.controller.state.value
            assertEquals("rodada $round", 3, s.sample?.percent); assertEquals("rodada $round", EnergyLevel.CRITICAL, s.level); assertEquals(EnergyLevel.CRITICAL, lab.controller.limits().level)
            lab.controller.close(); lab.assertGone("rodada $round")
        }
    }

    @Test fun `entrada no critico disputando com registro pede no maximo um cancelamento e nao esquece nenhum`() {
        for (round in 1..200) realTime {
            val lab = Real(BatteryConfig()); lab.controller.start()
            val asked = List(12) { AtomicInteger() }
            val handles = arrayOfNulls<AutoCloseable>(12)
            val jobs = asked.mapIndexed { i, count -> launch(Dispatchers.Default) { handles[i] = lab.controller.critical.register("t$i") { count.incrementAndGet() } } }
            val drops = List(3) { launch(Dispatchers.Default) { lab.phone.percent = 2; lab.phone.emit() } }
            (jobs + drops).joinAll()
            asked.forEachIndexed { i, count -> assertEquals("rodada $round, tarefa $i (${if (handles[i] == null) "recusada" else "aceita"})", if (handles[i] == null) 0 else 1, count.get()) }
            handles.forEach { it?.close() }
            lab.controller.close(); lab.assertGone("rodada $round")
        }
    }

    @Test fun `tarefa pesada disputando com o nivel critico sempre termina com resultado claro`() {
        for (round in 1..150) realTime {
            val lab = Real(BatteryConfig()); lab.controller.start()
            val running = AtomicInteger(); val outcomes = events()
            val jobs = List(6) { launch(Dispatchers.Default) {
                val o = lab.controller.heavy("h$it") { running.incrementAndGet(); try { awaitCancellation() } finally { running.decrementAndGet() } }
                outcomes += o::class.simpleName.orEmpty()
            } }
            val drop = launch(Dispatchers.Default) { lab.phone.percent = 1; lab.phone.emit() }
            jobs.joinAll(); drop.join()
            assertEquals("rodada $round", 6, outcomes.count { it == "Interrupted" || it == "Refused" }); assertEquals(0, running.get())
            lab.controller.close(); lab.assertGone("rodada $round")
        }
    }

    @Test fun `admissoes simultaneas nunca passam do limite nem prendem vaga`() {
        for ((percent, level) in listOf(90 to EnergyLevel.NORMAL, 25 to EnergyLevel.ATTENTION, 10 to EnergyLevel.LOW, 3 to EnergyLevel.CRITICAL)) realTime {
            val lab = Real(BatteryConfig()); lab.phone.percent = percent; lab.controller.start()
            assertEquals(level, lab.controller.state.value.level)
            val base = FakeHost(roomy(concurrency = 8, heavy = 4)); val host = lab.controller.guard(base); val limit = host.policy.value
            val live = AtomicInteger(); val worst = AtomicInteger(); val got = AtomicInteger()
            List(12) { launch(Dispatchers.Default) { repeat(400) { (host.admit(ask()) as? Admission.Granted)?.use { got.incrementAndGet(); worst.accumulateAndGet(live.incrementAndGet(), ::maxOf); Thread.onSpinWait(); live.decrementAndGet() } } } }.joinAll()
            assertTrue("$level: ${worst.get()} de ${limit.maxConcurrency}", worst.get() <= limit.maxConcurrency); assertTrue(got.get() > 0)
            base.assertFree("$level"); lab.controller.close(); lab.assertGone("$level")
        }
    }

    @Test fun `comando rapido concorrente nunca e recusado por causa da bateria`() = realTime {
        // Com 8 vagas e só 3 pedintes comuns, sempre deveria haver uma livre para o comando rápido.
        val lab = Real(BatteryConfig()); lab.phone.percent = 10; lab.controller.start()
        val base = FakeHost(roomy(concurrency = 8, heavy = 4)); val host = lab.controller.guard(base)
        val others = List(3) { launch(Dispatchers.Default) { repeat(20_000) { (host.admit(ask()) as? Admission.Granted)?.close() } } }
        var refused = 0; var total = 0
        while (others.any { it.isActive }) { total++; host.admit(ask(WorkPriority.CRITICAL)).let { if (it is Admission.Granted) it.close() else refused++ } }
        assertEquals("$refused de $total comandos rápidos recusados", 0, refused)
        lab.controller.close(); base.assertFree(); lab.assertGone("fim")
    }
}
