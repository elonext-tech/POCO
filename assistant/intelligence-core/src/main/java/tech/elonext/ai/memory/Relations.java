package tech.elonext.ai.memory;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * People, projects and places in the owner's memories, and the questions about how they relate ("quem é o irmão da Ana?",
 * "o que você sabe sobre o projeto X?"). Every relation comes from one memory and is answered with the owner's own words;
 * nothing is deduced beyond the other side of a family tie. Relations that ended stay in the graph with their dates.
 */
public final class Relations {
    public static final String OWNER = "proprietário";
    private static final String KIN = "mae|pai|irmao|irma|esposa|marido|namorad[oa]|noiv[oa]|filh[oa]|avo|net[oa]|ti[oa]|sobrinh[oa]|prim[oa]|sogr[oa]|cunhad[oa]|chefe|amig[oa]|soci[oa]|colega|vizinh[oa]";
    private static final Pattern IS_KIN = Pattern.compile("(?:" + KIN + ")(?: .{1,30})?");
    /** The tie seen from the other side, by its first letters. */
    private static final String[][] INVERSE = {{"irma", "irma"}, {"mae", "filh"}, {"pai", "filh"}, {"filh", "mae|pai"}, {"espos", "marid"}, {"marid", "espos"}, {"namorad", "namorad"}, {"noiv", "noiv"},
        {"avo", "net"}, {"net", "avo"}, {"ti", "sobrinh"}, {"sobrinh", "ti"}, {"prim", "prim"}, {"sogr", "genr|nora"}, {"cunhad", "cunhad"}, {"amig", "amig"}, {"soci", "soci"}, {"colega", "colega"}, {"vizinh", "vizinh"}};

    private static final String NAME = "[\\p{L}][\\p{L}\\d ]{0,40}?";
    private static final Pattern NOTE_KIN = Pattern.compile("^(?:o |a )?(" + NAME + ") (?:e|eh) (?:o |a )?(" + KIN + ") (?:d[oa]|de) (" + NAME + ")$");
    private static final Pattern NOTE_VERB = Pattern.compile("^(?:o |a )?(" + NAME + ") (trabalha|mora|estuda|participa|vive) (n[oa]s?|em|com|para|d[oa]s?) (?:o |a )?(.{2,50})$");

    private final Db db;
    private final MemoryStore memory;
    private final java.util.function.LongSupplier clock;
    private long synced = -1;

    public Relations(Db db, MemoryStore memory, java.util.function.LongSupplier clock) { this.db = db; this.memory = memory; this.clock = clock; }

    /** An answer and the memories it was taken from. */
    public static final class Answer {
        public final String text; public final List<Memory> memories;
        Answer(String t, Collection<Memory> m) { text = t; memories = new ArrayList<>(m); }
    }

    // ---------------------------------------------------------------- memories → graph

    /** {subject kind, subject, predicate, object kind, object} stated by a memory, or null. */
    static String[] edge(Memory m) {
        if (m.entity != null && m.attribute != null) {
            String a = Text.fold(m.attribute);
            boolean kin = IS_KIN.matcher(a).matches();
            if (!"usuário".equals(m.entity)) {
                String[] s = named(m.entity, kin ? "person" : "thing");
                return new String[] {s[0], s[1], a, kin ? "person" : "thing", m.value};
            }
            if (kin) return new String[] {"person", OWNER, a, "person", m.value};
            if (a.startsWith("projeto")) return new String[] {"person", OWNER, "trabalha em", "project", m.value};
            if (a.equals("moradia")) return new String[] {"person", OWNER, "mora em", "thing", m.value};
            if (a.equals("trabalho") || a.equals("estudo")) return new String[] {"person", OWNER, a.equals("estudo") ? "estuda em" : "trabalha em", "thing", m.value};
            return null;
        }
        if (m.source.startsWith("episódio")) return null;
        String t = m.text.trim().replaceAll("[.!]+$", ""), f = Text.foldSameLength(t);
        Matcher x = NOTE_KIN.matcher(f);
        if (x.matches()) return new String[] {"person", t.substring(x.start(3), x.end(3)), x.group(2), "person", t.substring(x.start(1), x.end(1))};
        x = NOTE_VERB.matcher(f);
        if (!x.matches() || x.group(1).matches("eu|ele|ela|voce|quem|que")) return null;
        String[] o = named(t.substring(x.start(4), x.end(4)), "com".equals(x.group(3)) ? "person" : "thing");
        return new String[] {"person", t.substring(x.start(1), x.end(1)), x.group(2) + ("com".equals(x.group(3)) ? " com" : " em"), o[0], o[1]};
    }

