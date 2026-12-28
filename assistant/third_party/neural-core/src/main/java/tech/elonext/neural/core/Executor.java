package tech.elonext.neural.core;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import tech.elonext.neural.api.*;
import tech.elonext.neural.api.Outcome.Status;

/**
 * The only path from a proposed call to an effect. The model proposes; this class checks the allowlist,
 * the typed arguments, the risk, the user's confirmation, duplicates, concurrency and time, then runs
 * the tool and asks it to verify. It never runs text as code or shell.
 */
public final class Executor implements AutoCloseable {
    /** Asks the user on an official screen. Must return true only after an explicit user action. */
    public interface Confirmation { boolean confirm(ToolSpec spec, Map<String, String> args); }
    public interface Sleeper { void sleep(long ms) throws InterruptedException; }

    private final Map<String, Tool> tools = new ConcurrentHashMap<>();
    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
    private final Map<String, Long> recent = new LinkedHashMap<>();
    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final Backoff backoff;
    private final Semaphore slots;
    private final long duplicateWindowMs;
    private final ExecutorService workers;

    public Executor(LongSupplier clock, Sleeper sleeper, Backoff backoff, int maxConcurrent, long duplicateWindowMs) {
        if (maxConcurrent < 1) throw new IllegalArgumentException("maxConcurrent must be positive");
        this.clock = clock; this.sleeper = sleeper; this.backoff = backoff;
        this.slots = new Semaphore(maxConcurrent); this.duplicateWindowMs = duplicateWindowMs;
        this.workers = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "neural-tool"); t.setDaemon(true); return t; });
    }

    /** Adds a tool to the allowlist. Ids are unique; a second registration is a programming error. */
    public void register(Tool tool) {
        String id = tool.spec().id;
        if (tools.putIfAbsent(id, tool) != null) throw new IllegalStateException("tool already registered: " + id);
        breakers.put(id, new CircuitBreaker(3, 30_000, clock));
    }

    public Set<String> capabilities() { return Collections.unmodifiableSet(new TreeSet<>(tools.keySet())); }

    public Outcome execute(ToolCall call, Confirmation confirmation) {
        Tool tool = tools.get(call.toolId);
        if (tool == null) return Outcome.of(Status.REJECTED, "ferramenta fora da lista permitida");
        ToolSpec spec = tool.spec();
        if (spec.risk == Risk.FORBIDDEN) return Outcome.of(Status.REJECTED, "ferramenta proibida");
        List<String> errors = spec.validate(call.args);
        if (!errors.isEmpty()) return Outcome.of(Status.REJECTED, String.join("; ", errors));
        if (spec.risk.needsConfirmation()) {
            if (call.origin == ToolCall.Origin.ROUTINE) return Outcome.of(Status.REJECTED, "ação sensível não entra em rotina");
            if (confirmation == null || !confirmation.confirm(spec, call.args)) return Outcome.of(Status.NEEDS_CONFIRMATION, "aguardando o usuário");
        }
        // Sensitive actions never repeat within the window. A reversible one ("liga, desliga, liga a lanterna")
        // is a duplicate only when the caller sends the same explicit key, i.e. the same request delivered twice.
        boolean dedupe = spec.risk == Risk.SENSITIVE || (call.explicitKey && spec.risk != Risk.READ_ONLY);
        if (dedupe && seenRecently(call.idempotencyKey)) return Outcome.of(Status.DUPLICATE, "mesma ação há pouco");
        // Bulkhead first, so a busy executor never touches the breaker's state.
        if (!slots.tryAcquire()) return Outcome.of(Status.REJECTED, "ocupado, tente de novo");
        try {
            CircuitBreaker breaker = breakers.get(spec.id);
            if (!breaker.allow()) return Outcome.of(Status.CIRCUIT_OPEN, "ferramenta em pausa após falhas seguidas");
            Outcome result = attempt(tool, call.args);
            if (result.ok()) breaker.success(); else if (result.status != Status.REJECTED) breaker.failure();
            return result;
        } finally {
            slots.release();
        }
    }

    private Outcome attempt(Tool tool, Map<String, String> args) {
        ToolSpec spec = tool.spec();
        String last = "";
        for (int n = 1; n <= spec.maxAttempts; n++) {
            Future<Outcome> f = workers.submit(() -> tool.run(args));
            try {
                Outcome o = f.get(spec.timeoutMs, TimeUnit.MILLISECONDS);
                if (o == null) return new Outcome(Status.FAILED, "ferramenta sem resultado", n);
                return verified(tool, args, o, n);
            } catch (TimeoutException e) {
                f.cancel(true);
                last = "tempo esgotado";
                if (!spec.risk.retryable() || n == spec.maxAttempts) return new Outcome(Status.TIMED_OUT, last, n);
            } catch (ExecutionException e) {
                if (!(e.getCause() instanceof Tool.TransientFailure) || n == spec.maxAttempts)
                    return new Outcome(Status.FAILED, e.getCause() instanceof Tool.TransientFailure ? e.getCause().getMessage() : e.getCause().getClass().getSimpleName(), n);
                last = e.getCause().getMessage();
            } catch (InterruptedException e) {
                f.cancel(true);
                Thread.currentThread().interrupt();
                return new Outcome(Status.FAILED, "interrompido", n);
            }
            try { sleeper.sleep(backoff.delay(n)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return new Outcome(Status.FAILED, "interrompido", n); }
        }
        return new Outcome(Status.FAILED, last, spec.maxAttempts);
    }

    /** COMPLETED only with independent confirmation; a read is its own confirmation. */
    private static Outcome verified(Tool tool, Map<String, String> args, Outcome o, int n) {
        if (o.status != Status.COMPLETED) return new Outcome(o.status, o.detail, n);
        if (tool.spec().risk == Risk.READ_ONLY) return new Outcome(Status.COMPLETED, o.detail, n);
        Boolean check;
        try { check = tool.verify(args); } catch (RuntimeException e) { check = null; }
        if (check == null) return new Outcome(Status.REQUESTED, "sem confirmação independente", n);
        return check ? new Outcome(Status.COMPLETED, o.detail, n) : new Outcome(Status.FAILED, "verificação não confirmou o efeito", n);
    }

    private synchronized boolean seenRecently(String key) {
        long now = clock.getAsLong();
        recent.values().removeIf(t -> now - t > duplicateWindowMs);
        if (recent.containsKey(key)) return true;
        recent.put(key, now);
        return false;
    }

    @Override public void close() { workers.shutdownNow(); }
}
