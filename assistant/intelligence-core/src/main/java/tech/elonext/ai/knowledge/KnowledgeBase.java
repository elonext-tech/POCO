package tech.elonext.ai.knowledge;

import tech.elonext.ai.rag.*;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Offline library (MASTER §19): imports documents with SHA-256 deduplication, structure-aware chunks,
 * FTS4 + vectors, and answers with source attribution (title, section, page). When nothing passes the
 * relevance gate it returns no evidence, so the orchestrator says it does not know instead of inventing.
 */
public final class KnowledgeBase {
    private final Db db;
    private final LongSupplier clock;
    private final VectorStore vectors;
    private final DocumentParser parser = new DocumentParser();
    // Child chunks (~800 chars) are what is indexed and reranked (the cross-encoder reads ≤ 256 tokens, so a chunk this
    // size is read whole); generation receives the parent window around the hit (parent()).
    private final Chunker chunker = new Chunker(800, 120);
    private volatile Embedder embedder;

    public KnowledgeBase(Db db, LongSupplier clock) { this.db = db; this.clock = clock; this.vectors = new VectorStore(db); }

    public void setEmbedder(Embedder e) { embedder = e; }

    private volatile Reranker reranker;

    /** Second-stage cross-encoder (opened per query, closed after); null keeps the RRF order and the fixed gates. */
    public void setReranker(Reranker r) { reranker = r; }
    /** The longest the reranker may take in one search (T67); over it, the fused order stands. No limit by default. */
    public void setRerankLimit(long ms) { rerankMs = ms; }
    private volatile long rerankMs = Long.MAX_VALUE;
    public Reranker reranker() { return reranker; }

    private volatile boolean expansion;

    /** Pseudo-relevance-feedback query expansion as a third ranked list in the fusion (off by default; see RAG_BENCHMARK.md). */
    public void setQueryExpansion(boolean on) { expansion = on; }

    /** Diagnostics of the last search (stage timings, candidates), for benchmarks and the Library screen. */
    public volatile String lastSearch = "";

    public static final class Imported {
        public final long id; public final boolean duplicate; public final int chunks; public final String title;
        /** For a new version of an existing document: chunks kept unchanged, and the version number. */
        public int reused, version = 1;
        Imported(long id, boolean d, int c, String t) { this.id = id; duplicate = d; chunks = c; title = t; }
    }

    public Imported importDocument(String name, byte[] data, String source, String topic, String license) throws Exception {
        String sha = sha256(data);
        Db.Row dup = db.first("SELECT id, title FROM documents WHERE sha256 = ?", sha);
        if (dup != null) return new Imported(dup.num("id"), true, 0, dup.str("title"));
        return store(parser.parse(name, data), sha, data.length, source, topic, license);
    }

    /** True when a file with these bytes is already in the library (checked before an expensive OCR). */
    public Imported existing(byte[] data) throws Exception {
        Db.Row dup = db.first("SELECT id, title FROM documents WHERE sha256 = ?", sha256(data));
        return dup == null ? null : new Imported(dup.num("id"), true, 0, dup.str("title"));
    }

    /** Imports a document already read elsewhere (PDF or image, page by page, with OCR where needed). */
    public Imported importParsed(DocumentParser.Parsed p, byte[] data, String source, String topic, String license) throws Exception {
        Imported dup = existing(data);
        return dup != null ? dup : store(p, sha256(data), data.length, source, topic, license);
    }

    private Imported store(DocumentParser.Parsed p, String sha, long bytes, String source, String topic, String license) throws Exception {
        List<Chunker.Chunk> chunks = chunker.split(p.sections);
        if (chunks.isEmpty()) throw new IllegalArgumentException("documento sem texto extraível");
        long now = clock.getAsLong();
        Db.Row previous = db.first("SELECT id FROM documents WHERE title = ? AND mime = ? ORDER BY updated DESC LIMIT 1", p.title, p.mime);
        if (previous != null) return newVersion(previous.num("id"), p, chunks, sha, bytes, now);
        long id = db.transaction(() -> {
            long doc = db.insert("INSERT INTO documents(title, source, mime, sha256, bytes, topic, license, imported, updated) VALUES (?,?,?,?,?,?,?,?,?)",
                p.title, source, p.mime, sha, bytes, topic, license, now, now);
            int ord = 0;
            for (Chunker.Chunk c : chunks) {
                long cid = db.insert("INSERT INTO document_chunks(document, ord, heading, text, page) VALUES (?,?,?,?,?)", doc, ord++, c.heading, c.text, c.page);
                db.insert("INSERT INTO chunk_fts(docid, text) VALUES (?,?)", cid, (c.heading == null ? "" : c.heading + "\n") + c.text);
            }
            return doc;
        });
        indexPending(200);
        return new Imported(id, false, chunks.size(), p.title);
    }