    /** "projeto Atlas" → {"project", "Atlas"}. */
    private static String[] named(String s, String kind) {
        String f = Text.foldSameLength(s.trim());
        return f.startsWith("projeto ") ? new String[] {"project", s.trim().substring(8).trim()} : new String[] {kind, s.trim()};
    }

    /**
     * Brings the graph up to date with the memories: new statements add relations, a changed value ends the old relation
     * (kept with its dates). Does nothing when no memory changed since the last time.
     */
    public synchronized void sync() {
        long now = memory.revision();
        if (now == synced) return;
        db.transaction(() -> {
            Map<Long, List<Long>> open = new HashMap<>();
            for (Db.Row r : db.query("SELECT id, memory FROM relations WHERE until IS NULL AND memory IS NOT NULL"))
                open.computeIfAbsent(r.num("memory"), k -> new ArrayList<>()).add(r.num("id"));
            for (Memory m : memory.list(null, Integer.MAX_VALUE)) {
                String[] e = edge(m);
                if (e == null || e[4].trim().isEmpty()) continue;
                long s = entity(e[0], e[1]), o = entity(e[3], e[4]);
                Db.Row same = db.first("SELECT id, memory FROM relations WHERE subject = ? AND predicate = ? AND object = ? AND until IS NULL ORDER BY memory IS NULL LIMIT 1", s, e[2], o);
                if (same == null) db.insert("INSERT INTO relations(subject, predicate, object, since, source, confidence, memory) VALUES (?,?,?,?,?,?,?)", s, e[2], o, m.version > 1 ? m.updated : m.created, m.source, m.confidence, m.id);
                else {
                    if (same.get("memory") == null) db.update("UPDATE relations SET memory = ? WHERE id = ?", m.id, same.num("id"));
                    List<Long> mine = open.get(m.id);
                    if (mine != null) mine.remove(Long.valueOf(same.num("id")));
                }
                // Versions up to 0.7 left the previous value open next to the new one.
                if (m.attribute != null) db.update("UPDATE relations SET until = ? WHERE subject = ? AND predicate = ? AND object <> ? AND memory IS NULL AND until IS NULL", m.updated, s, e[2], o);
            }
            for (Map.Entry<Long, List<Long>> x : open.entrySet()) for (long id : x.getValue()) {
                Memory m = memory.get(x.getKey());
                db.update("UPDATE relations SET until = ? WHERE id = ?", m == null ? clock.getAsLong() : m.updated, id);
            }
            return null;
        });
        synced = now;
    }

    /** The entity with exactly this name, of any kind: "Paula" and "Paulo" are never the same. Created when new. */
    private long entity(String kind, String name) {
        String f = Text.fold(name).trim();
        Db.Row r = db.first("SELECT id, kind FROM entities WHERE folded = ? ORDER BY kind = ? DESC, kind = 'thing' LIMIT 1", f, kind);
        if (r == null) r = db.first("SELECT e.id, e.kind FROM entity_aliases a JOIN entities e ON e.id = a.entity WHERE a.alias = ? LIMIT 1", f);
        if (r != null && ("thing".equals(kind) || kind.equals(r.str("kind")))) return r.num("id");
        if (r != null && "thing".equals(r.str("kind"))) { db.update("UPDATE entities SET kind = ? WHERE id = ?", kind, r.num("id")); return r.num("id"); }
        return db.insert("INSERT INTO entities(kind, name, folded, created) VALUES (?,?,?,?)", kind, name.trim(), f, clock.getAsLong());
    }

