package tech.elonext.ai.governor;

import tech.elonext.neural.core.Backoff;
import tech.elonext.neural.core.CircuitBreaker;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Failure isolation and recovery per component (MASTER §40): each component (llm, embeddings, asr,
 * tts, database, bridge…) has a circuit breaker (Neural Core) and a restart budget with exponential
 * backoff and jitter. After the budget is exhausted the component stays down until the user retries:
 * there is no infinite restart loop.
 */
public final class Guardian {
    public enum Health { OK, DEGRADED, DOWN }

    private static final class Component {
        final CircuitBreaker breaker;
        final Deque<Long> restarts = new ArrayDeque<>();
        String lastError = "";
        long nextAllowed;
        int consecutive;
        Component(CircuitBreaker b) { breaker = b; }
    }

    private final Map<String, Component> components = new LinkedHashMap<>();
    private final LongSupplier clock;
    private final Backoff backoff;
    private final int maxRestarts;
    private final long windowMs;

    public Guardian(LongSupplier clock, Random random, int maxRestarts, long windowMs) {
        this.clock = clock; this.backoff = new Backoff(1000, 60_000, random); this.maxRestarts = maxRestarts; this.windowMs = windowMs;
    }

    private synchronized Component c(String name) {
        return components.computeIfAbsent(name, k -> new Component(new CircuitBreaker(3, 30_000, clock)));
    }

    /** True when the component may start or be called now. */
    public synchronized boolean allow(String name) {
        Component x = c(name);
        long now = clock.getAsLong();
        if (now < x.nextAllowed) return false;
        while (!x.restarts.isEmpty() && x.restarts.peekFirst() < now - windowMs) x.restarts.pollFirst();
        if (x.restarts.size() >= maxRestarts) return false;
        return x.breaker.allow();
    }

    public synchronized void success(String name) {
        Component x = c(name);
        x.breaker.success();
        x.consecutive = 0;
        x.lastError = "";
    }

    public synchronized void failure(String name, String error) {
        Component x = c(name);
        x.breaker.failure();
        x.consecutive++;
        x.lastError = error == null ? "" : tech.elonext.ai.security.Redactor.redact(error);
        x.restarts.addLast(clock.getAsLong());
        x.nextAllowed = clock.getAsLong() + backoff.delay(x.consecutive);
    }

    /** User-initiated retry clears the restart budget (but not the history shown in diagnostics). */
    public synchronized void reset(String name) {
        Component x = c(name);
        x.restarts.clear(); x.nextAllowed = 0; x.consecutive = 0; x.breaker.success();
    }

    public synchronized Health health(String name) {
        Component x = c(name);
        if (x.restarts.size() >= maxRestarts || x.breaker.state() == CircuitBreaker.State.OPEN) return Health.DOWN;
        return x.consecutive > 0 ? Health.DEGRADED : Health.OK;
    }

    /** Parts that are down now, by name. */
    public synchronized List<String> troubled() {
        List<String> out = new ArrayList<>();
        for (String n : components.keySet()) if (health(n) == Health.DOWN) out.add(n);
        return out;
    }

    public synchronized Map<String, String> report() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Component> e : components.entrySet())
            out.put(e.getKey(), health(e.getKey()) + (e.getValue().lastError.isEmpty() ? "" : " — " + e.getValue().lastError));
        return out;
    }
}
