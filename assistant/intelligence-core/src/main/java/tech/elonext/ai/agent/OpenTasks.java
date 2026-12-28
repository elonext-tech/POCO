package tech.elonext.ai.agent;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import tech.elonext.neural.api.Outcome;

import java.util.*;
import java.util.function.LongSupplier;

/**
 * Tasks that can be picked up again (module 71). Every step has its own row and its own key, written before the step
 * runs and again after it, so the database always tells three cases apart after the process dies: done (never runs
 * again), not started (runs on resume) and "started, end unknown" (the owner is asked, unless doing it twice changes
 * nothing). Nothing here runs a step by itself.
 */
public final class OpenTasks {
    public static final int KEEP = 20;
    /** Older than this, a half-done task is history: "continua" would surprise the owner. */
    public static final long FRESH_MS = 7 * 86_400_000L;

    public static final String RUNNING = "running", WAITING = "waiting", INTERRUPTED = "interrupted", FAILED = "failed", DONE = "done", CANCELLED = "cancelled";
    /** Step states besides DONE, FAILED and WAITING. */
    public static final String PENDING = "pending", STARTED = "started", SKIPPED = "skipped";

    public static final class Step {
        public final int index; public final String text, key, state, detail;
        Step(Db.Row r) { index = (int) r.num("idx"); text = r.str("step"); key = r.str("run_key"); state = r.str("state"); detail = r.str("detail"); }
        public boolean over() { return DONE.equals(state) || SKIPPED.equals(state); }
        /** It started and the process died before the result: it may or may not have happened. */
        public boolean unsure() { return STARTED.equals(state); }
        /** As the owner hears it: "abrir spotify", never the stored form. */
        public String describe() {
            if (Routines.isNotice(text)) return Routines.describeNotice(text);
            DeviceCommands.Command c = DeviceCommands.parse(text);
            return c == null ? text : c.describe();
        }
    }

    public static final class Task {
        public final long id, started, updated; public final String what, name, state; public final List<Step> steps;
        Task(Db.Row r, List<Step> steps) {
            id = r.num("id"); started = r.num("started"); updated = r.num("updated"); what = r.str("what"); name = r.str("name"); state = r.str("state");
            this.steps = Collections.unmodifiableList(steps);
        }
        public List<Step> done() { List<Step> l = new ArrayList<>(); for (Step s : steps) if (DONE.equals(s.state)) l.add(s); return l; }
        public List<Step> left() { List<Step> l = new ArrayList<>(); for (Step s : steps) if (!s.over()) l.add(s); return l; }
        public String title() { return "pedido".equals(what) || "plano".equals(what) ? "\"" + name + "\"" : what + " \"" + name + "\""; }
        /** "comando "modo foco": já fiz silenciar o som; falta abrir spotify" */
        public String describe() {
            return title() + ": " + (done().isEmpty() ? "nada foi feito ainda" : "já fiz " + words(done())) + (left().isEmpty() ? "" : "; falta " + words(left()));
        }
    }

    static String words(List<Step> steps) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) b.append(i == 0 ? "" : i == steps.size() - 1 ? " e " : ", ").append(steps.get(i).describe());
        return b.toString();
    }

    private final Db db;
    private final LongSupplier clock;

    /** @param clock the same clock as the rest of the core */
    public OpenTasks(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    /** Called once at start: what a dead process left running is marked interrupted. */
    public int recover() { return db.update("UPDATE open_tasks SET state = ? WHERE state = ?", INTERRUPTED, RUNNING); }

    public long begin(String what, String name, List<String> steps) {
        return db.transaction(() -> {
            long now = clock.getAsLong();
            long id = db.insert("INSERT INTO open_tasks(what, name, state, started, updated) VALUES (?,?,?,?,?)", what, Text.clip(name, 120), RUNNING, now, now);
            for (int i = 0; i < steps.size(); i++)
                db.insert("INSERT INTO open_task_steps(task, idx, step, run_key, state, updated) VALUES (?,?,?,?,?,?)", id, i, steps.get(i), id + ":" + now + ":" + i, PENDING, now);
            db.update("DELETE FROM open_task_steps WHERE task <= ?", id - KEEP);
            db.update("DELETE FROM open_tasks WHERE id <= ?", id - KEEP);
            return id;
        });
    }

    /** Takes the step before it runs. False when it already ran or is running: the caller must not run it again. */
    public boolean start(long task, int idx) {
        return db.update("UPDATE open_task_steps SET state = ?, updated = ? WHERE task = ? AND idx = ? AND state IN (?,?,?)", STARTED, clock.getAsLong(), task, idx, PENDING, WAITING, FAILED) > 0;
    }

    public void step(long task, int idx, String state, String detail) {
        db.update("UPDATE open_task_steps SET state = ?, detail = ?, updated = ? WHERE task = ? AND idx = ?", state, detail == null ? "" : Text.clip(detail, 200), clock.getAsLong(), task, idx);
    }

    public void state(long task, String state) { db.update("UPDATE open_tasks SET state = ?, updated = ? WHERE id = ?", state, clock.getAsLong(), task); }

    /** A request that turned out not to be a task leaves nothing behind. */
    public void drop(long task) { db.update("DELETE FROM open_task_steps WHERE task = ?", task); db.update("DELETE FROM open_tasks WHERE id = ?", task); }

    /** The step's action with its row kept right around it; a task without rows ({@code task < 0}) runs as it is. */
    public Workflow.Action guard(long task, int idx, Workflow.Action a) {
        if (task < 0) return a;
        return results -> {
            if (!start(task, idx)) return Outcome.of(Outcome.Status.COMPLETED, "Já estava feito.");
            Outcome o;
            try { o = a.run(results); }
            catch (Exception e) { o = Outcome.of(Outcome.Status.FAILED, e.getClass().getSimpleName()); }
            settle(task, idx, o);
            return o;
        };
    }

    void settle(long task, int idx, Outcome o) {
        if (o == null) step(task, idx, FAILED, "");
        else if (o.ok()) step(task, idx, DONE, o.detail);
        else if (o.status == Outcome.Status.NEEDS_CONFIRMATION) step(task, idx, WAITING, "");
        // Android stopped answering: it may still have happened, so it is not simply tried again.
        else step(task, idx, o.detail != null && o.detail.contains("demorou demais") ? STARTED : FAILED, o.detail);
    }

    public void end(long task, Workflow.State s) {
        if (task >= 0) state(task, s == Workflow.State.COMPLETED || s == Workflow.State.REQUESTED ? DONE : s == Workflow.State.CANCELLED ? CANCELLED : s == Workflow.State.WAITING ? WAITING : FAILED);
    }

    public Task get(long id) {
        Db.Row r = db.first("SELECT * FROM open_tasks WHERE id = ?", id);
        return r == null ? null : read(r);
    }

    private Task read(Db.Row r) {
        List<Step> steps = new ArrayList<>();
        for (Db.Row s : db.query("SELECT * FROM open_task_steps WHERE task = ? ORDER BY idx", r.num("id"))) steps.add(new Step(s));
        return new Task(r, steps);
    }

    /** Tasks with steps left, newest first: cut by the process dying, waiting for the owner, or stopped by a failure. */
    public List<Task> unfinished() {
        List<Task> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM open_tasks WHERE state IN (?,?,?) AND updated >= ? ORDER BY id DESC", INTERRUPTED, WAITING, FAILED, clock.getAsLong() - FRESH_MS)) {
            Task t = read(r);
            if (!t.left().isEmpty()) out.add(t);
        }
        return out;
    }
}
