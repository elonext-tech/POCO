package tech.elonext.ai.governor;

import java.util.concurrent.*;
import java.util.function.LongSupplier;

/**
 * Event-driven watchdog (MASTER §40): a unit of work (one generation, one model load) holds a lease with a
 * deadline; every sign of progress (a token, a chunk) moves the deadline. One timer task is scheduled for
 * the deadline only, so nothing polls. When a lease goes without progress past its limit, the watchdog
 * first asks the work to stop (cancel) and, if it still has not ended after a grace period, isolates it
 * (kill: the engine process is ended, which never touches the app process). Each stall is reported to the
 * Guardian, whose restart budget prevents restart loops.
 */
public final class Watchdog implements AutoCloseable {
    private final ScheduledExecutorService timer;
    private final LongSupplier clock;
    private final Guardian guardian;

    public Watchdog(Guardian guardian, LongSupplier clock) {
        this.guardian = guardian;
        this.clock = clock;
        ScheduledThreadPoolExecutor t = new ScheduledThreadPoolExecutor(1, r -> { Thread th = new Thread(r, "elx-watchdog"); th.setDaemon(true); return th; });
        t.setRemoveOnCancelPolicy(true);
        timer = t;
    }

    /** One watched unit of work. Close it when the work ends, however it ends. */
    public final class Lease implements AutoCloseable {
        private final String component;
        private final long idleMs, graceMs;
        private final Runnable cancel, kill;
        private long deadline;
        private boolean closed, cancelled, killed;
        private ScheduledFuture<?> pending;

        private Lease(String component, long firstMs, long idleMs, long graceMs, Runnable cancel, Runnable kill) {
            this.component = component; this.idleMs = idleMs; this.graceMs = graceMs; this.cancel = cancel; this.kill = kill;
            synchronized (this) { deadline = clock.getAsLong() + firstMs; arm(firstMs); }
        }

        /** Progress: the next stall is counted from now. */
        public synchronized void beat() {
            if (closed || cancelled) return;
            deadline = clock.getAsLong() + idleMs;
        }

        public synchronized boolean cancelled() { return cancelled; }
        public synchronized boolean killed() { return killed; }

        @Override public synchronized void close() {
            closed = true;
            if (pending != null) pending.cancel(false);
        }

        private void arm(long delayMs) { pending = timer.schedule(this::check, Math.max(1, delayMs), TimeUnit.MILLISECONDS); }

        private void check() {
            Runnable action;
            synchronized (this) {
                if (closed) return;
                long now = clock.getAsLong();
                if (!cancelled && now < deadline) { arm(deadline - now); return; }   // progress was made meanwhile
                if (!cancelled) {
                    cancelled = true;
                    action = cancel;
                    arm(graceMs);
                } else {
                    killed = true;
                    closed = true;
                    action = kill;
                }
            }
            // The stall is reported when it is detected; if the work then has to be killed, the failure it
            // raises is reported by its owner, so a hang that ignores cancel spends the budget faster.
            if (!killed()) guardian.failure(component, "sem progresso: cancelado pelo watchdog");
            try { if (action != null) action.run(); } catch (RuntimeException ignored) { }
        }
    }

    /**
     * @param firstMs limit until the first progress (covers loading and prompt processing)
     * @param idleMs  limit between two signs of progress afterwards
     * @param graceMs time the work has to end after being cancelled before it is killed
     */
    public Lease watch(String component, long firstMs, long idleMs, long graceMs, Runnable cancel, Runnable kill) {
        return new Lease(component, firstMs, idleMs, graceMs, cancel, kill);
    }

    @Override public void close() { timer.shutdownNow(); }
}
