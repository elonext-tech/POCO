@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.scenario

import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.MemoryProfile
import com.elonext.poco.core.contracts.MemoryTier
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.memory.*
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.*
import com.elonext.poco.memory.profile.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** Cenários 1 a 5, 15, 20 e 21, e as propriedades do orçamento, com o controlador inteiro no relógio virtual. */
class PressureScenariosTest {
    private fun Lab.assertLocalCommandWorks(label: String) = controller.broker.tryReserve(request(MB, TaskClass.LOCAL_COMMAND)).lease().close().also { assertTrue(label, TaskClass.LOCAL_COMMAND in limits.tasks) }

    @Test fun `cenario 01 - com memoria disponivel tudo e permitido e o repouso nao le nada`() = scenario {
        assertEquals(MemoryLevel.NORMAL, level)
        assertEquals(TaskClass.entries.toSet(), limits.tasks)
        assertTrue(limits.budgetBytes in 1..8 * GB)
        assertTrue("a reserva do sistema cobre o limite do Android", limits.freeBytes!! in 1..(5 * GB - 800 * MB))
        controller.broker.tryReserve(request(MB, TaskClass.BACKGROUND)).lease().close()
        val before = platform.samples
        advance(600_000)
        assertEquals("repouso sem leitura periódica", before, platform.samples)
    }

    @Test fun `cenario 01 - swap nunca aumenta o orcamento nem o disponivel`() {
        val seen = ArrayList<MemoryLimits>()
        for (swap in listOf(null, 16 * GB)) scenario({ this.swap = swap }) { seen += limits }
        assertEquals(seen[0], seen[1])
    }

    @Test fun `cenario 02 - sem leitura o nivel e desconhecido e nunca mais livre que o normal`() {
        var normal: MemoryLimits? = null
        scenario { normal = limits }
        val failures = listOf<FakeMemoryPlatform.() -> Unit>({ blind() }, { failSample = true }, { available = 9 * GB }, { available = -1 })
        for ((i, failure) in failures.withIndex()) scenario(failure) {
            assertEquals("falha $i", MemoryLevel.UNKNOWN, level)
            assertNull("falha $i: disponível não pode ser inventado", limits.freeBytes)
            assertTrue("falha $i", limits.budgetBytes <= normal!!.budgetBytes)
            assertEquals("falha $i", RefusalReason.TASK_SUSPENDED, controller.broker.tryReserve(request(1, TaskClass.BACKGROUND)).refusal())
            assertLocalCommandWorks("falha $i")
        }
    }

    @Test fun `cenario 02 - perder a leitura nao reduz um nivel alto`() = scenario {
        available(1_150 * MB)
        assertEquals(MemoryLevel.ELEVATED, level)
        platform.failSample = true
        controller.refresh(); settle()
        repeat(30) { advance(10_000); assertEquals(MemoryLevel.ELEVATED, level) }
    }

    @Test fun `cenario 03 - moderada suspende so o segundo plano e reduz o orcamento`() = scenario {
        val normal = limits
        available(1_900 * MB)
        assertEquals(MemoryLevel.MODERATE, level)
        assertEquals(TaskClass.entries.toSet() - TaskClass.BACKGROUND, limits.tasks)
        assertTrue(limits.budgetBytes <= normal.budgetBytes && limits.idleModelMs <= normal.idleModelMs)
        assertEquals(RefusalReason.TASK_SUSPENDED, controller.broker.tryReserve(request(MB, TaskClass.BACKGROUND)).refusal())
    }

    @Test fun `cenario 04 - elevada deixa so comando, voz e conversa, sem trabalho pesado`() = scenario {
        available(1_150 * MB)
        assertEquals("sobe na hora, sem passar pelo moderado", MemoryLevel.ELEVATED, level)
        assertEquals(setOf(TaskClass.LOCAL_COMMAND, TaskClass.VOICE, TaskClass.CONVERSATION), limits.tasks)
        assertEquals(0, limits.maxHeavy)
        for (task in listOf(TaskClass.VISION, TaskClass.REASONING, TaskClass.BACKGROUND)) assertEquals(RefusalReason.TASK_SUSPENDED, controller.broker.tryReserve(request(MB, task)).refusal())
        assertLocalCommandWorks("elevada")
    }

