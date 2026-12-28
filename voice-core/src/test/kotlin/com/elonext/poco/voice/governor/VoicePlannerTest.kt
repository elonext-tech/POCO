package com.elonext.poco.voice.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.CountingBroker
import com.elonext.poco.voice.FakeClock
import com.elonext.poco.voice.FakeHost
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MB = 1024L * 1024
private fun model(id: String, role: VoiceModelRole, mb: Long) = VoiceModel(id, "1", role, emptyList(), "MIT", "", "", mb * MB, 2048)
private val SMALL = model("pequeno", VoiceModelRole.FAST_RECOGNIZER, 120)
private val FAST = model("rapido", VoiceModelRole.FAST_RECOGNIZER, 300)
private val CAREFUL = model("cuidadoso", VoiceModelRole.CAREFUL_RECOGNIZER, 700)
private val SPEECH = model("voz", VoiceModelRole.SYNTHESIZER, 250)
private val ALL = listOf(SMALL, FAST, CAREFUL, SPEECH)
private fun policy(mb: Int, heavy: Int = 1) = ResourcePolicy.CONSERVATIVE.copy(profile = PerformanceProfile.BALANCED, memoryBudgetMb = mb, maxConcurrency = 3, maxHeavyOperations = heavy)

class VoicePlannerTest {
    private fun plan(mb: Int, energy: EnergyLevel = EnergyLevel.NORMAL, tight: Boolean = false, heavy: Int = 1) = VoicePlanner.plan(policy(mb, heavy), energy, tight, ALL, 8)

    @Test fun `modelo e escolhido pelo orcamento`() {
        assertEquals("rapido", plan(1_000).recognizer); assertEquals("cuidadoso", plan(1_000).careful); assertTrue(plan(1_000).together)
        assertEquals("rapido", plan(512).recognizer); assertNull(plan(512).careful); assertFalse("reconhecer e falar não cabem juntos", plan(512).together)
        assertEquals("pequeno", plan(192).recognizer); assertNull(plan(192).synthesizer)
        assertNull(plan(64).recognizer); assertTrue(plan(64).reasons.isNotEmpty())
    }

    @Test fun `bateria memoria e calor so reduzem e o comando simples continua`() {
        val normal = plan(1_000)
        for (tightened in listOf(plan(1_000, EnergyLevel.CRITICAL), plan(1_000, tight = true), plan(1_000, heavy = 0))) {
            assertNotNull(tightened.recognizer)
            assertNull(tightened.careful); assertNull(tightened.synthesizer)
            assertTrue(tightened.threads <= normal.threads && tightened.maxTurnMs <= normal.maxTurnMs && tightened.keepWarmMs <= normal.keepWarmMs)
        }
    }

    private class Engine : AutoCloseable { var closed = 0; override fun close() { closed++ } }

    @Test fun `dois reconhecedores nunca ficam carregados e um pesado por vez sem folga`() = runBlocking {
        val broker = CountingBroker()
        val models = VoiceModels(FakeHost(policy(2_000)), VoiceMemoryPolicy(broker), FakeClock())
        val fast = Engine(); val careful = Engine(); val speech = Engine()
        models.use(FAST, 2, 10_000, false, { fast }) {}
        models.use(SPEECH, 2, 10_000, false, { speech }) {}
        assertEquals(setOf(VoiceModelRole.FAST_RECOGNIZER, VoiceModelRole.SYNTHESIZER), models.active)
        models.use(CAREFUL, 2, 10_000, false, { careful }) { assertEquals(1, fast.closed) }
        assertFalse(VoiceModelRole.FAST_RECOGNIZER in models.active)
        models.use(SPEECH, 2, 10_000, true, { error("já carregado") }) { _: Engine ->
            assertEquals(setOf(VoiceModelRole.SYNTHESIZER), models.active)
            assertEquals(1, careful.closed)
        }
        models.use(FAST, 2, 10_000, true, { Engine() }) { assertEquals(setOf(VoiceModelRole.FAST_RECOGNIZER), models.active) }
        assertEquals(1, speech.closed); assertEquals(1, careful.closed)
        assertEquals(FAST.memoryBytes, broker.held.get())
        models.close(); models.close()
        assertEquals(0L, broker.held.get())
        assertEquals(ModelGap.NOT_ADMITTED, (models.use(FAST, 2, 0, false, { Engine() }) {} as ModelUse.Missing).gap)
    }

