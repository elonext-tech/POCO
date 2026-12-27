package tech.elonext.ai.agent;

import tech.elonext.ai.storage.Db;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Task recovery (objective 83, T47): each running task leaves a short row in {@code task_journal} (goal clipped, the
 * steps with their state), updated at every step. If the process dies in the middle, the next start finds the row
 * still RUNNING, marks it INTERRUPTED and tells the owner which steps were done and which were not.
 *
 * <p>Nothing is re-run by itself: a half-done plan may have opened an app or set a timer, and repeating it blindly
 * could do it twice. The owner asks again if they want. Only the last {@link #KEEP} rows are kept, and the table is
 * erased with the rest of the personal data.
 */
public final class TaskJournal {
    public static final int KEEP = 20;

    public static final class Entry {
        public final long id; public final String goal, client, state, steps; public final long started, updated;
        Entry(Db.Row r) {
            id = r.num("id"); goal = r.str("goal"); client = r.str("client"); state = r.str("state"); steps = r.str("steps");
            started = r.num("started"); updated = r.num("updated");
        }
        /** "plano de 3 passos — 1 feito, 2 não feitos: abrir spotify (concluído); timer (não iniciado)" */
        public String describe() { return goal + (steps.isEmpty() ? "" : " — " + steps); }
    }

    private final Db db;
    private final LongSupplier clock;

    public TaskJournal(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    long start(String goal, String client) {
        long now = clock.getAsLong();
        long id = db.insert("INSERT INTO task_journal(goal, client, state, steps, started, updated) VALUES (?,?,?,?,?,?)",
            clip(goal), client, "RUNNING", "", now, now);
        db.update("DELETE FROM task_journal WHERE id <= (SELECT id FROM task_journal ORDER BY id DESC LIMIT 1 OFFSET " + KEEP + ")");
        return id;
    }

    void step(long id, List<Workflow.Record> records) {
        db.update("UPDATE task_journal SET steps = ?, updated = ? WHERE id = ?", steps(records), clock.getAsLong(), id);
    }

    void end(long id, Workflow.State state, List<Workflow.Record> records) {
        db.update("UPDATE task_journal SET state = ?, steps = ?, updated = ? WHERE id = ?", state.name(), steps(records), clock.getAsLong(), id);
    }

    /** Called once at start: rows a dead process left RUNNING become INTERRUPTED and are returned. */
    public List<Entry> recoverInterrupted() {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM task_journal WHERE state = 'RUNNING' ORDER BY id")) out.add(new Entry(r));
        if (!out.isEmpty()) db.update("UPDATE task_journal SET state = 'INTERRUPTED', updated = ? WHERE state = 'RUNNING'", clock.getAsLong());
        return out;
    }

    public List<Entry> recent(int n) {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM task_journal ORDER BY id DESC LIMIT " + Math.max(1, Math.min(n, KEEP)))) out.add(new Entry(r));
        return out;
    }

    static String steps(List<Workflow.Record> records) {
        StringBuilder b = new StringBuilder();
        for (Workflow.Record r : records) {
            if (b.length() > 0) b.append("; ");
            b.append(clip(r.description)).append(" (").append(word(r.state)).append(')');
        }
        return b.length() > 600 ? b.substring(0, 600) : b.toString();
    }

    private static String word(Workflow.State s) {
        switch (s) {
            case COMPLETED: return "feito";
            case REQUESTED: return "pedido enviado";
            case RUNNING: return "em andamento";
            case FAILED: return "falhou";
            case SKIPPED: return "pulado";
            case CANCELLED: return "cancelado";
            case WAITING: return "aguardando confirmação";
            default: return "não feito";
        }
    }

    private static String clip(String s) { return s == null ? "" : s.length() <= 120 ? s : s.substring(0, 120); }
}
