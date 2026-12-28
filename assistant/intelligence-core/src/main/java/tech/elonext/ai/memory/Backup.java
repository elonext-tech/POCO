package tech.elonext.ai.memory;

import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import java.util.*;

/**
 * One portable copy of what the owner taught: memories, vocabulary, corrections, procedures and routines, pending
 * reminders, relations and knowledge acquired with its source. The caller encrypts it ({@code SealedBox}, or the
 * Keystore for the local copy).
 * <p>Restoring only adds: a fact this device already knows, even with another value, stays as it is. Conversations,
 * documents and models are not in the copy. Authorized apps, plugins, settings and the audit are never exported nor
 * read from a file, so a copy cannot give access to anyone; restored procedures and routines go through the same
 * checks as before each time they run.</p>
 */
public final class Backup {
    public static final String FORMAT = "elonext-backup";

    /** Columns copied as they are, and the ones that say "it is already here". */
    private enum Table {
        LEXICON("lexicon", "form meaning kind cues evidence state source created updated", "form meaning kind", "1 = 1"),
        SKILLS("learned_skills", "kind key payload status source created confidence uses", "kind key", "status IN ('active','paused')"),
        TASKS("tasks", "title due status created source", "title due", "status = 'pending'"),
        NOTES("notes", "list text created", "list text", "1 = 1"),
        KNOWLEDGE("acquired_knowledge", "concept terms summary source source_kind source_date acquired checked evidence confidence related hits state", "concept source_kind", "state = 'active'");
        final String name, where; final String[] columns, key;
        Table(String name, String columns, String key, String where) { this.name = name; this.columns = columns.split(" "); this.key = key.split(" "); this.where = where; }
    }

    private static final Set<String> SKILL_KINDS = new HashSet<>(Arrays.asList(
        tech.elonext.ai.learning.LearningEngine.VOCABULARY, tech.elonext.ai.learning.LearningEngine.INTENT, tech.elonext.ai.learning.LearningEngine.ROUTINE,
        tech.elonext.ai.agent.Procedures.KIND, tech.elonext.ai.agent.Routines.KIND));

    public static final class Result {
        public final int added, kept;
        Result(int added, int kept) { this.added = added; this.kept = kept; }
    }

    private final Intelligence ai;

    public Backup(Intelligence ai) { this.ai = ai; }