    /**
     * Incremental update: a file with the same title and format but new bytes becomes a new version of that
     * document. Chunks whose text did not change are kept (with their vectors, so nothing is embedded again);
     * changed and new ones are inserted, vanished ones removed.
     */
    private Imported newVersion(long doc, DocumentParser.Parsed p, List<Chunker.Chunk> chunks, String sha, long bytes, long now) throws Exception {
        int[] kept = {0};
        db.transaction(() -> {
            Map<String, List<Long>> old = new HashMap<>();
            for (Db.Row r : db.query("SELECT id, heading, text, page FROM document_chunks WHERE document = ?", doc))
                old.computeIfAbsent(r.str("heading") + "\u0000" + r.str("text") + "\u0000" + r.get("page"), k -> new ArrayList<>()).add(r.num("id"));
            int ord = 0;
            for (Chunker.Chunk c : chunks) {
                List<Long> same = old.get(c.heading + "\u0000" + c.text + "\u0000" + c.page);
                if (same != null && !same.isEmpty()) {
                    db.exec("UPDATE document_chunks SET ord = ? WHERE id = ?", ord++, same.remove(0));
                    kept[0]++;
                } else {
                    long cid = db.insert("INSERT INTO document_chunks(document, ord, heading, text, page) VALUES (?,?,?,?,?)", doc, ord++, c.heading, c.text, c.page);
                    db.insert("INSERT INTO chunk_fts(docid, text) VALUES (?,?)", cid, (c.heading == null ? "" : c.heading + "\n") + c.text);
                }
            }
            for (List<Long> gone : old.values()) for (long cid : gone) {
                db.exec("DELETE FROM chunk_fts WHERE docid = ?", cid);
                vectors.remove("chunk", cid);
                db.exec("DELETE FROM document_chunks WHERE id = ?", cid);
            }
            db.exec("UPDATE documents SET sha256 = ?, bytes = ?, updated = ?, version = version + 1 WHERE id = ?", sha, bytes, now, doc);
            return doc;
        });
        indexPending(200);
        Imported i = new Imported(doc, false, chunks.size(), p.title);
        i.reused = kept[0];
        i.version = (int) db.first("SELECT version FROM documents WHERE id = ?", doc).num("version");
        return i;
    }

    /** The stored text of a document as sections again (for reports and comparisons without the original file). */
    public DocumentParser.Parsed parsed(long documentId) {
        Db.Row d = db.first("SELECT title, mime FROM documents WHERE id = ?", documentId);
        if (d == null) return null;
        List<DocumentParser.Section> s = new ArrayList<>();
        for (Db.Row r : db.query("SELECT heading, text, page FROM document_chunks WHERE document = ? ORDER BY ord", documentId)) {
            Object page = r.get("page");
            s.add(new DocumentParser.Section(r.str("heading"), r.str("text"), page == null ? null : ((Number) page).intValue()));
        }
        return new DocumentParser.Parsed(d.str("title"), d.str("mime"), s);
    }

