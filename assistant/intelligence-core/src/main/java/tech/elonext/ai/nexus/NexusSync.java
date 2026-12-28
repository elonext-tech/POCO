package tech.elonext.ai.nexus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.memory.Fact;
import tech.elonext.ai.memory.FactExtractor;
import tech.elonext.ai.memory.Layer;
import tech.elonext.ai.memory.Memory;
import tech.elonext.ai.security.InjectionGuard;
import tech.elonext.ai.security.Redactor;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import tech.elonext.nexus.NexusClient;

/**
 * Keeps in step with the owner's account what the owner allowed, kind by kind: notes, reminders and what was taught.
 * Conversations, documents, routines and voice are never sent, nor any item that carries a password, a document, a
 * phone number or an e-mail. What arrives is data: it can become a note, a reminder or a memory, never an action.
 * <p>It first receives, then sends. The same content already here is joined to the item that arrives instead of being
 * written twice, and when both sides changed the account's version stays and the phone's becomes a new item.</p>
 */
public final class NexusSync {
    public enum Kind { NOTES, AGENDA, MEMORIES }

    /** {@code NexusClient::sync}, or a simulated central in the tests. */
    public interface Remote { Map<String, Object> sync(long since, List<Map<String, Object>> changes) throws IOException; }

    public static final class Report {
        public int sent, received, conflicts, refused, held;
        /** Something with a time changed: the alarms must be set again. */
        public boolean agenda;
        public boolean nothing() { return sent + received + conflicts + refused == 0; }
    }

    private static final String NOTE = "note", TASK = "task", EVENT = "event", FACT = "preference";
    private static final String SINCE = "nexus.since", KINDS = "nexus.kinds", FREE = "anotações";
    private static final int BATCH = 100, PAGES = 60, MAX_TEXT = 2000;
    /** An item of the account that has no place on this phone (a past appointment, text refused): remembered, not repeated. */
    private static final long NOWHERE = 0;

    private final Intelligence ai;
    private final Db db;
    public NexusSync(Intelligence ai) { this.ai = ai; db = ai.db; }

    private static final class Link {
        final String collection, id, hash; final long row, rev;
        Link(Db.Row r) { collection = r.str("collection"); id = r.str("id"); hash = r.str("hash"); row = r.num("local"); rev = r.num("rev"); }
    }
    private static final class Here {
        final String collection; final long row, changed; final Map<String, Object> data;
        /** Carries something that must not leave the phone. */
        final boolean held;
        Here(String c, long row, long changed, Map<String, Object> data) {
            collection = c; this.row = row; this.changed = changed; this.data = data;
            boolean secret = false;
            for (Object v : data.values()) if (v instanceof String) secret |= FactExtractor.looksSecret((String) v) || Redactor.redact((String) v).contains("[removido]");
            held = secret;
        }
        String hash() { return NexusSync.hash(data); }
    }

    /** Another account, or none: nothing of the previous one is known any more. What is on the phone stays. */
    public void forget() {
        db.transaction(() -> { db.exec("DELETE FROM nexus_items"); db.exec("DELETE FROM settings WHERE key IN (?, ?)", SINCE, KINDS); return null; });
    }

    /** One round. {@code stop} ends it between two requests; what was already agreed stays agreed. */
    public Report run(Remote remote, Set<Kind> kinds, java.util.function.BooleanSupplier stop) throws IOException {
        Report r = new Report();
        if (kinds.isEmpty()) return r;
        begin(kinds);
        for (int page = 0; page < PAGES; page++) {
            if (stop.getAsBoolean()) return r;
            Map<String, Object> m = remote.sync(since(), Collections.<Map<String, Object>>emptyList());
            take(m, kinds, r);
            if (!Boolean.TRUE.equals(m.get("more"))) break;
        }
        for (int page = 0; page < PAGES; page++) {
            if (stop.getAsBoolean()) return r;
            Map<String, String> sent = new LinkedHashMap<>();
            List<Map<String, Object>> changes = changes(kinds, sent, r);
            if (changes.isEmpty()) break;
            Map<String, Object> m = remote.sync(since(), changes);
            db.transaction(() -> { answer(m, kinds, sent, r); return null; });
        }
        return r;
    }

    // ------------------------------------------------------------------ what is kept about the account

