package tech.elonext.ai.agent;

import java.util.*;
import java.util.function.LongSupplier;

/**
 * The agent's tasks as the owner sees them (0.6.0, etapa 44): each with an id, its goal, a state, the steps with their
 * outcome, real progress (finished steps over all steps), a short log, its limits and a cancel. Only the last
 * {@link #KEEP} tasks are kept, in memory: a task is a running plan, not a record of the owner's life.
 */
public final class AgentTasks {
    public static final int KEEP = 20, LOG_LINES = 40;

    public static final class Task {
        public final long id;
        public final String goal, client;
        public final long started;
        public final int maxSteps;
        public final long budgetMs;
        volatile Workflow flow;
        volatile Workflow.Report report;
        volatile long ended;
        final List<String> log = new ArrayList<>();

        Task(long id, String goal, String client, long started, int maxSteps, long budgetMs) {
            this.id = id; this.goal = goal; this.client = client; this.started = started; this.maxSteps = maxSteps; this.budgetMs = budgetMs;
        }

        /** RUNNING until the workflow reports; then its overall state. */
        public Workflow.State state() { Workflow.Report r = report; return r == null ? Workflow.State.RUNNING : r.state; }
        public float progress() { Workflow f = flow; Workflow.Report r = report; return r != null && r.done() ? 1f : f == null ? 0f : f.progress(); }
        public Workflow.Report report() { return report; }
        public long ended() { return ended; }
        public List<String> log() { synchronized (log) { return new ArrayList<>(log); } }
        public List<Workflow.Record> steps() { Workflow f = flow; return f == null ? Collections.<Workflow.Record>emptyList() : f.checkpoint(); }

        @Override public String toString() {
            return "tarefa #" + id + " · " + goal + " · " + state() + " · " + Math.round(progress() * 100) + " % dos passos";
        }
    }

    private final LongSupplier clock;
    private final LinkedHashMap<Long, Task> tasks = new LinkedHashMap<>();
    private long next = 1;

    private volatile TaskJournal journal;

    public AgentTasks(LongSupplier clock) { this.clock = clock; }

    /** Persists each task's steps as it runs (T47), so a task cut by the process dying is reported at the next start. */
    public void setJournal(TaskJournal j) { journal = j; }

    private volatile java.util.function.BiConsumer<Long, Workflow.State> changes;

    /** Told the id and the state when a task starts and ends (the event bus); the goal is the owner's text and stays here. */
    public void setChanges(java.util.function.BiConsumer<Long, Workflow.State> c) { changes = c; }

    private void changed(long id, Workflow.State s) { java.util.function.BiConsumer<Long, Workflow.State> c = changes; if (c != null) c.accept(id, s); }

    /** Runs a workflow as a task, recording each step change; returns the finished task. */
    public Task run(String goal, String client, Workflow flow, int maxSteps, long budgetMs) {
        Task t;
        synchronized (this) {
            t = new Task(next++, goal, client, clock.getAsLong(), maxSteps, budgetMs);
            tasks.put(t.id, t);
            while (tasks.size() > KEEP) tasks.remove(tasks.keySet().iterator().next());
        }
        final Task task = t;
        task.flow = flow;
        log(task, "início: " + goal);
        changed(task.id, Workflow.State.RUNNING);
        final TaskJournal j = journal;
        long jid = -1;
        if (j != null) try { jid = j.start(goal, client); } catch (RuntimeException e) { jid = -1; }   // the journal never stops a task
        final long journalId = jid;
        flow.listen(r -> {
            log(task, r.description + ": " + r.state + (r.detail == null || r.detail.isEmpty() ? "" : " (" + clip(r.detail) + ")"));
            if (journalId >= 0) try { j.step(journalId, flow.checkpoint()); } catch (RuntimeException ignored) { }
        });
        Workflow.Report rep;
        try { rep = flow.run(); }
        catch (RuntimeException e) { rep = new Workflow.Report(Workflow.State.FAILED, flow.checkpoint(), "falha interna: " + e.getClass().getSimpleName(), clock.getAsLong() - task.started); }
        if (journalId >= 0) try { j.end(journalId, rep.state, rep.steps); } catch (RuntimeException ignored) { }
        task.report = rep;
        task.ended = clock.getAsLong();
        log(task, "fim: " + rep.state + (rep.reason.isEmpty() ? "" : " — " + rep.reason));
        changed(task.id, rep.state);
        return task;
    }

    /** Cancels a running task (takes effect before its next step). False when it is unknown or already over. */
    public boolean cancel(long id) {
        Task t;
        synchronized (this) { t = tasks.get(id); }
        if (t == null || t.report != null || t.flow == null) return false;
        t.flow.cancel();
        log(t, "cancelamento pedido");
        return true;
    }

    /** Cancels every running task (the owner's "Parar"). */
    public int cancelAll() {
        int n = 0;
        for (Task t : list()) if (cancel(t.id)) n++;
        return n;
    }

    public synchronized List<Task> list() {
        List<Task> out = new ArrayList<>(tasks.values());
        Collections.reverse(out);
        return out;
    }

    public synchronized Task get(long id) { return tasks.get(id); }

    private void log(Task t, String line) {
        synchronized (t.log) {
            t.log.add(String.format(Locale.ROOT, "+%d ms %s", clock.getAsLong() - t.started, line));
            while (t.log.size() > LOG_LINES) t.log.remove(0);
        }
    }

    private static String clip(String s) { return s.length() <= 120 ? s : s.substring(0, 119) + "…"; }
}
