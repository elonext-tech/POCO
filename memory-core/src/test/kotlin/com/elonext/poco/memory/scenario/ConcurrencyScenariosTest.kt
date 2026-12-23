@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory.scenario

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Cenários 13 e 14: o coordenador único sob disputa. */
class ConcurrencyScenariosTest {
    private val rivals = TaskClass.entries - TaskClass.LOCAL_COMMAND

    @Test fun `cenario 13 - milhares de pedidos concorrentes nunca passam do limite e terminam em zero`() {
        for (seed in 1..10) realTime {
            val broker = AllocationCoordinator({ limitsOf(budgetBytes = 100) }, EngineClock.System)
            val live = AtomicLong()
            val worst = AtomicLong()
            val granted = AtomicInteger()
            List(16) { worker ->
                launch(Dispatchers.Default) {
                    val random = Random(seed * 1_000 + worker)
                    repeat(200) {
                        val ask = request(random.nextLong(1, 60), rivals.random(random))
                        // Um terço desiste logo, no meio da fila ou na concessão: é aí que a reserva costuma se perder.
                        val grant = when (random.nextInt(3)) {
                            0 -> broker.tryReserve(ask)
                            1 -> broker.reserve(ask, 5_000)
                            else -> { launch { broker.reserve(ask, 5_000).let { (it as? MemoryGrant.Lease)?.close() } }.also { yield(); it.cancel(); it.join() }; null }
                        }
                        if (grant is MemoryGrant.Lease) {
                            granted.incrementAndGet()
                            val now = live.addAndGet(grant.bytes)
                            worst.accumulateAndGet(now, ::maxOf)
                            if (random.nextBoolean()) grant.commit()
                            yield()
                            live.addAndGet(-grant.bytes)
                            grant.close()
                            if (random.nextBoolean()) grant.close()
                        }
                    }
                }
            }.joinAll()
            assertTrue("semente $seed: ${worst.get()} de 100", worst.get() <= 100)
            assertTrue("semente $seed", granted.get() > 0)
            assertEquals("semente $seed: ${broker.held()}", 0L, broker.heldBytes)
            assertEquals("semente $seed", 0, broker.queued)
            broker.tryReserve(request(100)).lease().close()
            broker.close()
        }
    }

    @Test fun `cenario 13 - fechar duas vezes nao abre espaco a mais e reduzir nunca aumenta`() {
        val broker = coordinator()
        val a = broker.tryReserve(request(60)).lease()
        val b = broker.tryReserve(request(40)).lease()
        assertEquals(RefusalReason.OVER_BUDGET, broker.tryReserve(request(1)).refusal())
        a.close(); a.close()
        assertEquals(40L, broker.heldBytes)
        broker.tryReserve(request(61)).refusal()
        b.shrink(10)
        assertEquals(10L, b.bytes)
        assertThrows(IllegalArgumentException::class.java) { b.shrink(11) }
        assertEquals(10L, broker.heldBytes)
        b.close()
        assertEquals(0L, broker.heldBytes)
    }

    @Test fun `cenario 13 - reserva ainda nao alocada desconta do disponivel uma unica vez`() {
        val broker = coordinator(limits = { limitsOf(budgetBytes = 1_000, freeBytes = 100) })
        val first = broker.tryReserve(request(70)).lease()
        assertEquals(RefusalReason.NO_FREE_MEMORY, broker.tryReserve(request(31)).refusal())
        val second = broker.tryReserve(request(30)).lease()
        first.close(); second.close()
        broker.tryReserve(request(100)).lease().close()
    }

    private fun coordinator(maxQueue: Int = 32, clock: EngineClock = EngineClock.System, limits: () -> MemoryLimits = { limitsOf(budgetBytes = 100) }) = AllocationCoordinator(limits, clock, maxQueue)
    private fun TestScope.clock() = object : EngineClock {
        override fun wallMs(): Long = currentTime
        override fun monotonicNs(): Long = currentTime * 1_000_000
    }

    @Test fun `cenario 14 - fila cheia recusa o excedente, e prazo e cancelamento liberam a vaga`() = runTest {
        val broker = coordinator(maxQueue = 2, clock = clock())
        val all = broker.tryReserve(request(100)).lease()
        val late = async { broker.reserve(request(10), 1_000) }
        val gone = async { broker.reserve(request(10), 60_000) }
        runCurrent()
        assertEquals(2, broker.queued)
        assertEquals(RefusalReason.QUEUE_FULL, broker.reserve(request(10), 60_000).refusal())
        assertEquals("recusa na hora", 0L, currentTime)
        broker.tryReserve(request(MB, TaskClass.LOCAL_COMMAND)).lease().close()
        gone.cancel(); runCurrent()
        assertEquals(1, broker.queued)
        assertEquals(RefusalReason.TIMEOUT, late.await().refusal())
        assertEquals(1_000L, currentTime)
        assertEquals(0, broker.queued)
        all.close()
        assertEquals(0L, broker.heldBytes)
    }

    @Test fun `cenario 14 - a fila respeita prioridade e depois chegada`() = runTest {
        val broker = coordinator(clock = clock())
        val all = broker.tryReserve(request(100)).lease()
        val order = events()
        val asks = listOf("fundo" to TaskClass.BACKGROUND, "conversa-1" to TaskClass.CONVERSATION, "conversa-2" to TaskClass.CONVERSATION, "voz" to TaskClass.VOICE)
        val jobs = asks.map { (name, task) -> launch { broker.reserve(request(100, task, owner = name), 60_000).lease().let { order += name; it.close() } }.also { runCurrent() } }
        assertEquals(4, broker.queued)
        all.close()
        jobs.joinAll()
        assertEquals(listOf("voz", "conversa-1", "conversa-2", "fundo"), order.toList())
    }

    @Test fun `cenario 14 - pedido que nao cabe nao prende para sempre os que cabem`() = runTest {
        val broker = coordinator(clock = clock())
        val held = broker.tryReserve(request(80)).lease()
        val big = async { broker.reserve(request(90, TaskClass.VOICE), 5_000) }
        runCurrent()
        val small = List(3) { async { withTimeoutOrNull(20_000) { broker.reserve(request(5, TaskClass.CONVERSATION), 10_000) } } }.awaitAll()
        small.forEach { requireNotNull(it) { "presa atrás do pedido grande" }.lease().close() }
        assertEquals(RefusalReason.TIMEOUT, big.await().refusal())
        held.close()
        assertEquals(0L, broker.heldBytes)
    }

    @Test fun `cenario 14 - reduzir o limite barra o proximo e aumentar acorda a fila`() = runTest {
        var budget = 100L
        val broker = coordinator(clock = clock(), limits = { limitsOf(budgetBytes = budget) })
        budget = 10
        broker.limitsChanged()
        broker.tryReserve(request(50)).refusal()
        val held = broker.tryReserve(request(10)).lease()
        val waiting = async { broker.reserve(request(10), 60_000) }
        runCurrent()
        assertTrue(waiting.isActive)
        budget = 100
        broker.limitsChanged(); runCurrent()
        assertTrue("deveria acordar sem esperar outra devolução", waiting.isCompleted)
        waiting.await().lease().close(); held.close()
        val stuck = broker.tryReserve(request(100)).lease()
        val last = async { broker.reserve(request(10), 60_000) }
        runCurrent()
        broker.close(); runCurrent()
        assertEquals("fechar responde a quem espera", RefusalReason.CLOSED, last.await().refusal())
        stuck.close()
        assertEquals(0L, broker.heldBytes)
    }
}
