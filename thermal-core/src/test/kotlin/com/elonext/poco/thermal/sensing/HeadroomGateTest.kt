package com.elonext.poco.thermal.sensing

import com.elonext.poco.core.contracts.EngineClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Relógio controlado pelos testes deste pacote. */
internal class SensingClock(@Volatile var ns: Long = 0) : EngineClock {
    override fun wallMs(): Long = ns / NS_PER_MS
    override fun monotonicNs(): Long = ns
    fun seconds(value: Long) { ns += value * NS_PER_SECOND }
}

class HeadroomGateTest {
    @Test fun allowsOneQueryPerTenSeconds() {
        // O relógio monotônico pode começar em qualquer valor, inclusive negativo.
        val clock = SensingClock(-5 * NS_PER_SECOND)
        val gate = HeadroomGate(clock)
        assertEquals(0, gate.remainingMs())
        assertTrue(gate.tryAcquire())
        assertFalse(gate.tryAcquire())
        clock.ns += 10 * NS_PER_SECOND - 1
        assertEquals(1, gate.remainingMs())
        assertFalse(gate.tryAcquire())
        clock.ns += 1
        assertEquals(0, gate.remainingMs())
        assertTrue(gate.tryAcquire())
    }

    @Test fun simultaneousRequestsGetASingleQuery() {
        val gate = HeadroomGate(SensingClock())
        val start = CountDownLatch(1)
        val granted = AtomicInteger()
        val threads = List(16) { thread { start.await(); repeat(100) { if (gate.tryAcquire()) granted.incrementAndGet() } } }
        start.countDown()
        threads.forEach(Thread::join)
        assertEquals(1, granted.get())
    }

    @Test fun rejectsIntervalBelowTheMinimum() {
        assertThrows(IllegalArgumentException::class.java) { HeadroomGate(SensingClock(), 9 * NS_PER_SECOND) }
    }
}
