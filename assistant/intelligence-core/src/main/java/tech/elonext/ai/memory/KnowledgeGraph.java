package tech.elonext.ai.memory;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Local knowledge graph on SQLite (MASTER §16): typed entities with aliases (entity resolution) and
 * time-scoped relations. Changing a functional relation closes the old edge (until = now) instead of
 * deleting it, so history is kept and the current state is unambiguous.
 */
public final class KnowledgeGraph {
    private final Db db;
    private final LongSupplier clock;

    public KnowledgeGraph(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    /** Resolves a mention to an entity id: exact folded name, then alias, then close spelling (≤1 edit for names ≥5 chars). Creates it if absent. */
    public long resolve(String kind, String mention) {
        String f = Text.fold(mention);
        Db.Row r = db.first("SELECT id FROM entities WHERE kind = ? AND folded = ?", kind, f);
        if (r != null) return r.num("id");
        r = db.first("SELECT a.entity FROM entity_aliases a JOIN entities e ON e.id = a.entity WHERE a.alias = ? AND e.kind = ?", f, kind);
        if (r != null) return r.num(0);
        if (f.length() >= 5) {
            for (Db.Row c : db.query("SELECT id, folded FROM entities WHERE kind = ?", kind))
                if (Text.distance(f, c.str("folded"), 1) <= 1) return c.num("id");
        }
        return db.insert("INSERT INTO entities(kind, name, folded, created) VALUES (?,?,?,?)", kind, mention.trim(), f, clock.getAsLong());
    }

    /** The entity with exactly this name and kind, created if absent: a copy never merges two people with similar names. */
    public long exact(String kind, String name) {
        Long id = find(kind, name);
        return id != null ? id : db.insert("INSERT INTO entities(kind, name, folded, created) VALUES (?,?,?,?)", kind, name.trim(), Text.fold(name), clock.getAsLong());
    }

    public Long find(String kind, String mention) {
        String f = Text.fold(mention);
        Db.Row r = db.first("SELECT id FROM entities WHERE kind = ? AND folded = ?", kind, f);
        if (r == null) r = db.first("SELECT a.entity AS id FROM entity_aliases a JOIN entities e ON e.id = a.entity WHERE a.alias = ? AND e.kind = ?", f, kind);
        return r == null ? null : r.num("id");
    }

    /** Names of this kind that are part of something still valid. */
    public java.util.List<String> names(String kind) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Db.Row r : db.query("SELECT DISTINCT e.name AS n FROM entities e JOIN relations r ON (r.subject = e.id OR r.object = e.id) WHERE e.kind = ? AND r.until IS NULL ORDER BY e.id DESC LIMIT 200", kind)) out.add(r.str("n"));
        return out;
    }

    public void alias(long entity, String alias) {
        db.exec("INSERT OR IGNORE INTO entity_aliases(alias, entity) VALUES (?,?)", Text.fold(alias), entity);
    }

    /** Adds subject–predicate→object. With functional=true the previous current object is closed first. */
    public long relate(long subject, String predicate, long object, boolean functional, String source, double confidence) {
        return db.transaction(() -> {
            long now = clock.getAsLong();
            Db.Row same = db.first("SELECT id FROM relations WHERE subject = ? AND predicate = ? AND object = ? AND until IS NULL", subject, predicate, object);
            if (same != null) return same.num("id");
            if (functional) db.update("UPDATE relations SET until = ? WHERE subject = ? AND predicate = ? AND until IS NULL", now, subject, predicate);
            return db.insert("INSERT INTO relations(subject, predicate, object, since, source, confidence) VALUES (?,?,?,?,?,?)", subject, predicate, object, now, source, confidence);
        });
    }

    public static final class Edge {
        public final String subject, predicate, object; public final long since; public final Long until;
        Edge(String s, String p, String o, long since, Long until) { subject = s; predicate = p; object = o; this.since = since; this.until = until; }
        @Override public String toString() { return subject + " —" + predicate + "→ " + object + (until == null ? "" : " (até " + until + ")"); }
    }

    public List<Edge> current(long subject) { return edges(subject, false); }

    /** Every relation still valid, newest first (for the projects and relationships screen, T31, which lists the owner's projects apart). */
    public List<Edge> allCurrent(int limit) {
        List<Edge> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT s.name AS s, r.predicate AS p, o.name AS o, r.since AS since FROM relations r JOIN entities s ON s.id = r.subject JOIN entities o ON o.id = r.object WHERE r.until IS NULL AND NOT (s.folded = 'proprietario' AND o.kind = 'project') ORDER BY r.since DESC, r.id DESC LIMIT ?", limit))
            out.add(new Edge(r.str("s"), r.str("p"), r.str("o"), r.num("since"), null));
        return out;
    }
    public List<Edge> history(long subject) { return edges(subject, true); }

    private List<Edge> edges(long subject, boolean all) {
        List<Edge> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT s.name AS s, r.predicate AS p, o.name AS o, r.since AS since, r.until AS until FROM relations r JOIN entities s ON s.id = r.subject JOIN entities o ON o.id = r.object WHERE r.subject = ?" + (all ? "" : " AND r.until IS NULL") + " ORDER BY r.since", subject)) {
            Object u = r.get("until");
            out.add(new Edge(r.str("s"), r.str("p"), r.str("o"), r.num("since"), u == null ? null : ((Number) u).longValue()));
        }
        return out;
    }

    public long entityCount() { return db.count("SELECT COUNT(*) FROM entities"); }
}