    // ---------------------------------------------------------------- questions

    private static final String TELL = "^(?:(?:me |voce |vc )*(?:diz|diga|fala|fale|sabe|sabe dizer|lembra) )?";
    private static final Pattern WHO_ROLE = Pattern.compile(TELL + "(?:quem (?:e|eh|sao|era|foi)|(?:qual (?:e )?)?o nome d[oa]s?|como (?:se )?chamam?) (?:o |a |os |as )?([a-z ]{2,30}?) (?:d[oa]s?|de) (.{2,40})$");
    private static final Pattern WHO_VERB = Pattern.compile(TELL + "quem (?:e que )?(trabalha|mora|estuda|participa|vive)(?: comigo)? (n[oa]s?|em|com|d[oa]s?|para) (?:o |a )?(.{2,40})$");
    private static final Pattern WHERE_VERB = Pattern.compile(TELL + "(?:onde|com quem|em que projeto|em qual projeto) (?:e que )?(?:o |a )?(.{2,40}?) (trabalha|mora|estuda|participa|vive)$");
    private static final Pattern ABOUT = Pattern.compile("^(?:me (?:diz|diga|fala|fale|conta|conte) )?(?:tudo )?(?:o )?que (?:e que )?(?:voce |vc )?(?:ja )?(?:sabe|lembra|guardou|tem guardado|conhece) (?:sobre|d[oa]s?|de|a respeito d[aeo]) (?:o |a )?(.{2,60})$"
        + "|^(?:me )?(?:fala|fale|conta|conte)(?: me)? (?:sobre |mais sobre |d)?(?:o |a )?((?:projeto|meu|minha) .{2,50})$");
    private static final Pattern WHO_IS = Pattern.compile(TELL + "quem (?:e|eh) (?:o |a )?(.{2,40})$");
    private static final Pattern BETWEEN = Pattern.compile("^(?:qual (?:e )?(?:a relacao|o parentesco|a ligacao)|o que liga|como se relacionam) (?:entre )?(?:o |a )?(.{2,30}?) (?:e|com|ao|a) (?:o |a )?(.{2,30})$");