    @Test fun `cenario 04 - a descida espera estabilidade e passa por cada nivel`() = scenario {
        available(1_150 * MB)
        platform.available = 5 * GB
        controller.refresh(); settle()
        assertEquals("a melhora não vale na hora", MemoryLevel.ELEVATED, level)
        val seen = ArrayList<MemoryLevel>()
        repeat(120) { advance(1_000); if (seen.lastOrNull() != level) seen += level }
        assertEquals(listOf(MemoryLevel.ELEVATED, MemoryLevel.MODERATE, MemoryLevel.NORMAL), seen)
    }

    @Test fun `cenario 05 - emergencia bloqueia, cancela, solta caches, buffers e modelos, nesta ordem`() = scenario { scope ->
        val order = events()
        val blocked = events()
        val probe = {
            val grant = controller.broker.tryReserve(request(1, TaskClass.CONVERSATION))
            blocked += if (grant is MemoryGrant.Refused) "recusado" else "concedido".also { (grant as MemoryGrant.Lease).close() }
            Unit
        }
        for (stage in listOf(ReleaseStage.IDLE_MODEL, ReleaseStage.POOL, ReleaseStage.CACHE)) controller.register(FakeConsumer(stage, order, probe))
        val work = scope.async {
            controller.run(request(MB, TaskClass.REASONING), 1_000) { suspendCancellableCoroutine<Unit> { c -> c.invokeOnCancellation { order += "CANCELA" } } }
        }
        val voice = scope.async { controller.run(request(MB, TaskClass.VOICE), 1_000) { awaitCancellation() } }
        settle()
        order.clear(); blocked.clear()
        platform.available = 700 * MB
        signal(MemorySignal.Trim(TrimKind.RUNNING_CRITICAL))
        assertEquals(MemoryLevel.CRITICAL, level)
        assertEquals(listOf("CANCELA", "CACHE", "POOL", "IDLE_MODEL"), order.toList().distinct())
        assertEquals("cancelada uma única vez", 1, order.count { it == "CANCELA" })
        assertEquals("o bloqueio vem antes de soltar", setOf("recusado"), blocked.toSet())
        assertEquals(TaskOutcome.Interrupted(MemoryLevel.CRITICAL), work.await())
        assertTrue("voz não é cancelada", voice.isActive)
        assertEquals(setOf(TaskClass.LOCAL_COMMAND, TaskClass.VOICE), limits.tasks)
        assertEquals(0L, limits.idleModelMs)
        assertLocalCommandWorks("crítica")
        voice.cancel()
    }

    @Test fun `cenario 05 - a recuperacao passa por 40, 60, 80 e 100 e uma nova pressao restringe na hora`() = scenario {
        val full = limits.budgetBytes
        available(700 * MB)
        assertEquals(MemoryLevel.CRITICAL, level)
        platform.available = 5 * GB
        controller.refresh(); settle()
        val steps = ArrayList<Int>()
        var budget = limits.budgetBytes
        repeat(600) {
            advance(1_000)
            if (level != MemoryLevel.CRITICAL && steps.lastOrNull() != snapshot.recoveryPercent) steps += snapshot.recoveryPercent
            assertTrue("o orçamento não pode cair durante a melhora", limits.budgetBytes >= budget)
            budget = limits.budgetBytes
        }
        assertEquals(listOf(40, 60, 80, 100), steps)
        assertEquals(MemoryLevel.NORMAL, level)
        // Pode ficar abaixo do inicial: a queda observada aumenta a reserva do sistema (SR-07.2).
        assertTrue(limits.budgetBytes in 1..full)
        val recovered = limits.budgetBytes
        available(700 * MB)
        assertEquals("nova pressão vale na hora", MemoryLevel.CRITICAL, level)
        assertTrue(limits.budgetBytes < recovered)
    }

    @Test fun `cenario 15 - politica reduzida do hospedeiro vale no proximo pedido sem nova leitura`() = scenario {
        val host = FakeHost()
        controller.guard(host)
        settle()
        val big = limits.budgetBytes / 2
        assertTrue("o pedido precisa passar do teto novo", big > 64 * MB)
        controller.broker.tryReserve(request(big)).lease().close()
        val reads = platform.samples
        host.policy.value = policy(memoryMb = 64, concurrency = 1, heavy = 0)
        assertNotNull("o pedido já encontra o teto novo", controller.broker.tryReserve(request(big)).refusal())
        settle()
        assertEquals("sem nova leitura", reads, platform.samples)
        assertTrue(limits.budgetBytes <= 64 * MB)
        controller.broker.tryReserve(request(32 * MB)).lease().close()
    }

