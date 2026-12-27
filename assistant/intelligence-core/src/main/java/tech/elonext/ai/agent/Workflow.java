package tech.elonext.ai.agent;

import tech.elonext.neural.api.Outcome;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Workflow engine for agent plans (§12): a small dependency graph of steps, executed one at a time in
 * topological order. One step at a time is deliberate: the device holds at most one language model and
 * the tools are cheap, so parallelism would add risk without a measurable gain.
 *
 * <p>Guarantees, each covered by WorkflowTest:
 * <ul>
 *   <li>the graph is validated before anything runs: unknown dependency, duplicate id or cycle → nothing runs;</li>
 *   <li>limits: at most {@link #MAX_STEPS} steps, a total time budget, and per-step attempts from the tool spec;</li>
 *   <li>a step runs only when all its dependencies COMPLETED (or were REQUESTED, i.e. handed to Android);
 *       a failed step marks its dependents SKIPPED instead of running them on missing data;</li>
 *   <li>replanning is bounded: a failed step may name one fallback step, tried once;</li>
 *   <li>a sensitive step waiting for confirmation pauses the workflow (status WAITING) with a checkpoint,
 *       and {@link #resume} continues from it without repeating completed steps;</li>
 *   <li>cancellation is immediate between steps and reported, never silently ignored;</li>
 *   <li>the report lists the real outcome of each step; nothing is shown as done unless its tool said so.</li>
 * </ul>
 */
public final class Workflow {
    public static final int MAX_STEPS = 8;

    public enum State { PENDING, RUNNING, COMPLETED, REQUESTED, FAILED, SKIPPED, WAITING, CANCELLED }

    /** What a step does. Implementations call the Neural Core executor or a deterministic engine. */
    public interface Action { Outcome run(Map<String, String> results) throws Exception; }

    public static final class Step {
        public final String id;
        public final String description;
        public final List<String> after;
        final Action action;
        final Step fallback;

        public Step(String id, String description, List<String> after, Action action) { this(id, description, after, action, null); }
        public Step(String id, String description, List<String> after, Action action, Step fallback) {
            this.id = id; this.description = description; this.after = after == null ? Collections.<String>emptyList() : after;
            this.action = action; this.fallback = fallback;
        }
    }

    /** Per-step record; the checkpoint of a workflow is the list of these. */
    public static final class Record {
        public final String id;
        public final String description;
        public State state = State.PENDING;
        public String detail = "";
        public boolean usedFallback;
        Record(Step s) { id = s.id; description = s.description; }
        @Override public String toString() { return id + "=" + state + (detail.isEmpty() ? "" : " (" + detail + ")"); }
    }

    public static final class Report {
        public final State state;
        public final List<Record> steps;
        public final String reason;
        public final long millis;
        Report(State state, List<Record> steps, String reason, long millis) { this.state = state; this.steps = steps; this.reason = reason; this.millis = millis; }

        public boolean done() { return state == State.COMPLETED || state == State.REQUESTED; }

        /** Plain report for the user: one numbered line per step with its real result. */
        public String text() {
            StringBuilder b = new StringBuilder();
            int i = 1;
            for (Record r : steps) {
                if (b.length() > 0) b.append('\n');
                b.append(i++).append(". ");
                switch (r.state) {
                    case COMPLETED: b.append(r.detail.isEmpty() ? r.description + ": feito." : r.detail); break;
                    case REQUESTED: b.append(r.description).append(": pedido enviado, sem confirmação do efeito."); break;
                    case FAILED: b.append(r.description).append(": não deu certo (").append(r.detail).append(")."); break;
                    case SKIPPED: b.append(r.description).append(": não executado, depende de um passo que falhou."); break;
                    case WAITING: b.append(r.description).append(": aguardando sua confirmação."); break;
                    case CANCELLED: b.append(r.description).append(": cancelado."); break;
                    default: b.append(r.description).append(": não iniciado."); break;
                }
                if (r.usedFallback && r.state == State.COMPLETED) b.append(" (por um caminho alternativo)");
            }
            return b.toString();
        }
    }

    private final List<Step> steps;
    private final Map<String, Step> byId = new LinkedHashMap<>();
    private final Map<String, Record> records = new LinkedHashMap<>();
    private final Map<String, String> results = new HashMap<>();
    private final List<Step> order;
    private final LongSupplier clock;
    private final long budgetMs;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final String invalid;

    public Workflow(List<Step> steps, LongSupplier clock, long budgetMs) {
        this.steps = new ArrayList<>(steps);
        this.clock = clock;
        this.budgetMs = budgetMs;
        String problem = null;
        if (steps.isEmpty()) problem = "plano vazio";
        else if (steps.size() > MAX_STEPS) problem = "plano com mais de " + MAX_STEPS + " passos";
        for (Step s : steps) {
            if (byId.put(s.id, s) != null) problem = "passo repetido: " + s.id;
            records.put(s.id, new Record(s));
        }
        if (problem == null)
            for (Step s : steps) for (String d : s.after) if (!byId.containsKey(d)) problem = "dependência desconhecida: " + d;
        List<Step> sorted = problem == null ? topological() : null;
        if (problem == null && sorted == null) problem = "dependências em ciclo";
        this.invalid = problem;
        this.order = sorted == null ? Collections.<Step>emptyList() : sorted;
    }

    /** Kahn's algorithm; keeps the given order among independent steps. Returns null on a cycle. */
    private List<Step> topological() {
        Map<String, Integer> indegree = new HashMap<>();
        for (Step s : steps) indegree.put(s.id, s.after.size());
        List<Step> out = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        boolean progress = true;
        while (out.size() < steps.size() && progress) {
            progress = false;
            for (Step s : steps) {
                if (placed.contains(s.id) || indegree.get(s.id) > 0) continue;
                out.add(s); placed.add(s.id); progress = true;
                for (Step t : steps) if (t.after.contains(s.id)) indegree.put(t.id, indegree.get(t.id) - 1);
                break;
            }
        }
        return out.size() == steps.size() ? out : null;
    }

    /** Requests cancellation; takes effect before the next step starts. */
    public void cancel() { cancelled.set(true); }

    public boolean cancelled() { return cancelled.get(); }

    /** Receives each step change, in order (0.6.0: the task log). */
    public interface Listener { void step(Record r); }
    private volatile Listener listener;
    public Workflow listen(Listener l) { listener = l; return this; }
    private void tell(Record r) { Listener l = listener; if (l != null) try { l.step(r); } catch (RuntimeException ignored) { } }

    /** Real progress: finished steps over all steps (0..1). Steps are counted, not guessed. */
    public float progress() {
        if (records.isEmpty()) return 0f;
        int done = 0;
        for (Record r : records.values()) if (r.state != State.PENDING && r.state != State.RUNNING && r.state != State.WAITING) done++;
        return done / (float) records.size();
    }

    public List<Record> checkpoint() {
        List<Record> copy = new ArrayList<>();
        for (Record r : records.values()) copy.add(r);
        return Collections.unmodifiableList(copy);
    }

    public Report run() { return execute(); }

    /** Continues a workflow paused on confirmation; completed steps are not repeated. */
    public Report resume() {
        for (Record r : records.values()) if (r.state == State.WAITING) r.state = State.PENDING;
        return execute();
    }

    private Report execute() {
        long start = clock.getAsLong();
        if (invalid != null) return new Report(State.FAILED, checkpoint(), invalid, 0);
        for (Step s : order) {
            Record rec = records.get(s.id);
            if (rec.state != State.PENDING) continue;
            if (cancelled.get()) { markRest(State.CANCELLED); return new Report(State.CANCELLED, checkpoint(), "cancelado pelo usuário", clock.getAsLong() - start); }
            if (clock.getAsLong() - start > budgetMs) { markRest(State.CANCELLED); return new Report(State.FAILED, checkpoint(), "tempo do plano esgotado", clock.getAsLong() - start); }
            String blocked = blockedBy(s);
            if (blocked != null) { rec.state = State.SKIPPED; rec.detail = "depende de " + blocked; tell(rec); continue; }
            rec.state = State.RUNNING;
            tell(rec);
            Outcome o = attempt(s);
            if (!o.ok() && o.status != Outcome.Status.NEEDS_CONFIRMATION && s.fallback != null) {
                Outcome alt = attempt(s.fallback);
                if (alt.ok() || alt.status == Outcome.Status.NEEDS_CONFIRMATION) { o = alt; rec.usedFallback = true; }
            }
            apply(rec, o);
            tell(rec);
            if (rec.state == State.WAITING) return new Report(State.WAITING, checkpoint(), "aguardando confirmação: " + s.description, clock.getAsLong() - start);
        }
        State overall = State.COMPLETED;
        for (Record r : records.values()) {
            if (r.state == State.FAILED || r.state == State.SKIPPED) { overall = State.FAILED; break; }
            if (r.state == State.REQUESTED) overall = State.REQUESTED;
        }
        return new Report(overall, checkpoint(), overall == State.FAILED ? "um ou mais passos não deram certo" : "", clock.getAsLong() - start);
    }

    private Outcome attempt(Step s) {
        try {
            Outcome o = s.action.run(Collections.unmodifiableMap(results));
            return o == null ? Outcome.of(Outcome.Status.FAILED, "passo sem resultado") : o;
        } catch (Exception e) {
            return Outcome.of(Outcome.Status.FAILED, e.getClass().getSimpleName());
        }
    }

    private void apply(Record rec, Outcome o) {
        rec.detail = o.detail;
        switch (o.status) {
            case COMPLETED: rec.state = State.COMPLETED; results.put(rec.id, o.detail); break;
            case REQUESTED: rec.state = State.REQUESTED; results.put(rec.id, o.detail); break;
            case NEEDS_CONFIRMATION: rec.state = State.WAITING; break;
            default: rec.state = State.FAILED; break;
        }
    }

    private String blockedBy(Step s) {
        for (String d : s.after) {
            State st = records.get(d).state;
            if (st != State.COMPLETED && st != State.REQUESTED) return d;
        }
        return null;
    }

    private void markRest(State st) {
        for (Record r : records.values()) if (r.state == State.PENDING) r.state = st;
    }
}
