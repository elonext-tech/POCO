package tech.elonext.ai.agent;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.function.LongSupplier;

/** Prospective memory (L6): commitments and reminders with due time. The Android layer schedules the notification. */
public final class Reminders {
    private final Db db;
    private final LongSupplier clock;

    public Reminders(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    public static final class Item {
        public final long id; public final String title; public final Long due; public final String status; public final long created;
        Item(long id, String t, Long d, String s, long created) { this.id = id; title = t; due = d; status = s; this.created = created; }
    }

    /** The one still waiting with these words and this time, or null. */
    public Item same(String title, Long due) {
        String t = Text.fold(title);
        for (Item i : pending()) if (Objects.equals(i.due, due) && Text.fold(i.title).equals(t)) return i;
        return null;
    }

    /** Asked twice, it is one: the same words for the same time give the reminder that already waits. */
    public long create(String title, Long due, String source) {
        Item there = same(title, due);
        if (there != null) return there.id;
        return db.insert("INSERT INTO tasks(title, due, status, created, source) VALUES (?,?,?,?,?)", title, due, "pending", clock.getAsLong(), source);
    }

    public boolean complete(long id) { return db.update("UPDATE tasks SET status = 'done' WHERE id = ? AND status = 'pending'", id) > 0; }
    /** Undoes a completion touched by mistake. */
    public boolean reopen(long id) { return db.update("UPDATE tasks SET status = 'pending' WHERE id = ? AND status = 'done'", id) > 0; }
    public boolean edit(long id, String title, Long due) {
        if (title == null || title.trim().isEmpty()) return false;
        return db.update("UPDATE tasks SET title = ?, due = ? WHERE id = ? AND status = 'pending'", title.trim(), due, id) > 0;
    }
    public boolean cancel(long id) { return db.update("UPDATE tasks SET status = 'cancelled' WHERE id = ? AND status = 'pending'", id) > 0; }

    public List<Item> pending() { return query("SELECT * FROM tasks WHERE status = 'pending' ORDER BY due IS NULL, due, id"); }

    /** The most recently created of the finished ones. */
    public List<Item> done(int limit) { return query("SELECT * FROM tasks WHERE status = 'done' ORDER BY id DESC LIMIT ?", limit); }

    /** Pending items due up to now (to notify). */
    public List<Item> due() { return query("SELECT * FROM tasks WHERE status = 'pending' AND due IS NOT NULL AND due <= ? ORDER BY due", clock.getAsLong()); }

    public Item get(long id) { List<Item> l = query("SELECT * FROM tasks WHERE id = ?", id); return l.isEmpty() ? null : l.get(0); }

    private List<Item> query(String sql, Object... args) {
        List<Item> out = new ArrayList<>();
        for (Db.Row r : db.query(sql, args)) {
            Object d = r.get("due");
            out.add(new Item(r.num("id"), r.str("title"), d == null ? null : ((Number) d).longValue(), r.str("status"), r.num("created")));
        }
        return out;
    }
}
