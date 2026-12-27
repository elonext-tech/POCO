package tech.elonext.neural.core;

import java.util.function.LongSupplier;

/**
 * Stops calling a tool that keeps failing. After {@code threshold} failures in a row it opens for
 * {@code openMs}; then one trial call is let through (half-open): success closes it, failure reopens it.
 */
public final class CircuitBreaker {
    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int threshold;
    private final long openMs;
    private final LongSupplier clock;
    private int failures;
    private long openedAt;
    private State state = State.CLOSED;
    private boolean trialInFlight;

    public CircuitBreaker(int threshold, long openMs, LongSupplier clock) {
        if (threshold < 1 || openMs < 1) throw new IllegalArgumentException("threshold and openMs must be positive");
        this.threshold = threshold; this.openMs = openMs; this.clock = clock;
    }

    /** True if a call may go ahead now; in half-open state only one trial at a time. */
    public synchronized boolean allow() {
        if (state == State.OPEN && clock.getAsLong() - openedAt >= openMs) { state = State.HALF_OPEN; trialInFlight = false; }
        if (state == State.CLOSED) return true;
        if (state == State.HALF_OPEN && !trialInFlight) { trialInFlight = true; return true; }
        return false;
    }

    public synchronized void success() { failures = 0; state = State.CLOSED; trialInFlight = false; }

    public synchronized void failure() {
        failures++;
        if (state == State.HALF_OPEN || failures >= threshold) { state = State.OPEN; openedAt = clock.getAsLong(); trialInFlight = false; }
    }

    public synchronized State state() { return state; }
}
