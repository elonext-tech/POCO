@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.audit

import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.memory.*
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.recovery.StateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Test

internal class ControlAuditTest {
    private fun ask(mb: Long, task: TaskClass = TaskClass.CONVERSATION) = MemoryRequest("a", mb * MB, task, MemoryKind.TENSOR)
    private fun limits(budgetMb: Long, freeMb: Long?) =
        MemoryLimits(MemoryLevel.NORMAL, budgetMb * MB, freeMb?.times(MB), 0, 2, TaskClass.entries.toSet(), 1_000, 100)

    @Test fun `sessao hospedada aberta depois da leitura desconta do disponivel`() = runTest {
        val c = AllocationCoordinator({ limits(2_000, 600) }, SchedulerClock(testScheduler), 32, { 0L }, { null })
        advanceTimeBy(100)
        c.hostedHeld(0)
        assertIs<MemoryGrant.Lease>(c.reserveNow(ask(500), hosted = true)).close()
        c.hostedHeld(500 * MB)
        assertIs<MemoryGrant.Refused>(c.tryReserve(ask(400)), "500 + 400 MB com 600 MB livres na leitura")
    }

    @Test fun `pedido que nunca cabe nao bloqueia os que cabem`() = runTest {
        val c = AllocationCoordinator({ limits(100, null) }, SchedulerClock(testScheduler))
        backgroundScope.launch { c.reserve(ask(1_000), 3_600_000) }
        runCurrent()
        repeat(8) { assertIs<MemoryGrant.Lease>(c.tryReserve(ask(1))).close() }
        advanceTimeBy(600_000)
        assertEquals(0L, c.heldBytes)
        assertIs<MemoryGrant.Lease>(c.tryReserve(ask(1)), "orçamento vazio e pedido de 1 MB recusado")
    }

