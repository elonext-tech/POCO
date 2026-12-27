package tech.elonext.ai.core;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The owner's conversations (0.6.0): the list the Conversa screen shows, reopening, renaming, searching, exporting
 * and deleting. Turns are written by {@link Intelligence} into the conversation the owner has open; without one,
 * into the conversation of the day (the behavior of earlier versions, kept for episodic memory). Only the owner's
 * conversations ({@code client = 'app'}) are listed; Neural Bridge clients never appear here.
 * <p>Retention: {@link Intelligence#HISTORY_DAYS} days, except conversations the owner renamed or pinned
 * ({@code keep = 1}), which stay until deleted.</p>
 */
public final class Conversations {
    public static final class Summary {
        public final long id; public final String title; public final long created, updated; public final int messages; public final boolean kept;
        Summary(long id, String title, long created, long updated, int messages, boolean kept) {
            this.id = id; this.title = title; this.created = created; this.updated = updated; this.messages = messages; this.kept = kept;
        }
    }

    public static final class Message {
        public final long id; public final String role, text, route, sources; public final long created;
        Message(long id, String role, String text, String route, String sources, long created) {
            this.id = id; this.role = role; this.text = text; this.route = route; this.sources = sources; this.created = created;
        }
        public boolean user() { return "user".equals(role); }
    }

    /** Longest stored assistant answer; the user's text is capped lower because it is redacted and quoted back. */
    public static final int MAX_ANSWER = 16_000, MAX_USER = 4_000;

    private final Db db;
    private final LongSupplier clock;
    private final Supplier<ZoneId> zone;
    private volatile long current;   // 0 = the conversation of the day

    Conversations(Db db, LongSupplier clock, Supplier<ZoneId> zone) { this.db = db; this.clock = clock; this.zone = zone; }

    /** The open conversation (0 when none was chosen: the next turn goes to the conversation of the day). */
    public long current() {
        long c = current;
        if (c != 0 && db.count("SELECT COUNT(*) FROM conversations WHERE id = ? AND client = 'app'", c) == 0) current = c = 0;
        return c;
    }

    /** Opens an existing conversation; the next turns are added to it. */
    public void open(long id) {
        if (db.count("SELECT COUNT(*) FROM conversations WHERE id = ? AND client = 'app'", id) == 0) throw new IllegalArgumentException("conversa não encontrada");
        current = id;
    }

    /** Starts an empty conversation and opens it. */
    public long start() {
        long at = clock.getAsLong();
        long id = db.insert("INSERT INTO conversations(title, client, created, updated) VALUES (?,?,?,?)", "Nova conversa · " + day(at), "app", at, at);
        current = id;
        return id;
    }

    /** The conversation a turn at {@code at} belongs to (creating the one of the day when needed). */
    long forTurn(long at) {
        long c = current();
        if (c != 0) return c;
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(at), zone.get());
        long dayStart = z.toLocalDate().atStartOfDay(zone.get()).toInstant().toEpochMilli();
        Db.Row r = db.first("SELECT id FROM conversations WHERE client = 'app' AND created >= ? AND created < ? AND keep = 0 ORDER BY id LIMIT 1", dayStart, dayStart + 86_400_000L);
        return r != null ? r.num("id") : db.insert("INSERT INTO conversations(title, client, created, updated) VALUES (?,?,?,?)", day(at), "app", at, at);
    }

    /** Most recent first. */
    public List<Summary> list(int limit) {
        List<Summary> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT c.id, c.title, c.created, c.updated, c.keep, (SELECT COUNT(*) FROM messages m WHERE m.conversation = c.id) AS n "
                + "FROM conversations c WHERE c.client = 'app' ORDER BY c.updated DESC, c.id DESC LIMIT ?", Math.max(1, limit)))
            out.add(new Summary(r.num("id"), r.str("title"), r.num("created"), r.num("updated"), (int) r.num("n"), r.num("keep") == 1));
        return out;
    }

    /** Conversations whose title or any message contains the words (accents and case ignored by the caller's fold). */
    public List<Summary> search(String query, int limit) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return list(limit);
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Summary> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT c.id, c.title, c.created, c.updated, c.keep, (SELECT COUNT(*) FROM messages m WHERE m.conversation = c.id) AS n "
                + "FROM conversations c WHERE c.client = 'app' AND (c.title LIKE ? ESCAPE '\\' OR EXISTS (SELECT 1 FROM messages m WHERE m.conversation = c.id AND m.text LIKE ? ESCAPE '\\')) "
                + "ORDER BY c.updated DESC LIMIT ?", like, like, Math.max(1, limit)))
            out.add(new Summary(r.num("id"), r.str("title"), r.num("created"), r.num("updated"), (int) r.num("n"), r.num("keep") == 1));
        return out;
    }

    /** Messages of a conversation, oldest first (the last {@code limit} ones). */
    public List<Message> messages(long conversation, int limit) {
        List<Message> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM (SELECT id, role, text, route, sources, created FROM messages WHERE conversation = ? ORDER BY id DESC LIMIT ?) ORDER BY id",
                conversation, Math.max(1, limit)))
            out.add(new Message(r.num("id"), r.str("role"), r.str("text"), r.str("route"), r.str("sources"), r.num("created")));
        return out;
    }

    /** The conversation to show when the screen opens: the open one, else the most recent. 0 when there is none. */
    public long latest() {
        long c = current();
        if (c != 0) return c;
        Db.Row r = db.first("SELECT id FROM conversations WHERE client = 'app' ORDER BY updated DESC, id DESC LIMIT 1");
        return r == null ? 0 : r.num("id");
    }

    /** Renames and keeps the conversation (a named conversation is not removed by the 30-day retention). */
    public void rename(long id, String title) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("o nome não pode ficar vazio");
        if (db.update("UPDATE conversations SET title = ?, keep = 1 WHERE id = ? AND client = 'app'", Text.clip(t, 120), id) == 0)
            throw new IllegalArgumentException("conversa não encontrada");
    }

    /** Deletes one conversation and its messages; returns the messages removed. */
    public int delete(long id) {
        int n = db.update("DELETE FROM messages WHERE conversation = ? AND conversation IN (SELECT id FROM conversations WHERE client = 'app')", id);
        db.update("DELETE FROM conversations WHERE id = ? AND client = 'app'", id);
        if (current == id) current = 0;
        return n;
    }

    /** Plain Markdown export of one conversation (the owner saves it through the system file picker). */
    public String export(long id) {
        Db.Row c = db.first("SELECT title, created FROM conversations WHERE id = ? AND client = 'app'", id);
        if (c == null) throw new IllegalArgumentException("conversa não encontrada");
        StringBuilder b = new StringBuilder("# ").append(c.str("title")).append("\n\n");
        for (Message m : messages(id, 100_000)) {
            b.append("**").append(m.user() ? "Você" : "ELONEXT").append("** (").append(time(m.created)).append(")\n\n").append(m.text).append("\n\n");
            if (m.sources != null && !m.sources.isEmpty()) b.append("_Fontes: ").append(m.sources).append("_\n\n");
        }
        return b.toString();
    }

    void append(long conversation, String user, String assistant, String route, String sources, long at) {
        db.insert("INSERT INTO messages(conversation, role, text, created) VALUES (?,?,?,?)", conversation, "user", Text.clip(user, MAX_USER), at);
        db.insert("INSERT INTO messages(conversation, role, text, route, sources, created) VALUES (?,?,?,?,?,?)", conversation, "assistant", Text.clip(assistant, MAX_ANSWER), route, sources, at);
        db.update("UPDATE conversations SET updated = ? WHERE id = ?", at, conversation);
    }

    /** Removes the owner's conversations not touched for {@code days} days, except the kept ones. */
    void expire(long now, int days) {
        long cutoff = now - days * 86_400_000L;
        db.update("DELETE FROM messages WHERE conversation IN (SELECT id FROM conversations WHERE client = 'app' AND keep = 0 AND updated < ?)", cutoff);
        db.update("DELETE FROM conversations WHERE client = 'app' AND keep = 0 AND updated < ?", cutoff);
    }

    void forgetCurrent() { current = 0; }

    private String day(long at) {
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(at), zone.get());
        return String.format(Locale.ROOT, "%02d/%02d/%d", z.getDayOfMonth(), z.getMonthValue(), z.getYear());
    }

    private String time(long at) {
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(at), zone.get());
        return String.format(Locale.ROOT, "%02d/%02d/%d %02d:%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear(), z.getHour(), z.getMinute());
    }
}
