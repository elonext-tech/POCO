package com.elonext.poco.neural

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.session.SessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class SessionManagerTest {
    private val clock = FakeClock()
    private val unused = mutableListOf<String>()
    private var limit = 100
    private val sessions = SessionManager({ limit }, idleMs = 1_000, clock = clock, onUnused = { synchronized(unused) { unused += it } })
    private val cpu = FakeBackend(Backend.CPU_OPTIMIZED, openDelayMs = 20)
    private fun acquire(id: String = "m", threads: Int = 1, memory: Int = 10, backend: FakeBackend = cpu) = sessions.acquire(identity(manifest(id, memoryMb = memory)), backend, SessionOptions(threads))

    @Test fun `pedidos simultaneos abrem uma unica sessao e nunca a usam ao mesmo tempo`() {
        val model = identity()
        val threads = (1..16).map { thread { repeat(20) {
            val lease = sessions.acquire(model, cpu, SessionOptions())
            lease.session.run(input(), input()); lease.release(true)
        } } }
        threads.forEach { it.join() }
        assertEquals(1, cpu.opened.get()); assertEquals(320, cpu.runs.get()); assertEquals(0, cpu.overlap.get())
        assertEquals(319, sessions.stats.reused); assertEquals(0, sessions.stats.busy)
        sessions.close()
        assertEquals(1, cpu.closed.get()); assertEquals(0, sessions.stats.open)
    }

    @Test fun `sessao ociosa vence e o modelo e esquecido`() {
        acquire().release(true)
        assertEquals(1_000L, sessions.releaseIdle())
        clock.now += 400_000_000; assertEquals(600L, sessions.releaseIdle())
        clock.now += 600_000_000; assertNull(sessions.releaseIdle())
        assertEquals(1, cpu.closed.get()); assertEquals(listOf("m"), unused)
        assertTrue(!acquire().reused)
    }

    @Test fun `falta de memoria fecha a ociosa mais antiga e nunca a que esta em uso`() {
        val busy = acquire("a", memory = 50); clock.now = 1
        acquire("b", memory = 25).release(true); clock.now = 2
        acquire("c", memory = 25).release(true)
        acquire("d", memory = 20).release(true)
        assertEquals(listOf("b"), unused)
        val e = assertThrows(NeuralException::class.java) { acquire("e", memory = 60) }
        assertEquals(NeuralErrorCode.MODEL_OVER_BUDGET, e.error.code)
        busy.session.run(input(), input()); busy.release(true)
        sessions.trim(); assertEquals(0, sessions.stats.open); assertEquals(cpu.opened.get(), cpu.closed.get())
    }

    @Test fun `descarregar durante o uso espera a devolucao`() {
        val lease = acquire()
        sessions.unload("m")
        assertEquals(0, cpu.closed.get()); lease.session.run(input(), input())
        lease.release(true); lease.release(true)
        assertEquals(1, cpu.closed.get()); assertEquals(0, sessions.stats.open)
    }

    @Test fun `sessao com defeito e descartada e abertura com falha nao deixa reserva`() {
        acquire().release(false)
        assertEquals(1, cpu.closed.get()); assertTrue(!acquire().also { it.release(true) }.reused)
        val broken = object : com.elonext.poco.neural.contracts.InferenceBackend by cpu { override val name = "x"; override fun open(model: com.elonext.poco.neural.contracts.LoadedModel, options: SessionOptions) = error("driver") }
        repeat(3) { assertThrows(IllegalStateException::class.java) { sessions.acquire(identity(manifest("z", memoryMb = 80)), broken, SessionOptions()) } }
        assertEquals(1, sessions.stats.open)
    }

    @Test fun `orcamento de threads menor reabre a sessao e o mesmo orcamento reutiliza`() {
        val a = acquire(threads = 4).also { it.release(true) }
        assertSame(a.session, acquire(threads = 4).also { it.release(true) }.session)
        assertTrue(!acquire(threads = 1).also { it.release(true) }.reused)
        assertEquals(1, cpu.closed.get())
    }
}