    private val noFacts = Fact.unknown().let { MemoryProfile(it, it, it, it, it, it, it, it, it, tier = MemoryTier.entries.first(), pressure = MemoryPressure.entries.first()) }

    @Test fun `cenario 15 - o ajuste nunca amplia a politica recebida em nenhum nivel`() = scenario {
        for ((bytes, expected) in RISING) {
            available(bytes)
            assertEquals(expected, level)
            for (given in listOf(policy(), policy(64, 1, 0), policy(1, 1, 1), policy(512, 3, 2))) {
                val out = controller.control.adjust(given, noFacts, SystemState())
                assertTrue("$level $given -> $out", out.memoryBudgetMb <= given.memoryBudgetMb && out.maxHeavyOperations <= given.maxHeavyOperations && out.maxConcurrency <= given.maxConcurrency)
                assertTrue(given.allowedPriorities.containsAll(out.allowedPriorities))
            }
        }
    }

    @Test fun `cenario 20 - interface oculta solta cache mas nao e falta de memoria`() = scenario { scope ->
        val order = events()
        controller.register(FakeConsumer(ReleaseStage.CACHE, order))
        val work = scope.async { controller.run(request(MB, TaskClass.CONVERSATION), 1_000) { awaitCancellation() } }
        settle()
        signal(MemorySignal.Trim(TrimKind.UI_HIDDEN))
        signal(MemorySignal.Foreground(false))
        assertEquals(MemoryLevel.NORMAL, level)
        assertTrue("o descartável deveria sair", ReleaseStage.CACHE.name in order)
        assertTrue("trabalho em curso continua", work.isActive)
        work.cancel()
        signal(MemorySignal.Trim(TrimKind.BACKGROUND_PRESSURE))
        assertTrue("$level", level.severity >= MemoryLevel.ELEVATED.severity)
    }

    @Test fun `cenario 20 - jogo, camera e outro aplicativo nunca aumentam os limites`() = scenario {
        val normal = limits
        for (mode in listOf(ForegroundMode.OTHER_APP, ForegroundMode.CAMERA, ForegroundMode.GAME)) {
            controller.mode(mode); settle()
            assertTrue("$mode", limits.freeBytes!! <= normal.freeBytes!! && limits.budgetBytes <= normal.budgetBytes && limits.maxHeavy <= normal.maxHeavy)
            if (mode == ForegroundMode.GAME) assertEquals("IA pesada suspensa no jogo", 0, limits.maxHeavy)
            assertLocalCommandWorks("$mode")
        }
        controller.mode(ForegroundMode.NORMAL); settle()
        assertEquals(normal.budgetBytes, limits.budgetBytes)
    }

    @Test fun `cenario 20 - parar e fechar tiram o ouvinte, e iniciar de novo registra um so`() = scenario {
        assertEquals(1, platform.listeners)
        controller.start(); settle()
        assertEquals("iniciar duas vezes não duplica", 1, platform.listeners)
        available(1_150 * MB)
        controller.stop(); settle()
        assertEquals(0, platform.listeners)
        val reads = platform.samples
        advance(600_000)
        assertEquals("parado não lê", reads, platform.samples)
        controller.start(); settle()
        assertEquals(1, platform.listeners)
        controller.close(); settle()
        assertEquals(0, platform.listeners)
        assertEquals(RefusalReason.CLOSED, controller.broker.tryReserve(request(MB)).refusal())
    }