    private long since() { Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", SINCE); return r == null ? 0 : Long.parseLong(r.str("value")); }
    private void put(String key, String value) { db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", key, value, ai.now()); }

    /** A kind allowed only now has items that already passed: the account is read again from the start. */
    private void begin(Set<Kind> kinds) {
        Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", KINDS);
        Set<String> before = new HashSet<>(Arrays.asList((r == null ? "" : r.str("value")).split(","))), now = new TreeSet<>();
        for (Kind k : kinds) now.add(k.name());
        if (!before.containsAll(now)) put(SINCE, "0");
        put(KINDS, String.join(",", now));
    }

    private Link link(String collection, String id) {
        Db.Row r = db.first("SELECT * FROM nexus_items WHERE collection = ? AND id = ?", collection, id);
        return r == null ? null : new Link(r);
    }
    private void keep(String collection, String id, long row, long rev, String hash) {
        db.exec("INSERT OR REPLACE INTO nexus_items(collection, id, local, rev, hash) VALUES (?,?,?,?,?)", collection, id, row, rev, hash);
    }
    private void drop(String collection, String id) { db.exec("DELETE FROM nexus_items WHERE collection = ? AND id = ?", collection, id); }

    // ------------------------------------------------------------------ what is on the phone

    private static Kind kind(String collection) { return NOTE.equals(collection) ? Kind.NOTES : TASK.equals(collection) || EVENT.equals(collection) ? Kind.AGENDA : FACT.equals(collection) ? Kind.MEMORIES : null; }

    private List<Here> here(Kind k) {
        List<Here> out = new ArrayList<>();
        if (k == Kind.NOTES) for (Db.Row r : db.query("SELECT id, list, text, created FROM notes ORDER BY id")) out.add(note(r));
        if (k == Kind.AGENDA) for (Db.Row r : db.query("SELECT id, title, due, status, created FROM tasks WHERE status IN ('pending','done') ORDER BY id")) out.add(task(r));
        if (k == Kind.MEMORIES) for (Db.Row r : db.query("SELECT id FROM memories WHERE deleted = 0 AND sensitivity = 0 AND valid_until IS NULL AND layer <> ? ORDER BY id", Layer.EPISODIC.ordinal())) out.add(fact(ai.memory.get(r.num("id"))));
        return out;
    }
    private Here find(String collection, long row) {
        if (row == NOWHERE) return null;
        for (Here h : here(kind(collection))) if (h.row == row && h.collection.equals(collection)) return h;
        return null;
    }
    private static Here note(Db.Row r) {
        Map<String, Object> d = new TreeMap<>(); d.put("text", r.str("text"));
        if (!FREE.equals(r.str("list"))) d.put("list", r.str("list"));
        return new Here(NOTE, r.num("id"), r.num("created"), d);
    }
    private static Here task(Db.Row r) {
        Map<String, Object> d = new TreeMap<>(); d.put("text", r.str("title"));
        boolean done = "done".equals(r.str("status")), timed = r.get("due") != null;
        if (timed) d.put("at", r.num("due"));
        if (done || !timed) d.put("done", done);
        return new Here(timed ? EVENT : TASK, r.num("id"), r.num("created"), d);
    }
    private static Here fact(Memory m) {
        Map<String, Object> d = new TreeMap<>(); d.put("text", m.text == null ? m.value : m.text);
        if (m.entity != null) d.put("entity", m.entity);
        if (m.attribute != null) d.put("attribute", m.attribute);
        if (!m.value.equals(d.get("text"))) d.put("value", m.value);
        return new Here(FACT, m.id, m.updated, d);
    }

    /** Equal for equal content, whatever the order of the fields. */
    static String hash(Map<String, Object> data) {
        Map<String, Object> d = new TreeMap<>();
        for (Map.Entry<String, Object> e : data.entrySet()) d.put(e.getKey(), e.getValue() instanceof Double && (Double) e.getValue() == Math.rint((Double) e.getValue()) ? (Object) ((Double) e.getValue()).longValue() : e.getValue());
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(Json.write(d).getBytes(StandardCharsets.UTF_8))) b.append(String.format("%02x", x));
            return b.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    // ------------------------------------------------------------------ receiving

    private void take(Map<String, Object> m, Set<Kind> kinds, Report r) {
        db.transaction(() -> {
            for (Map<String, Object> i : items(m, "items")) apply(i, kinds, r);
            if (m.get("rev") instanceof Number) put(SINCE, Long.toString(Math.max(since(), ((Number) m.get("rev")).longValue())));
            return null;
        });
    }

    @SuppressWarnings("unchecked") private static List<Map<String, Object>> items(Map<String, Object> m, String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (m.get(key) instanceof List) for (Object o : (List<?>) m.get(key)) if (o instanceof Map) out.add((Map<String, Object>) o);
        return out;
    }

    private void apply(Map<String, Object> i, Set<Kind> kinds, Report r) {
        String c = text(i.get("collection")), id = text(i.get("id"));
        Kind k = kind(c);
        if (k == null || !kinds.contains(k) || !id.matches("[\\w-]{1,64}") || !(i.get("rev") instanceof Number)) return;
        long rev = ((Number) i.get("rev")).longValue();
        Link l = link(c, id);
        if (l != null && l.rev >= rev) return;
        Here now = l == null ? null : find(c, l.row);
        if (Boolean.TRUE.equals(i.get("deleted"))) {
            if (l == null) return;
            drop(c, id);
            // Changed here after the last round: the phone's version stays and goes back as a new item.
            if (now == null || !now.hash().equals(l.hash) || db.count("SELECT COUNT(*) FROM nexus_items WHERE collection = ? AND local = ?", c, l.row) > 0) return;
            remove(now); r.received++; r.agenda |= k == Kind.AGENDA;
            return;
        }
        @SuppressWarnings("unchecked") Map<String, Object> d = i.get("data") instanceof Map ? (Map<String, Object>) i.get("data") : Collections.<String, Object>emptyMap();
        String h = hash(d);
        if (l != null && l.hash.equals(h)) { keep(c, id, l.row, rev, h); return; }   // what this phone itself sent
        String t = text(d.get("text")).trim();
        if (t.isEmpty() || t.length() > MAX_TEXT || InjectionGuard.suspicious(t) || FactExtractor.looksSecret(t)) { keep(c, id, l == null ? NOWHERE : l.row, rev, l == null ? h : l.hash); r.refused++; return; }
        long at = i.get("updated_at") instanceof Number ? ((Number) i.get("updated_at")).longValue() * 1000 : 0;
        long row = NOTE.equals(c) ? takeNote(now, l, d, t, r) : FACT.equals(c) ? takeFact(now, d, t, at) : takeTask(now, l, c, d, t, r);
        Here after = find(c, row);
        if (row != NOWHERE && after == null) after = now;   // the phone kept another shape of it: joined, and not sent back until it changes
        keep(c, id, row, rev, after == null || row == NOWHERE ? h : same(c, after, d, at) ? after.hash() : h);
        if (row != NOWHERE) { r.received++; r.agenda |= k == Kind.AGENDA; }
    }

    /** False only for a fact whose newer value on the phone won: it is sent as a change of the item that arrived. */
    private static boolean same(String c, Here after, Map<String, Object> d, long at) {
        return !FACT.equals(c) || Text.fold(text(after.data.get("text"))).equals(Text.fold(text(d.get("text")).trim())) || after.changed <= at;
    }

    private static String text(Object o) { return o instanceof String ? (String) o : ""; }
    private static boolean changedHere(Here now, Link l, Map<String, Object> d) { return now != null && !now.hash().equals(l.hash) && !now.hash().equals(hash(d)); }

    private long takeNote(Here now, Link l, Map<String, Object> d, String t, Report r) {
        String list = Text.clip(text(d.get("list")).trim(), 30);
        if (list.isEmpty()) list = FREE;
        if (changedHere(now, l, d)) { db.insert("INSERT INTO notes(list, text, created) SELECT list, text, created FROM notes WHERE id = ?", now.row); r.conflicts++; }
        if (now != null) { db.update("UPDATE notes SET list = ?, text = ? WHERE id = ?", list, t, now.row); return now.row; }
        Db.Row same = db.first("SELECT id FROM notes WHERE list = ? AND text = ?", list, t);
        return same != null ? same.num("id") : db.insert("INSERT INTO notes(list, text, created) VALUES (?,?,?)", list, t, ai.now());
    }

    private long takeTask(Here now, Link l, String c, Map<String, Object> d, String t, Report r) {
        Long due = EVENT.equals(c) && d.get("at") instanceof Number ? (Long) ((Number) d.get("at")).longValue() : null;
        if (EVENT.equals(c) && due == null) return now == null ? NOWHERE : now.row;
        String status = Boolean.TRUE.equals(d.get("done")) ? "done" : "pending";
        if (changedHere(now, l, d)) { db.insert("INSERT INTO tasks(title, due, status, created, source) SELECT title, due, status, created, source FROM tasks WHERE id = ?", now.row); r.conflicts++; }
        if (now != null) { db.update("UPDATE tasks SET title = ?, due = ?, status = ? WHERE id = ?", t, due, status, now.row); return now.row; }
        Db.Row same = due == null ? db.first("SELECT id FROM tasks WHERE title = ? AND due IS NULL AND status = 'pending'", t) : db.first("SELECT id FROM tasks WHERE title = ? AND due = ? AND status IN ('pending','done')", t, due);
        if (same != null) { if ("done".equals(status)) db.update("UPDATE tasks SET status = 'done' WHERE id = ?", same.num("id")); return same.num("id"); }
        if ("done".equals(status) || due != null && due < ai.now()) return NOWHERE;   // over: ringing now would be noise
        return db.insert("INSERT INTO tasks(title, due, status, created, source) VALUES (?,?,'pending',?,'nexus')", t, due, ai.now());
    }

    private long takeFact(Here now, Map<String, Object> d, String t, long at) {
        String entity = d.get("entity") instanceof String ? Text.clip(text(d.get("entity")), 80) : null, attribute = d.get("attribute") instanceof String ? Text.clip(text(d.get("attribute")), 80) : null;
        String value = d.get("value") instanceof String ? text(d.get("value")) : t;
        if (InjectionGuard.suspicious(value) || FactExtractor.looksSecret(value)) return now == null ? NOWHERE : now.row;
        Fact f = new Fact(Layer.SEMANTIC, entity, attribute, value, t, 0, 0.8);
        if (now != null) {
            if (f.key() != null && !Text.fold(text(now.data.containsKey("value") ? now.data.get("value") : now.data.get("text"))).equals(Text.fold(value))) return ai.memory.remember(f, "nexus").memory.id;
            ai.memory.edit(now.row, t);
            return now.row;
        }
        Memory old = f.key() == null ? null : ai.memory.lookup(entity, attribute);
        if (old != null && old.updated > at) return old.id;   // the phone's word is the newer one
        return ai.memory.remember(f, "nexus").memory.id;
    }

    private void remove(Here h) {
        if (NOTE.equals(h.collection)) db.update("DELETE FROM notes WHERE id = ?", h.row);
        else if (FACT.equals(h.collection)) ai.memory.forget(h.row);
        else db.update("UPDATE tasks SET status = 'cancelled' WHERE id = ?", h.row);
    }

    // ------------------------------------------------------------------ sending

    /** Up to one batch of what changed here since the last round; {@code sent} says with which content, "" for an erased item. */
    private List<Map<String, Object>> changes(Set<Kind> kinds, Map<String, String> sent, Report r) {
        return db.transaction(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            r.held = 0;
            for (Kind k : kinds) {
                Map<String, Here> now = new LinkedHashMap<>();
                for (Here h : here(k)) now.put(h.collection + "/" + h.row, h);
                Set<String> known = new HashSet<>();
                for (Db.Row x : db.query("SELECT * FROM nexus_items ORDER BY rowid")) {
                    Link l = new Link(x);
                    if (kind(l.collection) != k || l.row == NOWHERE) continue;
                    Here h = now.get(l.collection + "/" + l.row);
                    if (h != null) known.add(l.collection + "/" + l.row);
                    if (out.size() >= BATCH) continue;
                    if (h == null) {
                        if (k == Kind.MEMORIES && ai.memory.get(l.row) != null) continue;   // now sensitive or with an end: it only stops being updated
                        out.add(NexusClient.change(l.collection, l.id, l.rev, null)); sent.put(l.collection + "/" + l.id, "");
                    } else if (!h.held && !h.hash().equals(l.hash)) { out.add(NexusClient.change(l.collection, l.id, l.rev, h.data)); sent.put(l.collection + "/" + l.id, h.hash()); }
                }
                for (Here h : now.values()) {
                    if (h.held) { r.held++; continue; }
                    if (out.size() >= BATCH || known.contains(h.collection + "/" + h.row) || Boolean.TRUE.equals(h.data.get("done"))) continue;
                    String id = UUID.randomUUID().toString();
                    keep(h.collection, id, h.row, 0, "");   // before it leaves: an answer lost on the way does not make a second item
                    out.add(NexusClient.change(h.collection, id, 0, h.data)); sent.put(h.collection + "/" + id, h.hash());
                }
            }
            return out;
        });
    }

    private void answer(Map<String, Object> m, Set<Kind> kinds, Map<String, String> sent, Report r) {
        Set<String> rejected = new HashSet<>(), lost = new HashSet<>();
        for (Map<String, Object> i : items(m, "rejected")) rejected.add(text(i.get("id")));
        List<Map<String, Object>> conflicts = items(m, "conflicts");
        for (Map<String, Object> i : conflicts) lost.add(text(i.get("collection")) + "/" + text(i.get("id")));
        for (Map.Entry<String, String> e : sent.entrySet()) {
            String c = e.getKey().substring(0, e.getKey().indexOf('/')), id = e.getKey().substring(c.length() + 1);
            Link l = link(c, id);
            if (l == null || lost.contains(e.getKey())) continue;
            if (rejected.contains(id)) r.refused++; else r.sent++;
            if (e.getValue().isEmpty()) drop(c, id); else keep(c, id, l.row, l.rev, e.getValue());
        }
        for (Map<String, Object> i : conflicts) apply(i, kinds, r);
        for (Map<String, Object> i : items(m, "items")) apply(i, kinds, r);
        if (m.get("rev") instanceof Number) put(SINCE, Long.toString(Math.max(since(), ((Number) m.get("rev")).longValue())));
    }
}