    @Test fun `reserva ativa em nivel normal tem releitura`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        assertEquals(MemoryLevel.NORMAL, lab.ram.state.value.level)
        val lease = assertIs<MemoryGrant.Lease>(lab.ram.broker.tryReserve(ask(100)))
        lab.phone.availableMb = 300
        advanceTimeBy(300_000); runCurrent()
        val level = lab.ram.state.value.level
        lease.close(); lab.ram.close()
        assertEquals(MemoryLevel.CRITICAL, level)
    }

    @Test fun `espera em nivel normal percebe memoria liberada`() = runTest {
        val lab = Lab(this, 1_800)
        lab.ram.start()
        val got = backgroundScope.async { lab.ram.broker.reserve(ask(900), 200_000) }
        runCurrent()
        val level = lab.ram.state.value.level
        lab.phone.availableMb = 6_000
        advanceTimeBy(190_000); runCurrent()
        val done = got.isCompleted
        lab.ram.close()
        assertTrue(done, "nível $level")
    }

    @Test fun `limite antigo nao chega depois do novo`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        var armed = false
        val first = object : MemoryConsumer {
            override val name = "x"; override val stage = ReleaseStage.CACHE
            override fun heldBytes() = 0L
            override fun release(level: MemoryLevel, bytes: Long) = 0L
            override fun limits(limits: MemoryLimits) { if (armed) { armed = false; lab.memory(300) } }
        }
        val second = Shelf(ReleaseStage.POOL, 0)
        lab.ram.register(first); lab.ram.register(second)
        armed = true
        lab.memory(1_900)
        val now = lab.ram.limits(); val seen = second.limits
        lab.ram.close()
        assertEquals(MemoryLevel.CRITICAL, now.level)
        assertEquals(now.level, seen?.level, "consumidor ficou com ${seen?.cacheBytes} bytes de cache")
    }

    @Test fun `interface oculta nao apaga aviso critico ainda valido`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        lab.phone.emit(MemorySignal.Trim(TrimKind.RUNNING_CRITICAL))
        lab.phone.emit(MemorySignal.Trim(TrimKind.UI_HIDDEN))
        advanceTimeBy(25_000); runCurrent()
        val level = lab.ram.state.value.level
        lab.ram.close()
        assertEquals(MemoryLevel.CRITICAL, level)
    }

    @Test fun `pedido impossivel nao esvazia o que esta ocioso`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val models = Shelf(ReleaseStage.IDLE_MODEL, 200 * MB)
        lab.ram.register(models)
        assertIs<MemoryGrant.Refused>(lab.ram.broker.tryReserve(ask(100_000, TaskClass.BACKGROUND)))
        lab.ram.close()
        assertEquals(200 * MB, models.bytes)
    }

    @Test fun `teto termico vale sobre o teto do engine`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        lab.ram.guard(GovernedHost(roomy(memoryMb = 200)))
        lab.ram.followTemperature { 50 }
        val bytes = lab.ram.limits().budgetBytes
        lab.ram.close()
        assertTrue(bytes <= 100 * MB, "orçamento ${bytes / MB} MB com 50% de 200 MB")
    }

    @Test fun `parada limpa anterior nao encobre encerramento posterior`() = runTest {
        val store = MemoryStore()
        Lab(this, store = store).ram.apply { start(); stop(); close() }
        val killed = Lab(this, store = store)
        killed.ram.start() // o processo morre aqui, sem stop()
        val next = Lab(this, store = store)
        val restored = next.ram.start()
        killed.ram.close(); next.ram.close()
        assertEquals(false, restored?.cleanStop)
    }

    @Test fun `comando rapido passa durante a sonda`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val inner = GovernedHost(roomy(concurrency = 2))
        var guarded: MemoryHost? = null
        val fast = ArrayList<Admission>()
        val host = object : NeuralEngineHost by inner {
            override fun admit(request: WorkRequest): Admission {
                val answer = inner.admit(request)
                if (request.id == "memory-probe" && fast.size < 2) fast += lab.ram.guard(this).admit(WorkRequest("cmd", WorkPriority.CRITICAL, 1)).also { (it as? Admission.Granted)?.close() }
                return answer
            }
        }
        guarded = lab.ram.guard(host)
        val main = guarded.admit(WorkRequest("chat", WorkPriority.USER_VISIBLE, 50))
        lab.ram.close()
        assertIs<Admission.Granted>(main)
        assertTrue(fast.all { it is Admission.Granted }, "$fast")
    }

    @Test fun `comando local por run passa com 64 tarefas`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        repeat(64) { backgroundScope.launch { lab.ram.run(MemoryRequest("b", 1, TaskClass.VOICE, MemoryKind.TENSOR), 0) { awaitCancellation() } } }
        runCurrent()
        val out = lab.ram.run(MemoryRequest("c", 1024, TaskClass.LOCAL_COMMAND, MemoryKind.TENSOR), 0) { 1 }
        lab.ram.close()
        assertIs<TaskOutcome.Done<Int>>(out)
    }

    @Test fun `jogo suspende tarefa pesada em andamento`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        var out: TaskOutcome<Int>? = null
        val heavy = backgroundScope.launch { out = lab.ram.run(MemoryRequest("m", 100 * MB, TaskClass.REASONING, MemoryKind.MODEL), 0) { awaitCancellation() } }
        runCurrent()
        lab.ram.mode(com.elonext.poco.memory.governor.ForegroundMode.GAME)
        advanceTimeBy(60_000); runCurrent()
        val active = heavy.isActive
        heavy.cancel(); lab.ram.close()
        assertTrue(!active, "tarefa pesada segue viva em modo de jogo: $out")
    }

    private object Real : com.elonext.poco.core.contracts.EngineClock {
        override fun wallMs() = System.currentTimeMillis()
        override fun monotonicNs() = System.nanoTime()
    }

    @Test fun `aviso nao espera o disco`() {
        val entered = CountDownLatch(1); val go = CountDownLatch(1)
        val store = object : StateStore {
            override fun load(): ByteArray? = null
            private var saves = 0
            /** A primeira gravação é a de start(), que roda fora da thread principal por contrato. */
            override fun save(bytes: ByteArray) { if (saves++ == 0) return; entered.countDown(); go.await(10, TimeUnit.SECONDS) }
            override fun clear() = Unit
        }
        val phone = Bench(Real)
        val ram = MemoryController(phone, PROFILE, Real, Dispatchers.Default, MemoryConfig(), store)
        ram.start()
        phone.emit(MemorySignal.Trim(TrimKind.UI_HIDDEN))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val main = thread { phone.emit(MemorySignal.Foreground(false)) }
        main.join(1_500)
        val blocked = main.isAlive
        go.countDown(); main.join(); ram.close()
        assertTrue(!blocked, "a thread do aviso ficou presa na gravação")
    }

    @Test fun `temperatura e consultada fora das travas`() {
        val ram = MemoryController(Bench(Real), PROFILE, Real, Dispatchers.Default)
        ram.start()
        var stuck = false
        ram.followTemperature {
            val t = thread { ram.allocations.queued }
            t.join(500); if (t.isAlive) stuck = true
            100
        }
        val r = ram.allocations.tryReserve(MemoryRequest("a", MB, TaskClass.CONVERSATION, MemoryKind.TENSOR))
        (r as? MemoryGrant.Lease)?.close()
        ram.close()
        assertTrue(!stuck, "percentual térmico consultado com a trava do coordenador")
    }
}

private fun assertEquals(expected: Any?, actual: Any?, message: String = "") { if (expected != actual) throw AssertionError("$message: esperado $expected, veio $actual") }
private fun assertTrue(ok: Boolean, message: String = "") { if (!ok) throw AssertionError(message) }
private inline fun <reified T> assertIs(value: Any?, message: String = ""): T = value as? T ?: throw AssertionError("$message: esperado ${T::class.simpleName}, veio $value")