    public String exportJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT); root.put("version", 3);
        root.put("items", ai.memory.exportItems());
        for (Table t : Table.values()) {
            List<Object> rows = new ArrayList<>();
            for (Db.Row r : ai.db.query("SELECT " + String.join(", ", t.columns) + " FROM " + t.name + " WHERE " + t.where + " ORDER BY id")) {
                if (t == Table.SKILLS && !SKILL_KINDS.contains(r.str("kind"))) continue;
                Map<String, Object> o = new LinkedHashMap<>();
                for (String c : t.columns) if (r.get(c) != null) o.put(c, r.get(c));
                rows.add(o);
            }
            root.put(t.name, rows);
        }
        List<Object> relations = new ArrayList<>();
        for (Db.Row r : ai.db.query("SELECT s.kind AS sk, s.name AS s, r.predicate AS p, o.kind AS ok, o.name AS o, r.source AS src, r.confidence AS c, r.since, r.until "
            + "FROM relations r JOIN entities s ON s.id = r.subject JOIN entities o ON o.id = r.object ORDER BY r.id")) {
            Map<String, Object> o = new LinkedHashMap<>();
            for (String c : new String[] {"sk", "s", "p", "ok", "o", "src", "c", "since", "until"}) if (r.get(c) != null) o.put(c, r.get(c));
            relations.add(o);
        }
        root.put("relations", relations);
        return Json.write(root);
    }

    /** All or nothing: a damaged copy changes nothing. Also reads the memories-only files of versions up to 0.7.4. */
    public Result restore(String json) {
        Map<String, Object> root = Json.object(json);
        String format = Json.str(root, "format", "");
        if (!FORMAT.equals(format) && !"elonext-memories".equals(format)) throw new IllegalArgumentException("formato desconhecido");
        int[] n = new int[2];
        long last = ai.db.count("SELECT COALESCE(MAX(id), 0) FROM learned_skills");
        ai.db.transaction(() -> {
            int[] m = ai.memory.restoreItems(Json.list(root, "items"));
            n[0] = m[0]; n[1] = m[1];
            for (Table t : Table.values()) for (Object o : Json.list(root, t.name)) if (o instanceof Map && add(t, (Map<?, ?>) o)) n[0]++;
            for (Object o : Json.list(root, "relations")) if (o instanceof Map && relate((Map<?, ?>) o)) n[0]++;
            return null;
        });
        ai.learning.replay(last);
        ai.lexicon.load();
        return new Result(n[0], n[1]);
    }

    private boolean add(Table t, Map<?, ?> o) {
        List<Object> match = new ArrayList<>(), values = new ArrayList<>();
        StringBuilder same = new StringBuilder();
        for (String k : t.key) {
            Object v = value(o.get(k));
            if (v == null && !k.equals("meaning") && !k.equals("due")) return false;
            same.append(same.length() == 0 ? "" : " AND ").append(k).append(v == null ? " IS NULL" : " = ?");
            if (v != null) match.add(v);
        }
        if (t == Table.SKILLS && (!SKILL_KINDS.contains(String.valueOf(o.get("kind"))) || tech.elonext.ai.learning.LearningEngine.harmful(String.valueOf(o.get("kind")), String.valueOf(o.get("key"))))) return false;
        if (t == Table.TASKS && o.get("due") instanceof Number && ((Number) o.get("due")).longValue() < ai.now()) return false;   // its time passed: ringing now would be noise
        if (ai.db.first("SELECT id FROM " + t.name + " WHERE " + same + " AND " + t.where, match.toArray()) != null) return false;
        StringBuilder names = new StringBuilder(), marks = new StringBuilder();
        for (String c : t.columns) {
            Object v = value(o.get(c));
            if (v == null) continue;
            names.append(names.length() == 0 ? "" : ", ").append(c); marks.append(marks.length() == 0 ? "?" : ",?");
            values.add(v);
        }
        ai.db.insert("INSERT INTO " + t.name + "(" + names + ") VALUES (" + marks + ")", values.toArray());
        return true;
    }

    private boolean relate(Map<?, ?> o) {
        for (String k : new String[] {"sk", "s", "p", "ok", "o"}) if (!(o.get(k) instanceof String)) return false;
        long s = ai.graph.exact((String) o.get("sk"), (String) o.get("s")), t = ai.graph.exact((String) o.get("ok"), (String) o.get("o"));
        if (o.get("until") instanceof Number) {   // a relation that already ended: history
            long since = o.get("since") instanceof Number ? ((Number) o.get("since")).longValue() : 0, until = ((Number) o.get("until")).longValue();
            if (ai.db.first("SELECT id FROM relations WHERE subject = ? AND predicate = ? AND object = ? AND since = ?", s, o.get("p"), t, since) != null) return false;
            ai.db.insert("INSERT INTO relations(subject, predicate, object, since, until, source, confidence) VALUES (?,?,?,?,?,?,?)", s, o.get("p"), t, since, until, String.valueOf(o.get("src")), o.get("c") instanceof Number ? ((Number) o.get("c")).doubleValue() : 0.8);
            return true;
        }
        String p = (String) o.get("p");
        if (ai.db.first("SELECT id FROM relations WHERE subject = ? AND predicate = ? AND object = ? AND until IS NULL", s, p, t) != null) return false;
        ai.graph.relate(s, p, t, false, String.valueOf(o.get("src")), o.get("c") instanceof Number ? ((Number) o.get("c")).doubleValue() : 0.8);
        return true;
    }

    private static Object value(Object v) {
        if (v instanceof String) return v;
        if (v instanceof Double || v instanceof Float) { double d = ((Number) v).doubleValue(); return d == Math.rint(d) && Math.abs(d) < 1e15 ? (Object) (long) d : (Object) d; }
        return v instanceof Number ? (Object) ((Number) v).longValue() : null;
    }
}
