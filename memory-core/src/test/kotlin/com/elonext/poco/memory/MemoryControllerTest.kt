@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory

import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.memory.contracts.ExitCause
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.PressureReason
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.contracts.TrimKind
import com.elonext.poco.memory.governor.ForegroundMode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryControllerTest {
    private fun ask(mb: Long, task: TaskClass = TaskClass.CONVERSATION, kind: MemoryKind = MemoryKind.TENSOR) = MemoryRequest("teste", mb * MB, task, kind)

    @Test
    fun `repouso normal nao agenda nada e eventos bastam`() = runTest {
        val lab = Lab(this)
        assertEquals("nada antes de start", 0, lab.phone.samples)
        lab.ram.start()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        val reads = lab.phone.samples
        advanceTimeBy(3_600_000); runCurrent()
        assertEquals(reads, lab.phone.samples)
        lab.phone.availableMb = 300
        lab.phone.emit(MemorySignal.Trim(TrimKind.UI_HIDDEN))
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        lab.ram.close()
        assertEquals(0, lab.phone.active)
        val after = lab.phone.samples
        advanceTimeBy(600_000)
        assertEquals("encerrado não lê", after, lab.phone.samples)
    }

    @Test
    fun `emergencia segue a ordem e nada pesado entra no meio`() = runTest {
        val lab = Lab(this)
        val log = mutableListOf<String>()
        val inside = mutableListOf<MemoryGrant>()
        listOf(ReleaseStage.IDLE_MODEL, ReleaseStage.POOL, ReleaseStage.CACHE).forEach { stage ->
            lab.ram.register(Shelf(stage, 50 * MB, log) { inside += lab.ram.allocations.tryReserve(ask(1, kind = MemoryKind.MODEL)) })
        }
        lab.ram.start()
        lab.memory(300)
        assertEquals(listOf("CACHE", "POOL", "IDLE_MODEL"), log)
        assertTrue(inside.size == 3 && inside.all { it is MemoryGrant.Refused })
        assertEquals(EmergencyStep.entries, lab.ram.diagnostics.emergencies().map { it.step })
        lab.ram.refresh()
        assertEquals("uma vez por entrada em crítico", 3, log.size)
        lab.ram.close()
    }

    @Test
    fun `emergencia cancela o que nao e essencial e preserva voz e comando`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val talk = async { lab.ram.run(ask(20), 0) { awaitCancellation() } }
        val wrapped = async { lab.ram.run(ask(20), 0) { try { awaitCancellation() } catch (_: Exception) { error("falha ao parar") } } }
        val voice = async { lab.ram.run(ask(5, TaskClass.VOICE), 0) { delay(1_000); "ouvi" } }
        runCurrent()
        lab.memory(300)
        assertEquals(TaskOutcome.Interrupted(MemoryLevel.CRITICAL), talk.await())
        assertEquals(TaskOutcome.Interrupted(MemoryLevel.CRITICAL), wrapped.await())
        assertEquals(TaskOutcome.Done("ouvi"), voice.await())
        assertEquals(TaskOutcome.Done(1), lab.ram.run(ask(1, TaskClass.LOCAL_COMMAND), 0) { 1 })
        assertEquals(RefusalReason.TASK_SUSPENDED, (lab.ram.run(ask(1), 0) { 1 } as TaskOutcome.Refused).refusal.reason)
        assertEquals(0L, lab.ram.allocations.heldBytes)
        lab.ram.close()
    }

    @Test
    fun `run devolve a reserva em erro e cancelamento e nao esconde o erro`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val failure = runCatching { lab.ram.run(ask(20), 0) { error("defeito") } }.exceptionOrNull()
        assertEquals("defeito", failure?.message)
        assertEquals(0L, lab.ram.allocations.heldBytes)
        val job = async { lab.ram.run(ask(20), 0) { awaitCancellation() } }
        runCurrent()
        assertEquals(20 * MB, lab.ram.allocations.heldBytes)
        job.cancelAndJoin()
        assertEquals(0L, lab.ram.allocations.heldBytes)
        lab.ram.close()
    }

    @Test
    fun `recuperacao volta em etapas e recaida recomeca`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val full = lab.ram.limits().budgetBytes
        lab.memory(300)
        lab.phone.availableMb = 5_000
        val seen = mutableListOf(lab.ram.state.value.recoveryPercent)
        val began = currentTime
        while (seen.last() < 100 && currentTime - began < 600_000) {
            advanceTimeBy(1_000); runCurrent()
            lab.ram.state.value.recoveryPercent.let { if (it != seen.last()) seen += it }
        }
        assertEquals(listOf(40, 60, 80, 100), seen)
        advanceTimeBy(120_000); runCurrent()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        assertEquals(full, lab.ram.limits().budgetBytes)
        val reads = lab.phone.samples
        advanceTimeBy(600_000); runCurrent()
        assertEquals("recuperado, volta ao repouso", reads, lab.phone.samples)
        lab.ram.close()
    }

    @Test
    fun `parado o nivel alto permanece e o normal vira desconhecido`() = runTest {
        val lab = Lab(this)
        lab.ram.start(); lab.ram.stop()
        assertEquals(MemoryLevel.UNKNOWN, lab.ram.state.value.level)
        assertEquals(0, lab.phone.active)
        lab.ram.start()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        lab.memory(300); lab.phone.availableMb = 5_000
        lab.ram.stop()
        advanceTimeBy(600_000); runCurrent()
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        lab.ram.close(); lab.ram.close()
        assertEquals(1, lab.phone.closed)
        assertThrows(IllegalStateException::class.java) { lab.ram.start() }
    }

    @Test
    fun `falha da leitura vira desconhecido registrado, sem derrubar`() = runTest {
        val lab = Lab(this)
        lab.phone.broken = true
        lab.ram.start()
        assertEquals(MemoryLevel.UNKNOWN, lab.ram.state.value.level)
        assertTrue(lab.ram.state.value.capabilities.limitations.any { "memória" in it })
        lab.phone.broken = false
        lab.ram.refresh()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        assertTrue(lab.ram.state.value.capabilities.limitations.isEmpty())
        lab.ram.close()
    }

    @Test
    fun `consumidor com defeito nao impede a limpeza dos outros`() = runTest {
        val lab = Lab(this)
        lab.ram.register(object : MemoryConsumer by Shelf(ReleaseStage.CACHE, MB) { override fun release(level: MemoryLevel, bytes: Long): Long = error("defeito") })
        val good = Shelf(ReleaseStage.CACHE, 10 * MB)
        val entry = lab.ram.register(good)
        lab.ram.start(); lab.memory(300)
        assertEquals(0L, good.bytes)
        entry.close(); good.bytes = 10 * MB
        lab.ram.mode(ForegroundMode.GAME)
        assertEquals("retirado não é mais chamado", 10 * MB, good.bytes)
        lab.ram.close()
    }

    @Test
    fun `falta de espaco solta o ocioso e tenta de novo`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val budget = lab.ram.limits().budgetBytes / MB
        val idle = lab.ram.broker.tryReserve(ask(budget - 10)) as MemoryGrant.Lease
        lab.ram.register(Shelf(ReleaseStage.IDLE_MODEL, idle.bytes) { idle.close() })
        assertTrue(lab.ram.broker.tryReserve(ask(100)) is MemoryGrant.Lease)
        lab.ram.close()
    }

    @Test
    fun `reserva decide com leitura recente e comando local nao le nada`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        advanceTimeBy(60_000)
        lab.phone.availableMb = 300
        val reads = lab.phone.samples
        assertTrue(lab.ram.broker.tryReserve(ask(1, TaskClass.LOCAL_COMMAND)) is MemoryGrant.Lease)
        assertEquals(reads, lab.phone.samples)
        assertTrue("a leitura velha dizia que cabia", lab.ram.broker.tryReserve(ask(20)) is MemoryGrant.Refused)
        lab.ram.close()
    }

    @Test
    fun `sinal do Android vale por um tempo e segundo plano solta o descartavel`() = runTest {
        val lab = Lab(this)
        val cache = Shelf(ReleaseStage.CACHE, 10 * MB)
        val model = Shelf(ReleaseStage.IDLE_MODEL, 10 * MB)
        lab.ram.register(cache); lab.ram.register(model)
        lab.ram.start()
        lab.phone.emit(MemorySignal.Trim(TrimKind.UI_HIDDEN))
        assertEquals(0L, cache.bytes)
        assertEquals("o modelo fica para a volta", 10 * MB, model.bytes)
        lab.phone.emit(MemorySignal.Trim(TrimKind.BACKGROUND))
        assertEquals(0L, model.bytes)
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        lab.phone.emit(MemorySignal.Trim(TrimKind.RUNNING_LOW))
        assertEquals(MemoryLevel.ELEVATED, lab.ram.state.value.level)
        assertTrue(PressureReason.TRIM_SIGNAL in lab.ram.state.value.reasons)
        advanceTimeBy(120_000); runCurrent()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        lab.ram.close()
    }

    @Test
    fun `jogo suspende o pesado, solta o ocioso e volta ao sair`() = runTest {
        val lab = Lab(this)
        val model = Shelf(ReleaseStage.IDLE_MODEL, 10 * MB)
        lab.ram.register(model); lab.ram.start()
        val before = lab.ram.limits()
        lab.ram.mode(ForegroundMode.GAME)
        assertEquals(0L, model.bytes)
        assertEquals(0, model.limits?.maxHeavy)
        assertTrue(lab.ram.broker.tryReserve(ask(10, kind = MemoryKind.MODEL)) is MemoryGrant.Refused)
        assertTrue(lab.ram.broker.tryReserve(ask(1, TaskClass.LOCAL_COMMAND)) is MemoryGrant.Lease)
        lab.ram.mode(ForegroundMode.NORMAL)
        assertEquals(before, lab.ram.limits())
        lab.ram.close()
    }

    @Test
    fun `controle so restringe e aplicar duas vezes da no mesmo`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        listOf(5_000L, 1_100L, 700L, 500L, 300L).forEach { free ->
            lab.memory(free)
            listOf(SystemState(), SystemState(pressure = MemoryPressure.CRITICAL)).forEach { state ->
                val base = roomy()
                val once = lab.ram.control.adjust(base, MemoryController.UNKNOWN_MEMORY, state)
                assertTrue("$free", once.memoryBudgetMb <= base.memoryBudgetMb && once.maxHeavyOperations <= base.maxHeavyOperations && base.allowedPriorities.containsAll(once.allowedPriorities))
                assertTrue(WorkPriority.CRITICAL in once.allowedPriorities)
                assertEquals(once, lab.ram.control.adjust(once, MemoryController.UNKNOWN_MEMORY, state))
            }
        }
        lab.ram.close()
    }

    @Test
    fun `temperatura reduz o orcamento e defeito nela nao libera nada`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val full = lab.ram.limits().budgetBytes
        var percent = 50
        lab.ram.followTemperature { percent }
        assertEquals(full / 2, lab.ram.limits().budgetBytes)
        percent = 100; lab.ram.refresh()
        assertEquals(full, lab.ram.limits().budgetBytes)
        lab.ram.followTemperature { error("sem termômetro") }
        assertTrue(lab.ram.limits().budgetBytes < full / 50)
        lab.ram.close()
    }

    @Test
    fun `reinicio devolve sugestao e nunca carrega`() = runTest {
        val store = MemoryStore()
        val first = Lab(this, store = store)
        first.ram.register(object : MemoryConsumer by Shelf(ReleaseStage.IDLE_MODEL, MB), NamedModels { override fun recentModelIds() = listOf("intent", "Nome Inválido") })
        assertNull(first.ram.start()?.previousLevel)
        first.memory(300)
        runCurrent()
        // O processo morre aqui, sem stop().
        val second = Lab(this, store = store)
        second.phone.known = listOf(ProcessExit(ExitCause.LOW_MEMORY, second.clock.wallMs(), null))
        val restored = second.ram.start()!!
        assertEquals(listOf("intent"), restored.suggestedModels)
        assertEquals(MemoryLevel.CRITICAL, restored.previousLevel)
        assertEquals(1, restored.lowMemoryKills)
        assertEquals("o nível atual vem de leitura nova", MemoryLevel.NORMAL, second.ram.state.value.level)
        assertEquals(0L, second.ram.allocations.heldBytes)
        first.ram.close(); second.ram.close()
    }

    @Test
    fun `medida completa e cara e respeita o intervalo`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val reads = lab.phone.samples
        assertEquals(100 * MB, lab.ram.measure().rssBytes)
        lab.ram.measure()
        assertEquals(reads + 1, lab.phone.samples)
        advanceTimeBy(5_001)
        lab.ram.measure()
        assertEquals(reads + 2, lab.phone.samples)
        lab.ram.close()
    }

    @Test
    fun `diagnostico nao leva nome de quem reservou`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val lease = lab.ram.broker.tryReserve(MemoryRequest("recado para Fulano", MB, TaskClass.CONVERSATION, MemoryKind.TENSOR)) as MemoryGrant.Lease
        val text = lab.ram.diagnostics.export()
        assertFalse("Fulano" in text)
        assertEquals(1, lab.ram.diagnostics.report().reservations.size)
        lease.close(); lab.ram.diagnostics.clear()
        assertTrue(lab.ram.diagnostics.history().isEmpty())
        lab.ram.close()
    }

    @Test
    fun `jogo interrompe conversa com modelo pesado e mantem a leve`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val heavy = backgroundScope.async { lab.ram.run(MemoryRequest("m", 100 * MB, TaskClass.CONVERSATION, MemoryKind.MODEL), 0) { awaitCancellation() } }
        val light = backgroundScope.async { lab.ram.run(MemoryRequest("t", MB, TaskClass.CONVERSATION, MemoryKind.TENSOR), 0) { awaitCancellation() } }
        runCurrent()
        lab.ram.mode(ForegroundMode.GAME)
        runCurrent()
        assertTrue("${heavy.isCompleted}", heavy.await() is TaskOutcome.Interrupted)
        assertTrue(light.isActive)
        lab.ram.close()
    }
}