    @Test fun `falha ao carregar e falta de memoria devolvem tudo`() = runBlocking {
        val broker = CountingBroker(200 * MB)
        val host = FakeHost(policy(2_000)); val models = VoiceModels(host, VoiceMemoryPolicy(broker), FakeClock())
        assertEquals(ModelGap.NOT_ENOUGH_RAM, (models.use(FAST, 2, 0, false, { Engine() }) {} as ModelUse.Missing).gap)
        assertEquals(ModelGap.LOAD_FAILED, (models.use(SMALL, 2, 0, false, { error("ruim") }) { _: Engine -> } as ModelUse.Missing).gap)
        assertEquals(0L, broker.held.get())
        val engine = Engine()
        runCatching { models.use(SMALL, 2, 0, false, { engine }) { error("uso falhou") } }
        assertEquals(1, engine.closed); assertEquals(0L, broker.held.get())
        assertTrue(host.admit(com.elonext.poco.core.policy.WorkRequest("x", WorkPriority.USER_VISIBLE, 0, true)) is com.elonext.poco.core.policy.Admission.Granted)
    }

    @Test fun `erro ao fechar um modelo nao prende a reserva dos demais`() = runBlocking {
        val broker = CountingBroker()
        val models = VoiceModels(FakeHost(policy(2_000)), VoiceMemoryPolicy(broker), FakeClock())
        val speech = Engine()
        models.use(FAST, 2, 10_000, false, { AutoCloseable { error("falha no fechamento") } }) {}
        models.use(SPEECH, 2, 10_000, false, { speech }) {}
        val failure = runCatching { models.use(SPEECH, 2, 10_000, true, { Engine() }) {} }
        assertTrue(failure.isFailure)
        assertEquals(1, speech.closed)
        assertEquals(0L, broker.held.get())
    }

    @Test fun `pressao durante a carga impede reter o modelo depois do comando`() = runBlocking {
        val broker = CountingBroker()
        val models = VoiceModels(FakeHost(policy(2_000)), VoiceMemoryPolicy(broker), FakeClock())
        val engine = Engine()
        val result = models.use(FAST, 2, 60_000, false, { models.release(); engine }) {
            assertEquals(0, it.closed)
            "feito"
        }
        assertEquals("feito", (result as ModelUse.Done).value)
        assertEquals(1, engine.closed)
        assertEquals(0L, broker.held.get())
    }

    @Test fun `pressao solta o ocioso e deixa terminar o que esta em uso`() = runBlocking {
        val broker = CountingBroker(); val clock = FakeClock()
        val models = VoiceModels(FakeHost(policy(2_000)), VoiceMemoryPolicy(broker), clock)
        val engine = Engine(); val go = CompletableDeferred<Unit>(); val inside = CompletableDeferred<Unit>()
        val job = async { models.use(FAST, 2, 60_000, false, { engine }) { inside.complete(Unit); go.await(); assertEquals(0, engine.closed); "ok" } }
        inside.await()
        assertEquals(0L, models.release())
        yield(); go.complete(Unit)
        assertEquals("ok", (job.await() as ModelUse.Done).value)
        assertEquals("sai ao terminar", 1, engine.closed)
        val warm = Engine()
        models.use(FAST, 2, 1_000, false, { warm }) {}
        assertTrue(models.expire()!! in 1..1_000)
        clock.advance(1_100)
        assertNull(models.expire()); assertEquals(1, warm.closed)
    }

    @Test fun `modelo carregado nao parece grande demais no turno seguinte`() = runBlocking {
        val host = FakeHost(policy(350)); val models = VoiceModels(host, VoiceMemoryPolicy(CountingBroker()), FakeClock())
        val governor = VoiceResourceGovernor(host, models, { ALL }, { EnergyLevel.NORMAL }, { MemoryLevel.NORMAL }, 8)
        assertEquals("rapido", governor.plan().recognizer)
        models.use(FAST, 2, 60_000, false, { Engine() }) {}
        host.policy.value = policy(50) // O Smart RAM desconta o que foi reservado fora do hospedeiro.
        assertEquals("rapido", governor.plan().recognizer)
        governor.adjust(governor.plan())
        assertEquals(setOf(VoiceModelRole.FAST_RECOGNIZER), models.active)
        host.policy.value = policy(1)
        governor.adjust(governor.plan())
        assertEquals("353 MB comportam 300", setOf(VoiceModelRole.FAST_RECOGNIZER), models.active)
        val critical = VoiceResourceGovernor(host, models, { ALL }, { EnergyLevel.CRITICAL }, { MemoryLevel.NORMAL }, 8)
        critical.adjust(critical.plan())
        assertEquals(emptySet<VoiceModelRole>(), models.active)
    }
}