    /** An answer taken from the library's own sentences, with where each came from. */
    public static final class Answer {
        public final List<String> sentences = new ArrayList<>(), citations = new ArrayList<>();
        public boolean abstained() { return sentences.isEmpty(); }
        public String text() {
            if (abstained()) return "Não encontrei isso nos documentos da biblioteca.";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < sentences.size(); i++) b.append(sentences.get(i)).append(" [").append(citations.get(i)).append("]\n");
            return b.toString().trim();
        }
    }

    /**
     * Extractive answer: the sentences of the retrieved chunks that share the most content words with the question
     * (at least half of them, and two when the question has two or more). Below that it abstains instead of guessing.
     */
    public Answer answer(String question, int maxSentences) {
        Answer a = new Answer();
        java.util.Set<String> q = new java.util.HashSet<>(DocumentIntelligence.words(question));
        if (q.isEmpty()) return a;
        List<Object[]> scored = new ArrayList<>();
        for (Evidence e : search(question, 4)) {
            DocumentParser.Parsed one = new DocumentParser.Parsed(e.title, "", java.util.Collections.singletonList(new DocumentParser.Section(e.heading, e.text, e.page)));
            for (DocumentIntelligence.Sentence s : DocumentIntelligence.sentences(one)) {
                java.util.Set<String> w = new java.util.HashSet<>(DocumentIntelligence.words(s.text));
                w.retainAll(q);
                double cover = (double) w.size() / q.size();
                if (cover >= 0.5 && w.size() >= Math.min(2, q.size()) && !tech.elonext.ai.security.InjectionGuard.suspicious(s.text))
                    scored.add(new Object[] {cover + e.score, s.text, e.citation()});
            }
        }
        scored.sort((x, y) -> Double.compare((Double) y[0], (Double) x[0]));
        for (Object[] x : scored) {
            if (a.sentences.contains((String) x[1])) continue;
            a.sentences.add((String) x[1]);
            a.citations.add((String) x[2]);
            if (a.sentences.size() >= maxSentences) break;
        }
        return a;
    }

    public int indexPending(int max) { return indexPending(max, () -> true); }

    /** @param mayContinue asked before each chunk (e.g. the Arbiter): false stops, the rest is indexed later */
    public int indexPending(int max, java.util.function.BooleanSupplier mayContinue) {
        Embedder e = embedder;
        if (e == null) return 0;
        int n = 0;
        for (long cid : vectors.missing("document_chunks", "chunk", e.modelId(), "1=1")) {
            if (n >= max || !mayContinue.getAsBoolean()) break;
            Db.Row r = db.first("SELECT heading, text FROM document_chunks WHERE id = ?", cid);
            try {
                vectors.put("chunk", cid, e.modelId(), e.embedDocument((r.str("heading") == null ? "" : r.str("heading") + ": ") + r.str("text")));
                n++;
            } catch (Exception x) { break; }
        }
        return n;
    }

    public boolean remove(long documentId) {
        return db.transaction(() -> {
            for (Db.Row r : db.query("SELECT id FROM document_chunks WHERE document = ?", documentId)) {
                db.exec("DELETE FROM chunk_fts WHERE docid = ?", r.num("id"));
                vectors.remove("chunk", r.num("id"));
            }
            db.exec("DELETE FROM document_chunks WHERE document = ?", documentId);
            return db.update("DELETE FROM documents WHERE id = ?", documentId) > 0;
        });
    }

    public static final class Evidence {
        public final long chunk; public final String title, heading, text; public final Integer page; public final double score; public final String via;
        /** For passages from an offline knowledge pack: pack title, snapshot date (yyyy-MM-dd) and license; null for the own library. */
        public String origin, asOf, license;
        /** The day the owner's document came into the library, or was last updated there (yyyy-MM-dd). */
        public String added;
        /** Share of the query terms the passage contains (packs, lexical gate without reranker). */
        public double coverage;
        /** Text pack topics (IA PRO): the topic answers this question by itself; and its domain id. */
        public boolean direct;
        public String domain;
        Evidence(long c, String t, String h, String x, Integer p, double s, String v) { chunk = c; title = t; heading = h; text = x; page = p; score = s; via = v; }

        /** A passage from an offline knowledge pack (not a chunk of this library). */
        public static Evidence fromPack(long chunk, String article, String heading, String text, double score, String via, String origin, String asOf, String license) {
            Evidence e = new Evidence(chunk, article, heading, text, null, score, via);
            e.origin = origin; e.asOf = asOf; e.license = license;
            return e;
        }

        public boolean fromPack() { return origin != null; }

        public String citation() {
            if (origin != null) return origin + " › " + title + (asOf == null ? "" : ", versão de " + asOf) + (license == null ? "" : " (" + license + ")");
            return title + (heading == null ? "" : " › " + heading) + (page == null ? "" : ", p. " + page);
        }
    }

    /**
     * Parent-child retrieval: the hit (child chunk) widened with its neighbours in the same document and section,
     * up to maxChars, for the generation context. The overlap the chunker repeats between neighbours is removed.
     */
    public String parent(Evidence e, int maxChars) {
        if (e.fromPack()) return e.text; // pack passages are already self-contained chunks of their article
        Db.Row c = db.first("SELECT document, ord, heading FROM document_chunks WHERE id = ?", e.chunk);
        if (c == null) return e.text;
        long doc = c.num("document"), ord = c.num("ord");
        String heading = c.str("heading");
        LinkedList<String> window = new LinkedList<>();
        window.add(e.text);
        long lo = ord, hi = ord;
        for (boolean grew = true; grew; ) {
            grew = false;
            Db.Row n = db.first("SELECT heading, text FROM document_chunks WHERE document = ? AND ord = ?", doc, hi + 1);
            if (n != null && Objects.equals(heading, n.str("heading"))) {
                window.addLast(n.str("text"));
                if (join(window).length() <= maxChars) { hi++; grew = true; } else window.removeLast();
            }
            Db.Row p = db.first("SELECT heading, text FROM document_chunks WHERE document = ? AND ord = ?", doc, lo - 1);
            if (p != null && Objects.equals(heading, p.str("heading"))) {
                window.addFirst(p.str("text"));
                if (join(window).length() <= maxChars) { lo--; grew = true; } else window.removeFirst();
            }
        }
        return join(window);
    }

    private static String join(List<String> window) {
        StringBuilder out = new StringBuilder(window.get(0));
        for (int i = 1; i < window.size(); i++) out.append('\n').append(dropOverlap(window.get(i - 1), window.get(i)));
        return out.toString();
    }

    /** Text of b without the prefix it repeats from the end of a (chunk overlap). */
    static String dropOverlap(String a, String b) {
        for (int len = Math.min(Math.min(a.length(), b.length()), 400); len >= 20; len--)
            if (a.endsWith(b.substring(0, len))) return b.substring(len).trim();
        return b;
    }

    /** Metadata filter: restrict a search to a document, a title fragment, a topic and/or a page range. Null fields do not filter. */
    public static final class Filter {
        public Long document; public String title, topic; public Integer fromPage, toPage;
        public Filter document(long id) { document = id; return this; }
        public Filter title(String t) { title = t; return this; }
        public Filter topic(String t) { topic = t; return this; }
        public Filter pages(int from, int to) { fromPage = from; toPage = to; return this; }
        boolean accepts(Db.Row r) {
            if (document != null && r.num("document") != document) return false;
            if (title != null && !Text.fold(r.str("title")).contains(Text.fold(title))) return false;
            if (topic != null && (r.str("topic") == null || !Text.fold(r.str("topic")).equals(Text.fold(topic)))) return false;
            Object pg = r.get("page");
            if ((fromPage != null || toPage != null) && pg == null) return false;
            int p = pg == null ? 0 : ((Number) pg).intValue();
            return (fromPage == null || p >= fromPage) && (toPage == null || p <= toPage);
        }
    }

    /** Candidates sent to the cross-encoder: wider gates than without it, because the reranker does the abstaining. */
    static final int RERANK_CANDIDATES = 16;

    public List<Evidence> search(String query, int k) { return search(query, k, null); }

    /**
     * Hybrid retrieval: BM25 (FTS4) and vectors fused by RRF, then, when a reranker is set, the top candidates are
     * scored jointly with the question by the cross-encoder and those below its calibrated threshold are dropped
     * (abstention). Without a reranker, or if it fails, the RRF order with the fixed relevance gates stands.
     */
    public List<Evidence> search(String query, int k, Filter filter) { return search(query, k, filter, reranker); }

    private List<Evidence> search(String query, int k, Filter filter, Reranker rr) {
        long t0 = System.nanoTime();
        double lexRatio = rr == null ? 0.5 : 0.34, minCos = rr == null ? 0.5 : 0.40;
        int pool = filter == null ? 30 : 200;
        List<Long> lexIds = new ArrayList<>();
        Map<Long, String> via = new HashMap<>();
        for (Lexical.Hit h : Lexical.search(db, "chunk_fts", query, pool)) if (h.covers(lexRatio)) { lexIds.add(h.id); via.put(h.id, "bm25"); }
        List<Long> vecIds = new ArrayList<>();
        Embedder e = embedder;
        if (e != null) {
            try {
                for (VectorStore.Hit h : vectors.nearest("chunk", e.modelId(), e.embedQuery(query), pool, minCos)) { vecIds.add(h.id); via.merge(h.id, "vetor", (a, b) -> a + "+" + b); }
            } catch (Exception ignored) { }
        }
        List<Long> prfIds = new ArrayList<>();
        if (expansion) {
            List<String> top = new ArrayList<>();
            List<Long> seeds = new ArrayList<>(lexIds.subList(0, Math.min(3, lexIds.size())));
            for (Long v : vecIds) if (seeds.size() < 5 && !seeds.contains(v)) seeds.add(v);
            for (Long id : seeds) { Db.Row r = db.first("SELECT text FROM document_chunks WHERE id = ?", id); if (r != null) top.add(r.str("text")); }
            List<String> extra = Lexical.expansionTerms(query, top, 4);
            if (!extra.isEmpty())
                for (Lexical.Hit h : Lexical.search(db, "chunk_fts", query + " " + String.join(" ", extra), pool)) if (h.covers(lexRatio)) { prfIds.add(h.id); via.merge(h.id, "expansão", (a, b) -> a + "+" + b); }
        }
        long t1 = System.nanoTime();
        List<Evidence> fused = new ArrayList<>();
        int want = rr == null ? k : Math.max(k, RERANK_CANDIDATES);
        for (Map.Entry<Long, Double> x : Fusion.rrf(Arrays.asList(lexIds, vecIds, prfIds), 60).entrySet()) {
            Db.Row r = db.first("SELECT c.id, c.document, c.heading, c.text, c.page, d.title, d.topic, d.updated FROM document_chunks c JOIN documents d ON d.id = c.document WHERE c.id = ?", x.getKey());
            if (r == null || (filter != null && !filter.accepts(r))) continue;
            Object page = r.get("page");
            fused.add(new Evidence(r.num("id"), r.str("title"), r.str("heading"), r.str("text"), page == null ? null : ((Number) page).intValue(), x.getValue(), via.get(x.getKey())));
            fused.get(fused.size() - 1).added = java.time.Instant.ofEpochMilli(r.num("updated")).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
            if (fused.size() >= want) break;
        }
        String diag = String.format(Locale.ROOT, "candidatos %d (bm25 %d, vetor %d) em %d ms", fused.size(), lexIds.size(), vecIds.size(), (t1 - t0) / 1_000_000);
        if (rr == null || fused.isEmpty()) {
            lastSearch = diag;
            return fused.size() > k ? new ArrayList<>(fused.subList(0, k)) : fused;
        }
        try {
            List<String> texts = new ArrayList<>();
            for (Evidence ev : fused) texts.add((ev.heading == null ? "" : ev.heading + ": ") + ev.text);
            float[] logits = rr.score(query, texts, rerankMs);
            List<Evidence> out = new ArrayList<>();
            for (int i = 0; i < fused.size(); i++) {
                Evidence ev = fused.get(i);
                if (logits[i] < 0) continue;
                Evidence kept = new Evidence(ev.chunk, ev.title, ev.heading, ev.text, ev.page, logits[i], ev.via + "+reranker");
                kept.added = ev.added;
                out.add(kept);
            }
            out.sort((a, b) -> Double.compare(b.score, a.score));
            lastSearch = diag + String.format(Locale.ROOT, "; reranker %s: %d aprovados em %d ms", rr.modelId(), out.size(), (System.nanoTime() - t1) / 1_000_000);
            return out.size() > k ? new ArrayList<>(out.subList(0, k)) : out;
        } catch (Exception x) {
            // Reranker unavailable (not installed, refused by the governor, failed): fixed gates, RRF order.
            List<Evidence> plain = search(query, k, filter, null);
            lastSearch = diag + "; reranker indisponível (" + x.getMessage() + "), ordem RRF";
            return plain;
        }
    }

    public List<String> documents() {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT d.id, d.title, d.mime, d.bytes, (SELECT COUNT(*) FROM document_chunks c WHERE c.document = d.id) AS n FROM documents d ORDER BY d.imported DESC"))
            out.add(r.num("id") + "\t" + r.str("title") + "\t" + r.num("n") + " trechos\t" + r.num("bytes") / 1024 + " KB");
        return out;
    }

    /** The document of a topic that came in last, or -1. */
    public long latest(String topic) {
        Db.Row r = db.first("SELECT id FROM documents WHERE topic = ? ORDER BY imported DESC, id DESC", topic);
        return r == null ? -1 : r.num("id");
    }

    public long count() { return db.count("SELECT COUNT(*) FROM documents"); }

    static String sha256(byte[] d) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(d);
        StringBuilder b = new StringBuilder();
        for (byte x : h) b.append(String.format("%02x", x));
        return b.toString();
    }

    static String preview(String s) { return Text.clip(s.replace('\n', ' '), 280); }
}
