package tech.elonext.neural.core;

import java.util.Random;

/** Exponential backoff with full jitter: a random wait in [0, min(cap, base * 2^attempt)]. */
public final class Backoff {
    private final long baseMs, capMs;
    private final Random random;

    public Backoff(long baseMs, long capMs, Random random) {
        if (baseMs <= 0 || capMs < baseMs) throw new IllegalArgumentException("need 0 < base <= cap");
        this.baseMs = baseMs; this.capMs = capMs; this.random = random;
    }

    /** Wait before retry number {@code attempt} (1 = first retry). */
    public long delay(int attempt) {
        int shift = Math.min(Math.max(attempt - 1, 0), 30);
        long ceiling = Math.min(capMs, baseMs << shift);
        return (long) (random.nextDouble() * (ceiling + 1));
    }
}