    private class Phone(private val app: InstalledApp) : AppCatalog, ActionExecutor {
        val done: MutableList<Action> = Collections.synchronizedList(ArrayList())
        override suspend fun installed(): List<InstalledApp> = listOf(app)
        override fun observe(onChange: () -> Unit): AutoCloseable = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action): ActionResult { done += action; return ActionResult(ActionState.DISPATCHED) }
    }

    /** O pilar 03 roda em threads reais; só o Smart RAM usa o relógio virtual. */
    @Test fun `cenario 21 - comandos rapidos do pilar 03 funcionam em todos os niveis com a memoria toda reservada`() = runBlocking {
        Lab(TestCoroutineScheduler()).use { lab ->
            lab.start()
            val whatsapp = InstalledApp("com.whatsapp", "WhatsApp")
            val phone = Phone(whatsapp)
            val full = lab.controller.broker.tryReserve(request(minOf(lab.limits.budgetBytes, lab.limits.freeBytes!!))).lease()
            InstantEngine(InstantPlatform(lab.controller.guard(FakeHost()), phone, phone, 36)).use { engine ->
                for ((bytes, expected) in RISING) {
                    lab.available(bytes)
                    assertEquals(expected, lab.level)
                    val reads = lab.platform.samples
                    phone.done.clear()
                    assertEquals("$expected: abrir", InstantState.DISPATCHED, engine.handle(InstantRequest("Abre o WhatsApp.")).state)
                    assertEquals("$expected: volume", InstantState.DISPATCHED, engine.handle(InstantRequest("Aumenta o volume.")).state)
                    assertEquals(listOf(Action.OpenApp(whatsapp), Action.Volume(AudioStream.MEDIA, VolumeChange.Step(1))), phone.done.toList())
                    assertEquals("o caminho rápido não lê memória", reads, lab.platform.samples)
                    lab.controller.broker.tryReserve(request(4 * MB, TaskClass.LOCAL_COMMAND)).lease().close()
                }
            }
            full.close()
        }
    }

    private val profiles: List<RamProfile> = listOf(3L, 5L, 8L, 12L).map { RamProfiles.of(sampleOf(it * GB / 2, physicalBytes = it * GB), 512) } + RamProfiles.CONSERVATIVE

    @Test fun `propriedade - os perfis seguem a RAM fisica e a falta de dado leva ao menor`() {
        assertEquals(listOf(RamTier.ENTRY, RamTier.MID, RamTier.HIGH, RamTier.FLAGSHIP, RamTier.ENTRY), profiles.map { it.tier })
        for (poor in listOf(RamProfiles.of(null, 512), RamProfiles.of(sampleOf(5 * GB), null), RamProfiles.of(sampleOf(5 * GB, lowRamDevice = true), 512), RamProfiles.of(sampleOf(null, physicalBytes = null), 512))) assertEquals(RamTier.ENTRY, poor.tier)
    }

    @Test fun `propriedade - o orcamento nunca aumenta com a severidade em nenhum perfil`() {
        for (profile in profiles) for (available in listOf(null, 0L, 500 * MB, 2 * GB, 6 * GB)) for (held in listOf(0L, 300 * MB)) for (ceiling in listOf(null, 0L, 64 * MB, 4 * GB)) for (mode in ForegroundMode.entries) for (recovery in listOf(40, 100)) {
            val sample = available?.let { sampleOf(it, physicalBytes = 12 * GB) }
            var before: MemoryLimits? = null
            for (level in MemoryLevel.entries.sortedBy { it.severity }) {
                val now = MemoryBudget.limits(profile, level, sample, 900 * MB, held, ceiling, mode, recovery)
                val label = "${profile.tier} $level disponível=$available em uso=$held teto=$ceiling $mode $recovery%"
                before?.let { assertTrue("$label: $it -> $now", now.budgetBytes <= it.budgetBytes && now.cacheBytes <= it.cacheBytes && now.maxHeavy <= it.maxHeavy && it.tasks.containsAll(now.tasks) && now.contextPercent <= it.contextPercent) }
                if (ceiling != null) assertTrue(label, now.budgetBytes <= ceiling)
                assertTrue(label, now.budgetBytes <= profile.of(level).budgetCapMb * MB)
                if (available != null) assertTrue(label, now.freeBytes!! <= (available - 900 * MB).coerceAtLeast(0))
                before = now
            }
        }
    }

    @Test fun `propriedade - a mesma sequencia produz as mesmas decisoes`() {
        fun play(): List<List<Any?>> {
            val seen = ArrayList<List<Any?>>()
            scenario {
                fun note() { seen += snapshot.run { listOf(level, limits, recoveryPercent, reasons, sequence, platform.samples) } }
                for (bytes in listOf(5 * GB, 1_900 * MB, 700 * MB, null, 1_150 * MB, 5 * GB)) { available(bytes); note(); repeat(20) { advance(3_000); note() } }
                signal(MemorySignal.Trim(TrimKind.RUNNING_LOW)); note()
            }
            return seen
        }
        val first = play()
        assertEquals(first, play())
        assertFalse("a sequência precisa mudar de nível para provar algo", first.map { it[0] }.distinct().size < 3)
    }
}
