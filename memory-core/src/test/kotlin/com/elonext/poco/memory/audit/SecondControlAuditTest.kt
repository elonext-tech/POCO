@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.audit

import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.memory.*
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.AllocationCoordinator
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.memory.governor.SystemReserve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class SecondControlAuditTest {
    private object Real : com.elonext.poco.core.contracts.EngineClock {
        override fun wallMs() = System.currentTimeMillis()
        override fun monotonicNs() = System.nanoTime()
    }

    private fun limits(heavy: Int) = MemoryLimits(MemoryLevel.NORMAL, 100 * MB, null, 0, heavy, TaskClass.entries.toSet(), 1_000, 100)
    private fun ask(mb: Long, kind: MemoryKind = MemoryKind.TENSOR) = MemoryRequest("a", mb * MB, TaskClass.CONVERSATION, kind)

    @Test fun `admissao hospedada segue contada ate o engine informar`() = runTest {
        val c = AllocationCoordinator({ limits(2) }, SchedulerClock(testScheduler))
        c.hostedHeld(0)
        (c.reserveNow(ask(60), hosted = true) as MemoryGrant.Lease).close()
        assertEquals(60 * MB, c.heldBytes)
    }

    @Test fun `modelo barrado pelo limite de pesados nao segura os leves`() = runTest {
        val c = AllocationCoordinator({ limits(0) }, SchedulerClock(testScheduler))
        backgroundScope.launch { c.reserve(ask(10, MemoryKind.MODEL), 3_600_000) }
        runCurrent()
        repeat(8) { (c.tryReserve(ask(1)) as MemoryGrant.Lease).close() }
        advanceTimeBy(600_000)
        val last = c.tryReserve(ask(1))
        assertTrue("zero reservado: $last", last is MemoryGrant.Lease)
    }

    @Test fun `onLowMemory nao rebaixa um aviso critico`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        lab.phone.emit(MemorySignal.Trim(TrimKind.RUNNING_CRITICAL))
        lab.phone.emit(MemorySignal.Trim(TrimKind.BACKGROUND_PRESSURE))
        advanceTimeBy(25_000); runCurrent()
        val level = lab.ram.state.value.level
        lab.ram.close()
        assertEquals(MemoryLevel.CRITICAL, level)
    }

    @Test fun `entrar em jogo nao consulta a temperatura com a trava do controlador`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        backgroundScope.launch { lab.ram.run(MemoryRequest("r", MB, TaskClass.REASONING, MemoryKind.TENSOR), 0) { awaitCancellation() } }
        runCurrent()
        var stuck = false
        lab.ram.followTemperature {
            // Fecha um registro inexistente para o controlador: guard() e refresh() pedem a mesma trava.
            val t = thread { lab.ram.guard(HOST) }
            t.join(500); if (t.isAlive) stuck = true
            100
        }
        val before = stuck
        lab.ram.mode(ForegroundMode.GAME)
        lab.ram.followTemperature { 100 }
        lab.ram.close()
        assertTrue("fora do jogo também ficou preso", !before)
        assertTrue("temperatura consultada com a trava", !stuck)
    }

    @Test fun `percentual antigo nao substitui o novo`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        var now = 100; var armed = false
        lab.ram.followTemperature {
            val read = now
            if (armed) { armed = false; now = 20; lab.ram.reconsider() }
            read
        }
        val shelf = Shelf(ReleaseStage.CACHE, 0)
        lab.ram.register(shelf)
        armed = true
        lab.ram.reconsider()
        val seen = shelf.limits!!.budgetBytes; val real = lab.ram.limits().budgetBytes
        lab.ram.close()
        assertEquals(real, seen)
    }

    @Test fun `sessao registrada antes de carregar nao parece queda do aparelho`() {
        val r = SystemReserve(PROFILE)
        fun at(s: Long, availableMb: Long, ownMb: Long) = r.observe(MemorySample(s * 1_000_000_000, PHYSICAL_MB * MB, availableMb * MB, THRESHOLD_MB * MB), ownMb * MB)
        at(1, 5_000, 0); at(2, 5_000, 500); at(3, 4_500, 500)
        assertEquals(0L, r.largestDrop())
    }

    @Test fun `comando rapido recusado pela sonda tenta de novo mesmo se ela acabou`() {
        val inner = GovernedHost(roomy(concurrency = 2))
        val full = CountDownLatch(1); val refused = CountDownLatch(1); val finished = CountDownLatch(1)
        var probes = 0; var tries = 0
        val host = object : NeuralEngineHost by inner {
            override fun admit(request: WorkRequest): Admission {
                val answer = inner.admit(request)
                if (request.id == "memory-probe" && ++probes == 2) { full.countDown(); refused.await(5, TimeUnit.SECONDS) }
                if (request.id == "cmd" && ++tries == 1) { refused.countDown(); finished.await(5, TimeUnit.SECONDS) }
                return answer
            }
        }
        val ram = MemoryController(Bench(Real), PROFILE, Real, Dispatchers.Default)
        ram.start()
        val guarded = ram.guard(host)
        var chat: Admission? = null
        val main = thread { chat = guarded.admit(WorkRequest("chat", WorkPriority.USER_VISIBLE, 50)); finished.countDown() }
        full.await(5, TimeUnit.SECONDS)
        val fast = guarded.admit(WorkRequest("cmd", WorkPriority.CRITICAL, 1))
        main.join(); ram.close()
        assertTrue("$chat", chat is Admission.Granted)
        assertTrue("há uma vaga livre: $fast", fast is Admission.Granted)
    }

    private companion object { val HOST = GovernedHost() }
}
