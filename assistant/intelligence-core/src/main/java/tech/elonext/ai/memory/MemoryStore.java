package tech.elonext.ai.memory;

import tech.elonext.ai.rag.*;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.*;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Persistent memory (L2–L6) with metamemory (L7). Structured facts are keyed by entity|attribute, so
 * a new value creates a new version (history kept) instead of a contradictory duplicate. Deletion
 * removes the text from the row, the FTS index, the vectors and the history: a forgotten memory cannot
 * be retrieved again (MASTER §50). Retrieval is hybrid: exact key → BM25 (FTS4) → vectors → RRF.
 */
public final class MemoryStore {
    private final Db db;
    private final LongSupplier clock;
    private final VectorStore vectors;
    private volatile Embedder embedder;
    private volatile long revision;

    /** Changes whenever a memory is written or removed, so what is derived from them knows when to follow. */
    public long revision() { return revision; }

    /** Vector gate; calibrated per embedding model on test-fixtures/memory-bench.tsv (MEMORY_BENCHMARK.md). */
    private volatile double minCosine = 0.50;

    public void setMinCosine(double c) { minCosine = c; }

    public MemoryStore(Db db, LongSupplier clock) {
        this.db = db; this.clock = clock; this.vectors = new VectorStore(db);
    }

    public void setEmbedder(Embedder e) { this.embedder = e; }
    public Embedder embedder() { return embedder; }

    public static final class Stored {
        public final Memory memory; public final boolean created; public final boolean changed; public final String previous;
        /** True when a different value already existed and this source was not allowed to replace it (nothing changed). */
        public final boolean refused;
        Stored(Memory m, boolean c, boolean ch, String p) { this(m, c, ch, p, false); }
        Stored(Memory m, boolean c, boolean ch, String p, boolean refused) { memory = m; created = c; changed = ch; previous = p; this.refused = refused; }
    }

    public Stored remember(Fact f, String source) { return remember(f, source, true); }

    /**
     * Stores or confirms a fact. With {@code mayReplace} false (another app writing through the Neural Bridge, §22),
     * a fact that contradicts what is stored is refused, never overwritten: only the owner corrects memories.
     */
    public Stored remember(Fact f, String source, boolean mayReplace) {
        return db.transaction(() -> {
            long now = clock.getAsLong();
            String key = f.key();
            Db.Row existing = key == null
                ? db.first("SELECT id, value, version, confidence, confirmations, contradictions FROM memories WHERE deleted = 0 AND key IS NULL AND value = ?", f.value)
                : db.first("SELECT id, value, version, confidence, confirmations, contradictions FROM memories WHERE deleted = 0 AND key = ?", key);
            // Evidence weight of this statement: the owner's own word counts 1, another app's half (§22).
            double weight = mayReplace ? 1 : 0.5;
            if (existing != null) {
                long id = existing.num("id");
                String old = existing.str("value");
                if (Text.fold(old).equals(Text.fold(f.value))) {
                    // Confirmation of the same fact adds evidence, no new version.
                    double n = existing.dbl("confirmations") + weight;
                    double c = MemoryTaxonomy.confidence(n, (int) existing.num("contradictions"));
                    db.update("UPDATE memories SET confidence = ?, confirmations = ?, confirmed = 1, updated = ? WHERE id = ?", c, n, now, id);
                    return new Stored(get(id), false, false, null);
                }
                if (!mayReplace) return new Stored(get(id), false, false, old, true);
                int version = (int) existing.num("version") + 1;
                db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", id, version - 1, old, now, "substituído por " + source);
                // A new value contradicts the old one: the count stays as evidence that this fact changes.
                int contra = (int) existing.num("contradictions") + 1;
                db.update("UPDATE memories SET value = ?, context = ?, version = ?, updated = ?, confidence = ?, source = ?, sensitivity = ?, confirmations = ?, contradictions = ? WHERE id = ?",
                    f.value, f.text, version, now, MemoryTaxonomy.confidence(weight, contra), source, f.sensitivity, weight, contra, id);
                reindex(id, indexText(f));
                return new Stored(get(id), false, true, old);
            }
            long id = db.insert("INSERT INTO memories(layer, entity, attribute, value, context, source, created, updated, confidence, importance, version, sensitivity, confirmed, key, category, confirmations) VALUES (?,?,?,?,?,?,?,?,?,?,1,?,0,?,?,?)",
                f.layer.ordinal(), f.entity, f.attribute, f.value, f.text, source, now, now, MemoryTaxonomy.confidence(weight, 0), 0.5, f.sensitivity, key, f.category.name(), weight);
            reindex(id, indexText(f));
            return new Stored(get(id), true, true, null);
        });
    }