    /** The answer to a question of relation about someone or something the owner told about; null for any other message. */
    public Answer answer(String norm) {
        String q = norm.trim().replaceAll("[?!.]+$", "").trim();
        Matcher role = WHO_ROLE.matcher(q), verb = WHO_VERB.matcher(q), where = WHERE_VERB.matcher(q), about = ABOUT.matcher(q), who = WHO_IS.matcher(q), between = BETWEEN.matcher(q);
        boolean r = role.matches(), v = verb.matches(), w = where.matches(), a = about.matches(), i = who.matches(), b = between.matches();
        if (!(r || v || w || a || i || b)) return null;
        sync();
        LinkedHashMap<Long, Memory> used = new LinkedHashMap<>();
        if (r) {
            String asked = role.group(1).trim(), of = role.group(2);
            Set<Long> subject = refer(of, used);
            if (!subject.isEmpty()) {
                Answer x = role(asked, subject, used);
                if (x != null) return x;
                if (IS_KIN.matcher(asked).matches()) return new Answer("Ainda não sei: você me falou de " + name(subject.iterator().next()) + ", mas não disso. Se quiser, me conte e eu guardo.", used.values());
            }
        }
        if (v) {
            Set<Long> object = refer(verb.group(3), used);
            List<Memory> found = new ArrayList<>();
            for (long o : object) for (Db.Row e : db.query("SELECT memory FROM relations WHERE object = ? AND predicate LIKE ? AND until IS NULL AND memory IS NOT NULL", o, verb.group(1) + "%")) add(found, e.num("memory"));
            return found.isEmpty() ? null : say(found, used);
        }
        if (w && !where.group(1).equals("eu")) {
            List<Memory> found = new ArrayList<>();
            for (long s : refer(where.group(1), used)) for (Db.Row e : db.query("SELECT memory FROM relations WHERE subject = ? AND predicate LIKE ? AND until IS NULL AND memory IS NOT NULL", s, where.group(2) + "%")) add(found, e.num("memory"));
            return found.isEmpty() ? null : say(found, used);
        }
        if (b) return between(refer(between.group(1), used), refer(between.group(2), used), used);
        String ref = a ? about.group(1) != null ? about.group(1) : about.group(2) : i && !r ? who.group(1) : null;
        if (ref == null || ref.matches("mim|eu|voce|(?:meu|minha) .*") && i || ref.matches("mim|eu|voce|si|si mesmo")) return null;
        Set<Long> x = refer(ref, used);
        if (x.isEmpty()) return null;
        List<Memory> found = new ArrayList<>(used.values());
        String called = name(x.iterator().next());
        for (Memory m : memory.about(called)) if (!m.source.startsWith("episódio")) add(found, m.id);
        for (long e : x) for (Db.Row o : db.query("SELECT memory FROM relations WHERE (subject = ? OR object = ?) AND until IS NULL AND memory IS NOT NULL ORDER BY since", e, e)) add(found, o.num("memory"));
        if (found.isEmpty()) return null;
        if (found.size() == 1) return new Answer(Identity.toSecondPerson(found.get(0).text), found);
        StringBuilder s = new StringBuilder("Sobre ").append(ref.startsWith("projeto ") ? "o projeto " : "").append(called).append(", você me contou:");
        for (Memory m : found.subList(0, Math.min(12, found.size()))) s.append("\n• ").append(Identity.toSecondPerson(m.text));
        if (found.size() > 12) s.append("\n• … e mais ").append(found.size() - 12);
        return new Answer(s.toString(), found);
    }

    private Answer role(String asked, Set<Long> subjects, LinkedHashMap<Long, Memory> used) {
        List<Memory> found = new ArrayList<>();
        for (long s : subjects) for (Db.Row e : db.query("SELECT predicate, memory FROM relations WHERE subject = ? AND until IS NULL AND memory IS NOT NULL", s)) if (same(asked, e.str("predicate"))) add(found, e.num("memory"));
        if (!found.isEmpty()) return say(found, used);
        String inverse = null;   // "Ana é irmã do Pedro" also says who Ana's brother or sister is
        for (String[] x : INVERSE) if (inverse == null && asked.startsWith(x[0]) && IS_KIN.matcher(asked).matches()) inverse = x[1];
        Set<String> names = new LinkedHashSet<>();
        if (inverse != null) for (long s : subjects) for (Db.Row e : db.query("SELECT r.predicate, r.memory, e.name FROM relations r JOIN entities e ON e.id = r.subject WHERE r.object = ? AND r.until IS NULL AND r.memory IS NOT NULL", s))
            if (e.str("predicate").matches("(?:" + inverse + ").*")) { names.add(e.str("name").equals(OWNER) ? "você" : e.str("name")); add(found, e.num("memory")); }
        if (found.isEmpty()) return null;
        for (Memory m : found) used.put(m.id, m);
        return new Answer("Pelo que você me contou, " + (names.size() > 1 ? "são " : "é ") + String.join(" e ", names) + ": " + quote(used.values()) + ".", used.values());
    }

    /** "irmao" asks for "irmao"; "irmaos" and "filhos" for any of them. */
    private static boolean same(String asked, String predicate) {
        if (asked.equals(predicate) || predicate.startsWith(asked + " ")) return true;
        String a = asked.endsWith("s") ? asked.substring(0, asked.length() - 1) : asked;
        return a.length() < asked.length() && (a.equals(predicate) || a.length() > 3 && IS_KIN.matcher(a).matches() && predicate.startsWith(a.substring(0, a.length() - 1)));
    }

