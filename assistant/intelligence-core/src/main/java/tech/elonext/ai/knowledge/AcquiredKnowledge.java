package tech.elonext.ai.knowledge;

import tech.elonext.ai.knowledge.packs.KnowledgePacks;
import tech.elonext.ai.rag.Lexical;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * General knowledge the assistant acquired by itself (etapa 52): when a question is answered from an offline
 * encyclopedia or a verified online source, the concept, a short summary, the source, the source's date, the date it
 * was acquired, the passage used as evidence, the confidence and related concepts are kept, so the next time the
 * answer comes from here, offline, even if the pack was removed.
 *
 * <p>Rules: only retrieved passages are kept, never text the model wrote; never a whole article (the summary is two
 * sentences and the evidence at most {@link #MAX_EVIDENCE} characters); one row per concept and source (a repeat only
 * counts a hit); a newer version of the same source replaces the older one; the owner's own documents and memories
 * are personal and never come here.
 */
public final class AcquiredKnowledge {
    public static final String OFFLINE = "wikipedia_offline", ONLINE = "online";
    public static final int MAX_SUMMARY = 420, MAX_EVIDENCE = 900;
    /** Share of the question's content terms an entry must hold to answer it. */
    public static final double MIN_COVERAGE = 0.6;

    private final Db db;
    private final LongSupplier clock;

    public AcquiredKnowledge(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    /** One acquired concept. */
    public static final class Entry {
        public final long id; public final String concept, summary, source, sourceKind, sourceDate, evidence, related; public final double confidence;
        public final long acquired, checked; public final int hits;
        Entry(Db.Row r) {
            id = r.num("id"); concept = r.str("concept"); summary = r.str("summary"); source = r.str("source"); sourceKind = r.str("source_kind");
            sourceDate = r.str("source_date"); evidence = r.str("evidence"); related = r.str("related"); confidence = r.dbl("confidence");
            acquired = r.num("acquired"); checked = r.num("checked"); hits = (int) r.num("hits");
        }
        /** As cited in an answer: where it came from and of when. */
        public String citation() {
            return source + (sourceDate == null ? "" : ", versão de " + sourceDate) + " — guardado em " + java.time.Instant.ofEpochMilli(acquired).toString().substring(0, 10);
        }
    }

    /**
     * Keeps what a pack or verified online passage answered. Returns the entry id, or 0 when nothing was kept (no
     * passage from an encyclopedic source, or too little of the question in it).
     */
    public synchronized long consolidate(String question, List<KnowledgeBase.Evidence> evidence, String kind) {
        if (evidence == null || evidence.isEmpty()) return 0;
        KnowledgeBase.Evidence e = evidence.get(0);
        if (!e.fromPack() || e.title == null) return 0;            // the owner's library is personal: not general knowledge
        List<String> q = KnowledgePacks.queryTerms(question);
        double coverage = coverage(q, Text.fold(e.title + " " + e.text));
        if (coverage < MIN_COVERAGE) return 0;                      // not clearly about the question: do not learn it
        String concept = e.title.trim();
        String source = e.origin + " › " + concept;
        Set<String> terms = new LinkedHashSet<>(searchWords(concept));
        terms.addAll(searchWords(question));
        List<String> related = new ArrayList<>();
        for (int i = 1; i < evidence.size(); i++) if (evidence.get(i).title != null && !evidence.get(i).title.equals(concept)) related.add(evidence.get(i).title);
        long now = clock.getAsLong();
        double confidence = Math.min(1, 0.5 + 0.5 * coverage);
        Db.Row old = db.first("SELECT * FROM acquired_knowledge WHERE concept = ? AND source_kind = ? AND state = 'active'", concept, kind);
        if (old != null) {
            String oldDate = old.str("source_date");
            boolean newer = e.asOf != null && (oldDate == null || e.asOf.compareTo(oldDate) > 0);
            if (!newer) {
                Set<String> all = new LinkedHashSet<>(Arrays.asList(old.str("terms").split(" ")));
                all.addAll(terms);
                db.update("UPDATE acquired_knowledge SET hits = hits + 1, checked = ?, terms = ? WHERE id = ?", now, String.join(" ", all), old.num("id"));
                return old.num("id");
            }
            db.update("UPDATE acquired_knowledge SET state = 'superseded' WHERE id = ?", old.num("id"));   // kept, not deleted
        }
        return db.insert("INSERT INTO acquired_knowledge(concept, terms, summary, source, source_kind, source_date, acquired, checked, evidence, confidence, related, hits, state) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", concept, String.join(" ", terms), summary(e.text), source, kind, e.asOf, now, now,
            Text.clip(e.text, MAX_EVIDENCE), confidence, String.join("; ", related), 0, "active");
    }

    /** The acquired entry that answers the question, or null. */
    public Entry lookup(String question) {
        List<String> q = KnowledgePacks.queryTerms(question);
        if (q.isEmpty()) return null;
        Entry best = null; double bestScore = 0;
        for (String t : q) {
            for (Db.Row r : db.query("SELECT * FROM acquired_knowledge WHERE state = 'active' AND (' ' || terms || ' ') LIKE ? LIMIT 20", "% " + t.replace("*", "") + "%")) {
                double c = coverage(q, r.str("terms") + " " + Text.fold(r.str("concept")));
                double s = c * (0.5 + 0.5 * r.dbl("confidence"));
                if (c >= MIN_COVERAGE && s > bestScore) { best = new Entry(r); bestScore = s; }
            }
        }
        if (best != null) db.update("UPDATE acquired_knowledge SET hits = hits + 1 WHERE id = ?", best.id);
        return best;
    }

    /** As evidence for the answer pipeline (cited with the original source and its date). */
    public static KnowledgeBase.Evidence asEvidence(Entry e) {
        String origin = e.source.contains(" › ") ? e.source.substring(0, e.source.indexOf(" › ")) : e.source;
        KnowledgeBase.Evidence x = KnowledgeBase.Evidence.fromPack(-e.id, e.concept, null, e.evidence, e.confidence, "conhecimento adquirido", origin, e.sourceDate, null);
        x.coverage = 1;
        return x;
    }

    public List<Entry> list(int limit) {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM acquired_knowledge WHERE state = 'active' ORDER BY checked DESC LIMIT ?", limit)) out.add(new Entry(r));
        return out;
    }

    public int count() { return (int) db.count("SELECT COUNT(*) FROM acquired_knowledge WHERE state = 'active'"); }

    /** The owner removes one entry (it is learned again only if asked again). */
    public int forget(long id) { return db.update("DELETE FROM acquired_knowledge WHERE id = ?", id); }

    // ---- internals ----

    /** The question's content words as written (folded), for storage and for an online query: no stopwords, no stems. */
    public static List<String> searchWords(String text) {
        List<String> out = new ArrayList<>();
        for (String w : Text.words(KnowledgePacks.FRAME_WORDS.matcher(text).replaceAll(" ")))
            if (!Lexical.terms(w).isEmpty() && !out.contains(w)) out.add(w);
        return out;
    }

    public static double coverage(List<String> q, String text) {
        if (q.isEmpty()) return 0;
        Set<String> have = new HashSet<>(Lexical.terms(text));
        int n = 0;
        for (String t : q) if (have.contains(t)) n++;
        return (double) n / q.size();
    }

    static String summary(String text) {
        String t = text.replaceAll("\\s+", " ").trim();
        int end = -1, sentences = 0;
        for (int i = 0; i < t.length() && sentences < 2; i++) if (t.charAt(i) == '.' && (i + 1 == t.length() || t.charAt(i + 1) == ' ')) { end = i + 1; sentences++; }
        return Text.clip(end > 0 ? t.substring(0, end) : t, MAX_SUMMARY);
    }
}
