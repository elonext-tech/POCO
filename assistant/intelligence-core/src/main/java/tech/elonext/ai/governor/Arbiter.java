package tech.elonext.ai.governor;

/**
 * Priority between interactive and background work (resource arbitration, §12). A turn of conversation or
 * voice holds a {@link Ticket}; background jobs (embedding pending memories and document chunks) call
 * {@link #yieldToInteractive} between items, so they never compete with a turn for the CPU, the embedder or
 * memory bandwidth. After a turn ends, background work waits a short grace period, so a follow-up question
 * that arrives right away still finds the device free.
 */
public final class Arbiter {
    /** Held while interactive work runs; closing it twice is harmless. */
    public final class Ticket implements AutoCloseable {
        private boolean open = true;
        @Override public void close() {
            synchronized (Arbiter.this) {
                if (!open) return;
                open = false;
                interactive--;
                lastEnd = System.nanoTime();
                Arbiter.this.notifyAll();
            }
        }
    }

    private final long graceNanos;
    private int interactive;
    private long lastEnd = Long.MIN_VALUE / 2;

    /** @param graceMs how long background work keeps waiting after the last interactive work ended */
    public Arbiter(long graceMs) { this.graceNanos = graceMs * 1_000_000L; }

    public synchronized Ticket interactive() {
        interactive++;
        return new Ticket();
    }

    public synchronized boolean busy() { return interactive > 0; }

    /**
     * Called by background work before each item. Waits while interactive work runs (and during the grace
     * period after it). Returns true when the item may run now; false when the wait exceeded maxWaitMs or the
     * thread was interrupted, and the job should stop and be resumed later.
     */
    public synchronized boolean yieldToInteractive(long maxWaitMs) {
        long deadline = System.nanoTime() + maxWaitMs * 1_000_000L;
        while (true) {
            long now = System.nanoTime();
            long waitNanos;
            if (interactive > 0) waitNanos = deadline - now;
            else if (now - lastEnd < graceNanos) waitNanos = Math.min(deadline - now, graceNanos - (now - lastEnd));
            else return true;
            if (deadline - now <= 0) return false;
            try {
                long ms = Math.max(1, waitNanos / 1_000_000L);
                wait(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