    private Answer between(Set<Long> a, Set<Long> b, LinkedHashMap<Long, Memory> used) {
        if (a.isEmpty() || b.isEmpty()) return null;
        List<Memory> found = new ArrayList<>();
        String ends = "SELECT memory FROM relations WHERE (subject = ? AND object = ? OR subject = ? AND object = ?) AND until IS NULL AND memory IS NOT NULL";
        for (long x : a) for (long y : b) for (Db.Row e : db.query(ends, x, y, y, x)) add(found, e.num("memory"));
        if (found.isEmpty()) {   // through one person or thing in common
            String side = "SELECT CASE WHEN subject = ? THEN object ELSE subject END AS o, memory FROM relations WHERE (subject = ? OR object = ?) AND until IS NULL AND memory IS NOT NULL";
            for (long x : a) for (long y : b) for (Db.Row e : db.query(side, x, x, x)) for (Db.Row g : db.query(side, y, y, y))
                if (found.isEmpty() && e.num("o") == g.num("o")) { add(found, e.num("memory")); add(found, g.num("memory")); }
        }
        return found.isEmpty() ? new Answer("Você ainda não me contou nada que ligue os dois.", used.values()) : say(found, used);
    }

    private Answer say(List<Memory> found, LinkedHashMap<Long, Memory> used) {
        if (used.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (Memory m : found) b.append(b.length() == 0 ? "" : "\n").append(Identity.toSecondPerson(m.text));
            return new Answer(b.toString(), found);
        }
        for (Memory m : found) used.put(m.id, m);
        return new Answer("Pelo que você me contou: " + quote(used.values()) + ".", used.values());
    }

    private static String quote(Collection<Memory> ms) {
        StringBuilder b = new StringBuilder();
        for (Memory m : ms) b.append(b.length() == 0 ? "" : "; ").append(Identity.toSecondPerson(m.text).replaceAll("[.]+$", ""));
        return b.toString();
    }

    /** Who is meant: a name, "projeto X", or "minha irmã" through what the owner told (that memory is then part of the answer). */
    private Set<Long> refer(String ref, LinkedHashMap<Long, Memory> used) {
        Set<Long> out = new LinkedHashSet<>();
        String t = Text.fold(ref).replaceAll("^(?:o|a|os|as) ", "").trim();
        Matcher my = Pattern.compile("^(?:meu|minha) (.+)$").matcher(t);
        if (my.matches()) {
            Db.Row owner = db.first("SELECT id FROM entities WHERE kind = 'person' AND folded = ?", Text.fold(OWNER));
            if (owner != null) for (Db.Row e : db.query("SELECT predicate, object, memory FROM relations WHERE subject = ? AND until IS NULL AND memory IS NOT NULL", owner.num("id")))
                if (same(my.group(1), e.str("predicate"))) { out.add(e.num("object")); Memory m = memory.get(e.num("memory")); if (m != null) used.put(m.id, m); }
            return out;
        }
        boolean project = t.startsWith("projeto ");
        String name = project ? t.substring(8).trim() : t;
        for (Db.Row e : db.query("SELECT DISTINCT e.id FROM entities e LEFT JOIN entity_aliases a ON a.entity = e.id WHERE (e.folded = ? OR a.alias = ?) AND e.folded <> ?" + (project ? " AND e.kind = 'project'" : ""), name, name, Text.fold(OWNER)))
            if (db.first("SELECT id FROM relations WHERE (subject = ? OR object = ?) AND until IS NULL AND memory IS NOT NULL LIMIT 1", e.num("id"), e.num("id")) != null) out.add(e.num("id"));
        return out;
    }

    private String name(long entity) { return db.first("SELECT name FROM entities WHERE id = ?", entity).str("name"); }

    private void add(List<Memory> l, long id) {
        for (Memory m : l) if (m.id == id) return;
        Memory m = memory.get(id);
        if (m != null) l.add(m);
    }
}
