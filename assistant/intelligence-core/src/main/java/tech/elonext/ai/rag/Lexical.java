package tech.elonext.ai.rag;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.nio.*;
import java.util.*;

/**
 * Okapi BM25 over an SQLite FTS4 table (FTS5 is not guaranteed in Android's SQLite). Candidates come
 * from MATCH with OR-ed terms; the score is computed from matchinfo('pcnalx') exactly as described
 * in the SQLite FTS3/4 documentation (k1 = 1.2, b = 0.75).
 */
public final class Lexical {
    private Lexical() {}

    private static final Set<String> STOP = new HashSet<>(Arrays.asList((
        "a o as os de do da dos das um uma uns umas e em no na nos nas para pra por com que qual quais quem como onde quando " +
        "meu minha meus minhas seu sua seus suas eu voce me te se ao aos isso esse essa este esta foi ser sao era tem ter ha " +
        "the of to and in is are what which who how me my your it this that sobre mais muito ja nao sim ou").split(" ")));

    /** FTS4 MATCH expression for a free-text query, or null when it has no searchable term. */
    public static String matchQuery(String text) {
        List<String> terms = terms(text);
        return terms.isEmpty() ? null : String.join(" OR ", terms);
    }

    /** Searchable terms of a query (stopwords removed, light prefix stemming), as FTS4 tokens. */
    public static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        for (String w : Text.words(text)) {
            if (STOP.contains(w) || w.length() < 2) continue;
            // Light stemming by prefix: "favorita" also finds "favorito", "favoritas".
            String t = w.length() >= 6 ? w.substring(0, w.length() - 2) + "*" : w.length() >= 4 ? w.substring(0, w.length() - 1) + "*" : w;
            if (!terms.contains(t)) terms.add(t);
        }
        return terms;
    }

    /**
     * Hits for an explicit MATCH expression (e.g. implicit AND of terms), scored by BM25. For large collections (knowledge
     * packs with millions of rows) where an OR of common terms would enumerate most of the index.
     */
    public static List<Hit> searchExpr(Db db, String ftsTable, String match, int limit) {
        List<Hit> hits = new ArrayList<>();
        for (Db.Row r : db.query("SELECT docid, matchinfo(" + ftsTable + ", 'pcnalx') AS mi FROM " + ftsTable + " WHERE " + ftsTable + " MATCH ? LIMIT 5000", match)) {
            byte[] mi = r.blob("mi");
            hits.add(new Hit(r.num("docid"), bm25(mi), matched(mi), phrases(mi)));
        }
        hits.sort((x, y) -> Double.compare(y.score, x.score));
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    public static final class Hit {
        public final long id; public final double score; public final int matched, terms;
        public Hit(long id, double score, int matched, int terms) { this.id = id; this.score = score; this.matched = matched; this.terms = terms; }
        /** Relevance gate independent of collection size: at least 2/3 of the query terms present (all of them for 1–2 terms). */
        public boolean covers() { return covers(0.67); }
        /** Looser gate for context retrieval (evidence goes to the model as labelled data, not as the answer). */
        public boolean covers(double ratio) { return matched >= Math.max(1, (int) Math.ceil(terms * ratio)); }
    }

    /** Ranked hits from an FTS4 table whose docid equals the owner row id. */
    public static List<Hit> search(Db db, String ftsTable, String query, int limit) {
        String match = matchQuery(query);
        if (match == null) return Collections.emptyList();
        List<Hit> hits = new ArrayList<>();
        for (Db.Row r : db.query("SELECT docid, matchinfo(" + ftsTable + ", 'pcnalx') AS mi FROM " + ftsTable + " WHERE " + ftsTable + " MATCH ? LIMIT 2000", match)) {
            byte[] mi = r.blob("mi");
            hits.add(new Hit(r.num("docid"), bm25(mi), matched(mi), phrases(mi)));
        }
        hits.sort((x, y) -> Double.compare(y.score, x.score));
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    static int phrases(byte[] blob) { return ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder()).getInt(0); }

    /** Number of query phrases present in this row (any column). */
    static int matched(byte[] blob) {
        IntBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder()).asIntBuffer();
        int p = b.get(0), c = b.get(1), n = 0;
        for (int ph = 0; ph < p; ph++) {
            for (int col = 0; col < c; col++) if (b.get(3 + 2 * c + 3 * (col + ph * c)) > 0) { n++; break; }
        }
        return n;
    }

    static double bm25(byte[] blob) {
        IntBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder()).asIntBuffer();
        int p = b.get(0), c = b.get(1);
        long n = b.get(2) & 0xffffffffL;
        double k1 = 1.2, bb = 0.75, score = 0;
        for (int col = 0; col < c; col++) {
            double avg = Math.max(1, b.get(3 + col));
            double len = b.get(3 + c + col);
            for (int ph = 0; ph < p; ph++) {
                int base = 3 + 2 * c + 3 * (col + ph * c);
                double tf = b.get(base);
                double df = b.get(base + 2);
                if (tf == 0) continue;
                double idf = Math.log((n - df + 0.5) / (df + 0.5) + 1.0);
                score += idf * (tf * (k1 + 1)) / (tf + k1 * (1 - bb + bb * len / avg));
            }
        }
        return score;
    }

    /**
     * Query expansion by pseudo-relevance feedback (RM3-style, Lavrenko & Croft 2001, simplified): content words that
     * recur in at least two of the first-pass results and are absent from the query. Generic (no hand-written synonym
     * list), so it cannot be tuned to a test set; it only adds recall, the reranker decides relevance afterwards.
     */
    public static List<String> expansionTerms(String query, List<String> topTexts, int max) {
        Set<String> q = new HashSet<>(Text.words(query));
        Map<String, Integer> docs = new HashMap<>();
        for (String t : topTexts) {
            Set<String> seen = new HashSet<>();
            for (String w : Text.words(t)) if (w.length() >= 4 && !STOP.contains(w) && !q.contains(w) && !w.matches("\\d+") && seen.add(w)) docs.merge(w, 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> e = new ArrayList<>(docs.entrySet());
        e.removeIf(x -> x.getValue() < 2);
        e.sort((a, b) -> b.getValue() != a.getValue().intValue() ? b.getValue() - a.getValue() : b.getKey().length() - a.getKey().length());
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> x : e) { if (out.size() >= max) break; out.add(x.getKey()); }
        return out;
    }
}
