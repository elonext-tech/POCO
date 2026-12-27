package tech.elonext.neural.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CircuitBreakerTest {
    @Test void halfOpenLetsOneTrialThrough() {
        AtomicLong t = new AtomicLong();
        CircuitBreaker b = new CircuitBreaker(2, 100, t::get);
        b.failure(); assertTrue(b.allow());
        b.failure(); assertFalse(b.allow());
        t.addAndGet(100);
        assertTrue(b.allow()); assertFalse(b.allow(), "uma tentativa por vez");
        b.failure(); assertEquals(CircuitBreaker.State.OPEN, b.state());
        t.addAndGet(100); assertTrue(b.allow()); b.success();
        assertEquals(CircuitBreaker.State.CLOSED, b.state());
    }

    @Test void backoffStaysUnderCap() {
        Backoff k = new Backoff(50, 400, new Random(1));
        for (int a = 1; a < 40; a++) { long d = k.delay(a); assertTrue(d >= 0 && d <= 400, "tentativa " + a + ": " + d); }
    }
}