    /** Searchable text: the owner's own words plus the structured key ("gosto: café"), which the display never shows. */
    static String indexText(Fact f) {
        return f.attribute == null || Text.fold(f.text).contains(Text.fold(f.attribute)) ? f.text : f.text + " (" + f.attribute + ")";
    }

    private void reindex(long id, String text) {
        revision++;
        db.exec("DELETE FROM memory_fts WHERE docid = ?", id);
        db.insert("INSERT INTO memory_fts(docid, text) VALUES (?, ?)", id, text);
        vectors.remove("memory", id);
        Embedder e = embedder;
        if (e != null) {
            try { vectors.put("memory", id, e.modelId(), e.embedDocument(text)); }
            catch (Exception ignored) { /* indexed later by indexPending() */ }
        }
    }

    /** Embeds memories that have no vector for the current model (after install or model change). Returns how many. */
    public int indexPending() { return indexPending(() -> true); }

    /** @param mayContinue asked before each item (e.g. the Arbiter): false stops, the rest is indexed later */
    public int indexPending(java.util.function.BooleanSupplier mayContinue) {
        Embedder e = embedder;
        if (e == null) return 0;
        int n = 0;
        for (long id : vectors.missing("memories", "memory", e.modelId(), "t.deleted = 0")) {
            if (!mayContinue.getAsBoolean()) break;
            Memory m = get(id);
            if (m == null) continue;
            try { vectors.put("memory", id, e.modelId(), e.embedDocument(m.text)); n++; } catch (Exception x) { break; }
        }
        return n;
    }

    public Memory get(long id) {
        Db.Row r = db.first("SELECT * FROM memories WHERE id = ? AND deleted = 0", id);
        return r == null ? null : map(r);
    }

    private static Memory map(Db.Row r) {
        Object vu = r.get("valid_until");
        return new Memory(r.num("id"), Layer.of((int) r.num("layer")), r.str("entity"), r.str("attribute"), r.str("value"), r.str("context"), r.str("source"),
            r.num("created"), r.num("updated"), r.dbl("confidence"), r.dbl("importance"), vu == null ? null : ((Number) vu).longValue(),
            (int) r.num("version"), (int) r.num("sensitivity"), r.num("confirmed") != 0,
            MemoryTaxonomy.Category.parse(r.str("category")), r.num("category_locked") != 0, r.dbl("confirmations"), (int) r.num("contradictions"));
    }

    /**
     * Non-destructive reclassification (homologação 2026-12-21): every memory the owner has not categorized by hand
     * gets the taxonomy's category and the matching layer. The old layer and category go to memory_history; text,
     * value, versions and vectors are untouched. Idempotent: a second run changes nothing. Returns how many changed.
     */
    public int reclassify() {
        long now = clock.getAsLong();
        return db.transaction(() -> {
            int n = 0;
            for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0 AND category_locked = 0")) {
                Memory m = map(r);
                MemoryTaxonomy.Category want = MemoryTaxonomy.classify(m.entity, m.attribute, m.text);
                Layer layer = MemoryTaxonomy.layerOf(want);
                String had = r.str("category");
                if (want.name().equals(had) && layer == m.layer) continue;
                if (m.layer == Layer.PROSPECTIVE) continue;   // reminders keep their own layer
                db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", m.id, m.version, m.text, now,
                    "reclassificada: " + (had == null ? m.layer.name() : had + "/" + m.layer.name()) + " → " + want.name() + "/" + layer.name());
                db.update("UPDATE memories SET category = ?, layer = ? WHERE id = ?", want.name(), layer.ordinal(), m.id);
                n++;
            }
            return n;
        });
    }

    /** The owner's own correction of a category: kept from then on, and recorded in the history. */
    public boolean setCategory(long id, MemoryTaxonomy.Category c) {
        Memory m = get(id);
        if (m == null) return false;
        long now = clock.getAsLong();
        db.transaction(() -> {
            db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", id, m.version, m.text, now,
                "categoria corrigida pelo proprietário: " + m.category.name() + " → " + c.name());
            db.update("UPDATE memories SET category = ?, layer = ?, category_locked = 1, updated = ? WHERE id = ?", c.name(), MemoryTaxonomy.layerOf(c).ordinal(), now, id);
            return null;
        });
        return true;
    }

    /**
     * The owner edits the wording of a memory: a new version, the previous text kept in the history, index rebuilt.
     * The category follows the new words unless the owner fixed it by hand.
     */
    public boolean edit(long id, String newText) {
        Memory m = get(id);
        String t = newText == null ? "" : newText.trim();
        if (m == null || t.isEmpty() || t.equals(m.text)) return false;
        long now = clock.getAsLong();
        db.transaction(() -> {
            db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", id, m.version, m.text, now, "editada pelo proprietário");
            MemoryTaxonomy.Category c = m.categoryLocked ? m.category : MemoryTaxonomy.classify(m.entity, m.attribute, t);
            db.update("UPDATE memories SET context = ?, value = CASE WHEN key IS NULL THEN ? ELSE value END, version = version + 1, updated = ?, category = ?, layer = ?, confirmed = 1 WHERE id = ?",
                t, t, now, c.name(), MemoryTaxonomy.layerOf(c).ordinal(), id);
            reindex(id, m.attribute == null ? t : t + " (" + m.attribute + ")");
            return null;
        });
        return true;
    }

    /** Corrections the owner made (edits, replaced values, category fixes): a real learning indicator, not a counter. */
    public long corrections() {
        return db.count("SELECT COUNT(*) FROM memory_history h JOIN memories m ON m.id = h.memory WHERE m.deleted = 0 AND (h.reason LIKE 'editada%' OR h.reason LIKE 'substituído%' OR h.reason LIKE 'categoria corrigida%')");
    }

    /** Memories of one category, newest first. */
    public List<Memory> listCategory(MemoryTaxonomy.Category c, int limit) {
        List<Memory> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0 ORDER BY updated DESC")) {
            Memory m = map(r);
            if (m.category == c) out.add(m);
            if (out.size() >= limit) break;
        }
        return out;
    }

    /** Counts per category, for the Memories screen. */
    public Map<MemoryTaxonomy.Category, Integer> categoryCounts() {
        Map<MemoryTaxonomy.Category, Integer> out = new EnumMap<>(MemoryTaxonomy.Category.class);
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0")) out.merge(map(r).category, 1, Integer::sum);
        return out;
    }

    /** Exact structured lookup (entity, attribute) — the most reliable path, tried before any search. */
    public Memory lookup(String entity, String attribute) {
        Db.Row r = db.first("SELECT * FROM memories WHERE deleted = 0 AND key = ?", Text.key(entity) + "|" + Text.key(attribute));
        return r == null ? null : map(r);
    }

    /** Memories of an entity whose attribute starts with {@code prefix} ("projeto" gives every "projeto: …"). */
    public List<Memory> withAttributePrefix(String entity, String prefix) {
        List<Memory> out = new ArrayList<>();
        String like = Text.key(entity) + "|" + Text.key(prefix).replace("%", "").replace("_", "") + "%";
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0 AND key LIKE ? ORDER BY updated DESC LIMIT 50", like)) out.add(map(r));
        return out;
    }

    public List<Memory> list(Layer layer, int limit) {
        List<Memory> out = new ArrayList<>();
        List<Db.Row> rows = layer == null
            ? db.query("SELECT * FROM memories WHERE deleted = 0 ORDER BY updated DESC LIMIT ?", limit)
            : db.query("SELECT * FROM memories WHERE deleted = 0 AND layer = ? ORDER BY updated DESC LIMIT ?", layer.ordinal(), limit);
        for (Db.Row r : rows) out.add(map(r));
        return out;
    }

    public long size() { return db.count("SELECT COUNT(*) FROM memories WHERE deleted = 0"); }

    public List<String> history(long id) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT version, value, reason FROM memory_history WHERE memory = ? ORDER BY version", id))
            out.add("v" + r.num("version") + ": " + r.str("value") + " (" + r.str("reason") + ")");
        return out;
    }

    /** Forgets one memory completely: text, index, vectors and history. */
    public boolean forget(long id) {
        return db.transaction(() -> {
            for (Db.Row r : db.query("SELECT id FROM memories WHERE merged = ? AND deleted = 2", id)) forget(r.num("id"));   // the same words, archived
            forgetRelations(id);
            int n = db.update("UPDATE memories SET deleted = 1, value = '', context = NULL, entity = NULL, attribute = NULL, key = NULL, updated = ? WHERE id = ? AND deleted IN (0, 2)", clock.getAsLong(), id);
            revision++;
            db.exec("DELETE FROM memory_fts WHERE docid = ?", id);
            db.exec("DELETE FROM memory_history WHERE memory = ?", id);
            vectors.remove("memory", id);
            java.util.function.LongConsumer gone = onForget;
            if (n > 0 && gone != null) gone.accept(id);
            return n > 0;
        });
    }

    private volatile java.util.function.LongConsumer onForget;
    /** Called with every memory erased, so what the app keeps beside it (a picture) goes too. */
    public void onForget(java.util.function.LongConsumer c) { onForget = c; }

    /** Memories of one origin created in [from, to), newest first. */
    public List<Memory> fromSource(String prefix, long from, long to, int limit) {
        List<Memory> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0 AND substr(source, 1, ?) = ? AND created >= ? AND created < ? ORDER BY created DESC, id DESC LIMIT ?", prefix.length(), prefix, from, to, limit)) out.add(map(r));
        return out;
    }

    /** What the graph took from this memory goes with it, and the names nothing else mentions. */
    private void forgetRelations(long id) {
        Set<Long> names = new HashSet<>(), gone = new HashSet<>();
        for (Db.Row r : db.query("SELECT id, subject, object FROM relations WHERE memory = ?", id)) { gone.add(r.num("id")); names.add(r.num("subject")); names.add(r.num("object")); }
        // Relations of versions up to 0.7 do not say which memory they came from: matched by what they state.
        Db.Row m = db.first("SELECT attribute, value FROM memories WHERE id = ?", id);
        if (m != null && m.str("attribute") != null) {
            Set<String> values = new HashSet<>(Collections.singleton(Text.fold(m.str("value"))));
            for (Db.Row h : db.query("SELECT value FROM memory_history WHERE memory = ?", id)) values.add(Text.fold(h.str("value")));
            for (Db.Row r : db.query("SELECT r.id, r.subject, r.object, o.folded FROM relations r JOIN entities o ON o.id = r.object WHERE r.memory IS NULL AND r.predicate = ?", Text.fold(m.str("attribute"))))
                if (values.contains(r.str("folded"))) { gone.add(r.num("id")); names.add(r.num("subject")); names.add(r.num("object")); }
        }
        for (long r : gone) db.exec("DELETE FROM relations WHERE id = ?", r);
        for (long e : names) {
            if (db.count("SELECT COUNT(*) FROM relations WHERE subject = ? OR object = ?", e, e) > 0) continue;
            db.exec("DELETE FROM entity_aliases WHERE entity = ?", e);
            db.exec("DELETE FROM entities WHERE id = ?", e);
        }
    }

    /** Out of the answers and the searches, with its text and history kept (consolidation never erases). */
    private boolean archive(long id, Long into) {
        return db.transaction(() -> {
            int n = db.update("UPDATE memories SET deleted = 2, merged = ? WHERE id = ? AND deleted = 0", into, id);
            db.exec("DELETE FROM memory_fts WHERE docid = ?", id);
            vectors.remove("memory", id);
            revision++;
            return n > 0;
        });
    }

    /** Archived memories, newest first: expired ones and repeated notes. */
    public List<Memory> archived(int limit) {
        List<Memory> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 2 ORDER BY updated DESC LIMIT ?", limit)) out.add(map(r));
        return out;
    }

    public static final class Hit {
        public final Memory memory; public final double score; public final String via;
        Hit(Memory m, double s, String via) { memory = m; score = s; this.via = via; }
        @Override public String toString() { return memory + " [" + via + " " + String.format(Locale.ROOT, "%.3f", score) + "]"; }
    }

    /**
     * Hybrid retrieval with an abstention gate: returns nothing rather than weak matches. A lexical hit
     * must contain at least 2/3 of the query terms (ranked by BM25); a vector hit needs cosine ≥ minCosine. Both thresholds are calibrated
     * on test-fixtures (MEMORY_BENCHMARK.md), not guessed per query.
     */
    public List<Hit> search(String query, int k) { return search(query, k, 0.67); }

    /** @param termRatio share of query terms a lexical hit must contain (0.67 to answer from memory, 0.4 to add context). */
    public List<Hit> search(String query, int k, double termRatio) { return search(query, k, termRatio, Integer.MAX_VALUE); }

    /**
     * Context retrieval for generation: long requests ("sugira duas brincadeiras para o meu cachorro Thor") rarely
     * reach a ratio of the query terms, so a fact sharing at least {@code minMatched} content terms also qualifies.
     * Used only to add labelled context, never to answer directly from memory.
     */
    public List<Hit> searchContext(String query, int k) { return search(query, k, 0.4, 2); }

    private List<Hit> search(String query, int k, double termRatio, int minMatched) {
        final double minCosine = this.minCosine;
        List<Lexical.Hit> lex = Lexical.search(db, "memory_fts", query, 20);
        List<Long> lexIds = new ArrayList<>();
        Map<Long, String> via = new HashMap<>();
        for (Lexical.Hit h : lex) if (h.covers(termRatio) || h.matched >= minMatched) { lexIds.add(h.id); via.put(h.id, "bm25"); }
        List<Long> vecIds = new ArrayList<>();
        Embedder e = embedder;
        if (e != null) {
            try {
                for (VectorStore.Hit h : vectors.nearest("memory", e.modelId(), e.embedQuery(query), 20, minCosine)) {
                    vecIds.add(h.id);
                    via.merge(h.id, "vetor", (a, b) -> a + "+" + b);
                }
            } catch (Exception ignored) { /* lexical result still stands */ }
        }
        List<Hit> out = new ArrayList<>();
        // Metadata filter: a first-person question ("quando é o MEU aniversário") must not be answered with
        // a fact about another named entity ("aniversário de Ana") unless the question names that entity.
        String fq = " " + Text.fold(query) + " ";
        boolean self = fq.matches(".* (meu|minha|meus|minhas|eu|mim|comigo) .*");
        for (Map.Entry<Long, Double> x : Fusion.rrf(Arrays.asList(lexIds, vecIds), 60).entrySet()) {
            Memory m = get(x.getKey());
            if (m == null) continue;
            if (self && m.entity != null && !"usuário".equals(m.entity) && !fq.contains(" " + Text.fold(m.entity) + " ")) continue;
            if (m.validUntil != null && m.validUntil < clock.getAsLong()) continue;
            out.add(new Hit(m, x.getValue(), via.get(x.getKey())));
            if (out.size() >= k) break;
        }
        return out;
    }

    /**
     * Consolidation: archives memories past their validity, merges free notes that say the same thing (the older one
     * keeps the higher confidence and the newer wording goes to its history), and decays untouched episodic notes.
     * Nothing is erased: only the owner forgets. Returns how many memories were archived.
     */
    public int consolidate() {
        reclassify();
        long now = clock.getAsLong();
        int done = 0;
        for (Db.Row r : db.query("SELECT id FROM memories WHERE deleted = 0 AND valid_until IS NOT NULL AND valid_until < ?", now)) {
            if (archive(r.num("id"), null)) done++;
        }
        List<Memory> notes = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0 AND key IS NULL AND layer <> ? ORDER BY created", Layer.EPISODIC.ordinal())) notes.add(map(r));
        java.util.Set<Long> merged = new java.util.HashSet<>();
        for (int i = 0; i < notes.size(); i++) {
            Memory a = notes.get(i);
            if (merged.contains(a.id)) continue;
            for (int j = i + 1; j < notes.size(); j++) {
                Memory b = notes.get(j);
                if (merged.contains(b.id) || a.layer != b.layer || similarity(a.text, b.text) < 0.8) continue;
                db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", a.id, a.version, b.text, now, "nota repetida unida na consolidação");
                db.update("UPDATE memories SET confidence = ?, confirmed = 1, updated = ?, version = version + 1 WHERE id = ?",
                    Math.min(0.99, Math.max(a.confidence, b.confidence) + 0.1), now, a.id);
                if (archive(b.id, a.id)) { merged.add(b.id); done++; }
            }
        }
        db.update("UPDATE memories SET importance = importance * 0.95 WHERE deleted = 0 AND layer = ? AND updated < ?", Layer.EPISODIC.ordinal(), now - 30L * 86_400_000L);
        return done;
    }

    /** Jaccard similarity of the content words of two notes (0..1). */
    static double similarity(String a, String b) {
        java.util.Set<String> x = new java.util.HashSet<>(Text.words(a)), y = new java.util.HashSet<>(Text.words(b)), u = new java.util.HashSet<>(x);
        u.addAll(y);
        x.retainAll(y);
        return u.isEmpty() ? 0 : (double) x.size() / u.size();
    }

    /** Memories created or changed inside the window, newest first (temporal recall). */
    public List<Memory> during(long from, long to, int limit) {
        List<Memory> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT DISTINCT m.* FROM memories m LEFT JOIN memory_history h ON h.memory = m.id WHERE m.deleted = 0 "
                + "AND ((m.created >= ? AND m.created < ?) OR (m.updated >= ? AND m.updated < ?) OR (h.changed >= ? AND h.changed < ?)) ORDER BY m.updated DESC LIMIT ?",
                from, to, from, to, from, to, limit)) out.add(map(r));
        return out;
    }

    /**
     * The value a structured memory had at a past instant, from its version history: version k held from the end of
     * version k-1 (or creation) until it was replaced. Null when the memory did not exist yet.
     */
    public String valueAt(String entity, String attribute, long time) {
        Memory m = lookup(entity, attribute);
        if (m == null || time < m.created) return null;
        long start = m.created;
        for (Db.Row r : db.query("SELECT value, changed FROM memory_history WHERE memory = ? AND reason LIKE 'substituído%' ORDER BY version, id", m.id)) {
            long end = r.num("changed");
            if (time >= start && time < end) return r.str("value");
            start = end;
        }
        return m.value;
    }

    /** Memories about a person, thing or subject (the entity, the attribute or a mention in the text): the preview of a forgetting. */
    public List<Memory> about(String entity) {
        List<Memory> out = new ArrayList<>();
        String f = tokens(entity).replaceAll("^(?:(?:o|a|os|as|meu|minha|meus|minhas|ao|aos) )+(?=.)", "");
        if (f.length() < 2) return out;
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted = 0")) {
            Memory m = map(r);
            if (f.equals(tokens(m.entity)) || f.equals(tokens(m.attribute)) || (" " + tokens(m.text) + " ").contains(" " + f + " ")) out.add(m);
        }
        return out;
    }

    /** Folded words separated by single spaces, punctuation out. */
    private static String tokens(String s) { return s == null ? "" : Text.fold(s).replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); }

    /** Forgets the given memories completely (the caller shows the list and gets the owner's confirmation first). */
    public int forgetAll(List<Memory> memories) {
        int n = 0;
        for (Memory m : memories) if (forget(m.id)) n++;
        return n;
    }

    /**
     * Episodic memory of one day: an extractive summary of what the owner said in the app's own conversations (other apps' sessions stay apart) during
     * [from, to), stored once per day as an EPISODIC note ("Em 20/12/2026: …"). Returns it, or null with less than
     * two messages. Only the owner's own sentences are used; nothing is invented.
     */
    public Memory episode(long from, long to, String label) {
        String key = "episodio|" + label;
        Db.Row have = db.first("SELECT * FROM memories WHERE deleted = 0 AND key = ?", key);
        List<tech.elonext.ai.knowledge.DocumentParser.Section> said = new ArrayList<>();
        for (Db.Row r : db.query("SELECT m.text FROM messages m JOIN conversations c ON c.id = m.conversation WHERE m.role = 'user' AND c.client = 'app' AND m.created >= ? AND m.created < ? ORDER BY m.id", from, to)) {
            String t = r.str("text").trim();
            if (!tech.elonext.ai.security.InjectionGuard.suspicious(t)) said.add(new tech.elonext.ai.knowledge.DocumentParser.Section(null, t.endsWith(".") || t.endsWith("?") || t.endsWith("!") ? t : t + ".", null));
        }
        if (said.size() < 2) return have == null ? null : map(have);
        List<String> picked = new ArrayList<>();
        // A short day is told whole (0.6.0: with two sentences the summary kept only one and lost the other).
        if (said.size() <= 4) for (tech.elonext.ai.knowledge.DocumentParser.Section x : said) picked.add(x.text);
        else for (tech.elonext.ai.knowledge.DocumentIntelligence.Sentence x : tech.elonext.ai.knowledge.DocumentIntelligence.summary(new tech.elonext.ai.knowledge.DocumentParser.Parsed("dia", "text/plain", said), 4))
            picked.add(x.text);
        if (picked.isEmpty()) for (int i = 0; i < Math.min(3, said.size()); i++) picked.add(said.get(i).text);
        String text = "Em " + label + ", você falou sobre: " + String.join(" ", picked);
        long now = clock.getAsLong();
        if (have != null) {
            if (have.str("context").equals(text)) return map(have);
            db.update("UPDATE memories SET value = ?, context = ?, updated = ? WHERE id = ?", text, text, now, have.num("id"));
            reindex(have.num("id"), text);
            return get(have.num("id"));
        }
        long id = db.insert("INSERT INTO memories(layer, entity, attribute, value, context, source, created, updated, confidence, importance, version, sensitivity, confirmed, key) VALUES (?,?,?,?,?,?,?,?,?,?,1,0,0,?)",
            Layer.EPISODIC.ordinal(), null, null, text, text, "episódio (conversas)", from, now, 0.9, 0.4, key);
        reindex(id, text);
        return get(id);
    }

    /** Memories only (no vectors: they are recomputed on import); {@link Backup} carries everything the owner taught. */
    public String exportJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", "elonext-memories"); root.put("version", 1); root.put("items", exportItems());
        return Json.write(root);
    }

    List<Object> exportItems() {
        List<Object> items = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM memories WHERE deleted IN (0, 2) ORDER BY id")) {
            Memory m = map(r);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("layer", m.layer.name()); o.put("entity", m.entity); o.put("attribute", m.attribute); o.put("value", m.value);
            o.put("text", m.text); o.put("source", m.source); o.put("created", m.created); o.put("updated", r.num("updated")); o.put("confidence", m.confidence);
            o.put("confirmations", r.dbl("confirmations")); o.put("category", r.str("category")); o.put("importance", r.dbl("importance"));
            if (r.get("valid_until") != null) o.put("valid_until", r.num("valid_until"));
            o.put("sensitivity", m.sensitivity); o.put("version", m.version);
            o.put("confirmed", m.confirmed); o.put("category_locked", m.categoryLocked); o.put("contradictions", m.contradictions);
            if (r.num("deleted") == 2) o.put("archived", true);
            List<Object> history = new ArrayList<>();
            for (Db.Row h : db.query("SELECT version, value, changed, reason FROM memory_history WHERE memory = ? ORDER BY id", m.id)) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("version", h.num("version")); x.put("value", h.str("value")); x.put("changed", h.num("changed")); x.put("reason", h.str("reason"));
                history.add(x);
            }
            if (!history.isEmpty()) o.put("history", history);
            items.add(o);
        }
        return items;
    }

    public int importJson(String json) {
        Map<String, Object> root = Json.object(json);
        if (!"elonext-memories".equals(Json.str(root, "format", ""))) throw new IllegalArgumentException("formato desconhecido");
        return restoreItems(Json.list(root, "items"))[0];
    }

    /**
     * Adds memories of a copy with their own dates and evidence. What is stored here always wins: the same fact is not
     * counted again, and another value does not replace it but goes to its history. Returns {added, kept with another value}.
     */
    int[] restoreItems(List<Object> items) {
        return db.transaction(() -> {
            int[] n = new int[2];
            for (Object o : items) {
                if (!(o instanceof Map)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o;
                String value = Json.str(m, "value", null), text = Json.str(m, "text", null);
                if (value == null || text == null) continue;
                Layer layer;
                try { layer = Layer.valueOf(Json.str(m, "layer", "EPISODIC")); } catch (IllegalArgumentException x) { layer = Layer.EPISODIC; }
                Fact f = new Fact(layer, Json.str(m, "entity", null), Json.str(m, "attribute", null), value, text, (int) Json.num(m, "sensitivity", 0), Json.dbl(m, "confidence", 0.8));
                String key = f.key();
                boolean old = Boolean.TRUE.equals(m.get("archived"));
                Db.Row have = key == null || old ? db.first("SELECT id, value, version FROM memories WHERE deleted IN (0, ?) AND value = ? AND (key IS NULL OR key = ?)", old ? 2 : 0, value, key == null ? "" : key)
                    : db.first("SELECT id, value, version FROM memories WHERE deleted = 0 AND key = ?", key);
                if (have != null) {
                    if (Text.fold(have.str("value")).equals(Text.fold(value))) continue;
                    n[1]++;
                    if (db.first("SELECT id FROM memory_history WHERE memory = ? AND value = ? AND reason = ?", have.num("id"), value, OTHER_COPY) == null)
                        db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", have.num("id"), have.num("version"), value, clock.getAsLong(), OTHER_COPY);
                    continue;
                }
                long now = clock.getAsLong(), created = Math.min(now, Json.num(m, "created", now));
                long id = db.insert("INSERT INTO memories(layer, entity, attribute, value, context, source, created, updated, confidence, importance, valid_until, version, sensitivity, confirmed, key, category, confirmations) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?)",
                    (Boolean.TRUE.equals(m.get("category_locked")) ? layer : f.layer).ordinal(), f.entity, f.attribute, value, text, Json.str(m, "source", "importação"), created, Math.min(now, Json.num(m, "updated", created)),
                    Math.max(0, Math.min(1, Json.dbl(m, "confidence", 0.8))), Json.dbl(m, "importance", 0.5), m.get("valid_until") instanceof Number ? (Object) Json.num(m, "valid_until", 0) : null,
                    Math.max(1, Json.num(m, "version", 1)), f.sensitivity, key, category(m, f), Math.max(0.5, Json.dbl(m, "confirmations", 1)));
                db.update("UPDATE memories SET confirmed = ?, category_locked = ?, contradictions = ? WHERE id = ?", Boolean.TRUE.equals(m.get("confirmed")) ? 1 : 0, Boolean.TRUE.equals(m.get("category_locked")) ? 1 : 0, Math.max(0, Json.num(m, "contradictions", 0)), id);
                for (Object h : Json.list(m, "history")) if (h instanceof Map) {
                    @SuppressWarnings("unchecked") Map<String, Object> x = (Map<String, Object>) h;
                    db.insert("INSERT INTO memory_history(memory, version, value, changed, reason) VALUES (?,?,?,?,?)", id, Json.num(x, "version", 1), Json.str(x, "value", ""), Json.num(x, "changed", created), Json.str(x, "reason", "importação"));
                }
                if (old) db.update("UPDATE memories SET deleted = 2 WHERE id = ?", id);
                else reindex(id, indexText(f));
                n[0]++;
            }
            return n;
        });
    }

    private static final String OTHER_COPY = "outro valor numa cópia importada";

    private static String category(Map<String, Object> m, Fact f) {
        String c = Json.str(m, "category", null);
        if (c != null) for (MemoryTaxonomy.Category k : MemoryTaxonomy.Category.values()) if (k.name().equals(c)) return c;
        return f.category.name();
    }
}
