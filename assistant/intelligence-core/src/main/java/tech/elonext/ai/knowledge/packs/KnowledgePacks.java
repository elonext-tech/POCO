package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.rag.Embedder;
import tech.elonext.ai.rag.Fusion;
import tech.elonext.ai.rag.Lexical;
import tech.elonext.ai.rag.Reranker;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Installed offline knowledge packs (each its own read-only SQLite file built by {@link PackBuilder}). Searched after
 * the user's own library; every passage carries its pack, snapshot date and license so the answer can say where it
 * comes from and how old it is ({@link KnowledgeStatus}).
 */
public final class KnowledgePacks {
    public static final class Pack {
        public final String id, title, source, license, snapshot, language;
        public final long articles, chunks;
        /** The pack has the exact-title index (built by 0.4.0, or added by "Reparar índice"). */
        public final boolean titleIndex;
        /** The pack states domains and other questions for its articles ({@link TextPack}). */
        public final boolean topics;
        /**
         * Catalog "match": "all": every question word must be in the passage (no all-but-one fallback, no single-term route).
         * For collections of primary texts (Wikisource: poems, letters, old laws) where a passage with most of the words
         * is usually about something else.
         */
        public final boolean allTerms;
        /** Catalog "cue": searched only for questions of its field; null = every question. */
        public final java.util.regex.Pattern cue;
        final Db db;
        private Set<String> vocabulary;
        Pack(Db db) {
            this.db = db;
            id = PackBuilder.get(db, "id"); title = or(PackBuilder.get(db, "title"), id); source = or(PackBuilder.get(db, "source"), "");
            license = or(PackBuilder.get(db, "license"), ""); snapshot = PackBuilder.get(db, "snapshot"); language = or(PackBuilder.get(db, "language"), "");
            articles = parse(PackBuilder.get(db, "articles")); chunks = parse(PackBuilder.get(db, "chunks"));
            topics = PackBuilder.hasTopics(db);
            allTerms = "all".equals(PackBuilder.get(db, "match"));
            String c = PackBuilder.get(db, "cue");
            java.util.regex.Pattern pc = null;
            try { pc = c == null || c.isEmpty() ? null : java.util.regex.Pattern.compile(c); } catch (RuntimeException bad) { pc = java.util.regex.Pattern.compile("(?!)"); }   // unreadable: never searched
            cue = pc;
            titleIndex = db.first("SELECT COUNT(*) AS n FROM sqlite_master WHERE type = 'index' AND name IN ('articles_title', 'chunks_article')").num("n") == 2;
        }
        /** Words of the titles and questions of a text pack, to notice spelling slips; empty for encyclopedic packs. */
        synchronized Set<String> vocabulary() {
            if (vocabulary == null) {
                vocabulary = new HashSet<>();
                if (topics) for (Db.Row r : db.query("SELECT a.title, t.aliases FROM topics t JOIN articles a ON a.id = t.article LIMIT 20000"))
                    vocabulary.addAll(Text.words(r.str("title") + " " + r.str("aliases")));
            }
            return vocabulary;
        }
        /** Domain id → name and number of topics, as this pack declares them. */
        public Map<String, String> domains() {
            Map<String, String> m = new TreeMap<>();
            if (topics) for (Db.Row r : db.query("SELECT domain, MIN(name) AS name, COUNT(*) AS n FROM topics GROUP BY domain")) m.put(r.str("domain"), r.str("name") + " (" + r.num("n") + ")");
            return m;
        }
        @Override public String toString() { return title + " (" + articles + " artigos, versão de " + snapshot + ", " + license + ")"; }
        private static String or(String a, String b) { return a == null ? b : a; }
        private static long parse(String s) { try { return s == null ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; } }
    }

    /** Restricts a search to some packs (by id), a language and/or a domain of the text packs. Null fields do not filter. */
    public static final class Filter {
        public Set<String> packs; public String language, domain;
        public Filter pack(String... ids) { packs = new HashSet<>(Arrays.asList(ids)); return this; }
        public Filter language(String code) { language = code; return this; }
        public Filter domain(String id) { domain = id; return this; }
        boolean accepts(Pack p) {
            return (packs == null || packs.contains(p.id)) && (language == null || p.language.isEmpty() || code(p.language).equals(code(language)))
                && (domain == null || p.topics && p.domains().containsKey(domain));
        }
        /** "por", "pt" and "pt-BR" are one language. */
        private static String code(String l) {
            String x = l.toLowerCase(Locale.ROOT).replaceAll("[-_].*", "");
            return x.equals("por") ? "pt" : x.equals("eng") ? "en" : x.equals("spa") ? "es" : x;
        }
    }

    private List<Pack> list(Filter f) { List<Pack> l = list(); if (f != null) l.removeIf(p -> !f.accepts(p)); return l; }

    private static final java.util.regex.Pattern NAMED = java.util.regex.Pattern.compile(
        "^(?:segundo|conforme|de acordo com|consult[ae]|procur[ae]|pesquis[ae])?\\s*(?:na|no|a|o) (?:pacote )?(.{3,60}?)(?:,| e me (?:diga|diz|responda)|:) (.{4,})$|^(.{4,}?) (?:segundo|conforme|de acordo com|n)\\s?(?:a|o) (?:pacote )?(.{3,60}?)$");

    /** "segundo a wikipédia, o que é …": {the pack's id, the question without the pack}, or null when no installed pack is named. */
    public String[] named(String question) {
        java.util.regex.Matcher m = NAMED.matcher(Text.foldSameLength(question).replaceAll("[?!.]+$", ""));
        if (!m.matches()) return null;
        int name = m.group(1) != null ? 1 : 4, rest = name == 1 ? 2 : 3;
        String wanted = titleKey(m.group(name));
        for (Pack p : list()) {
            String t = " " + titleKey(p.title) + " ";
            if (t.contains(" " + wanted + " ") || titleKey(p.id).equals(wanted)) return new String[] {p.id, question.substring(m.start(rest), m.end(rest)).trim()};
        }
        return null;
    }

    private final List<Pack> packs = new ArrayList<>();
    private volatile Reranker reranker;
    public volatile String lastSearch = "";

    /** Adds a pack; refuses one whose build is incomplete or whose format is unknown. */
    public synchronized Pack add(Db db) {
        if (!"complete".equals(PackBuilder.get(db, "state"))) throw new IllegalArgumentException("pacote incompleto");
        if (!String.valueOf(PackBuilder.FORMAT).equals(PackBuilder.get(db, "format"))) throw new IllegalArgumentException("formato de pacote desconhecido");
        Pack p = new Pack(db);
        packs.removeIf(x -> x.id.equals(p.id));
        packs.add(p);
        return p;
    }

    public synchronized void remove(String id) { packs.removeIf(x -> x.id.equals(id)); }
    public synchronized List<Pack> list() { return new ArrayList<>(packs); }
    public boolean isEmpty() { return packs.isEmpty(); }
    public void setReranker(Reranker r) { reranker = r; }

    private volatile Embedder embedder;
    private volatile long semanticBudgetMs = SEMANTIC_BUDGET_MS;
    private volatile double minCos = MIN_COS;

    /**
     * Semantic stage over the candidates (EmbeddingGemma in the app, loaded on demand): only the BM25 candidates of each
     * query are embedded, within a time budget, so there is no vector index of millions of passages on the phone. Null
     * turns it off and leaves the lexical search exactly as it was.
     */
    public void setEmbedder(Embedder e) { setEmbedder(e, SEMANTIC_BUDGET_MS); }
    public void setEmbedder(Embedder e, long budgetMs) { embedder = e; semanticBudgetMs = budgetMs; }

    /**
     * Cosine a passage found only through the semantic route needs, against the question and against every question
     * word it lacks. The value the own library uses without a reranker (KnowledgeBase: 0.5, 0.40 with one), taken
     * as is: not calibrated for the packs nor for the per-word gate, never tuned on the blind or independent sets.
     */
    public void setMinCosine(double c) { minCos = c; }

    /**
     * Time one search may take in all (T67): the alternatives, the embeddings and the reranker of a phone with gigabytes of
     * packs added up to many seconds before the first word of an answer. When it is over, what was found so far stands.
     * No limit by default.
     */
    public void setTimeLimit(long ms) { limitMs = ms; }
    private volatile long limitMs = Long.MAX_VALUE;
    /** System.nanoTime() at which the search of this thread must stop. */
    private final ThreadLocal<Long> stopAt = new ThreadLocal<>();
    private long leftMs() { Long s = stopAt.get(); return s == null ? Long.MAX_VALUE : (s - System.nanoTime()) / 1_000_000; }

    static final long SEMANTIC_BUDGET_MS = 1500;
    /** Passages reranked when the search has a time limit: the best of the fused order. */
    static final int RERANK_LIMITED = 8;
    static final double MIN_COS = 0.5;
    /** Passages embedded per query at most (lexical order), and single-term candidates per term in the relaxed route. */
    static final int SEMANTIC_TOP = 24, TERM_HITS = 12, TERM_MAX = 4;

    /** Passage vectors already computed (model, pack, chunk), so a repeated or related question costs no new embedding. */
    private final Map<String, float[]> vectors = new LinkedHashMap<String, float[]>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, float[]> e) { return size() > 512; }
    };

    static final int CANDIDATES = 16, PER_ARTICLE = 2;

    /**
     * Lexical retrieval tuned for millions of rows: all terms (AND), then all-but-one terms when that finds too little;
     * never a bare OR scan. Then the reranker (if available) keeps passages above its calibrated threshold; without it,
     * a passage must contain at least 60 % of the query terms (2 of 3, 3 of 4, all of 1–2).
     */
    /**
     * Words that frame a question but are rarely in the answer ("como funciona a gravidade?" → gravidade). 0.6.0: with
     * them, the all-terms search needed "funciona" in the article and found nothing for two-term questions.
     */
    public static final java.util.regex.Pattern FRAME_WORDS = java.util.regex.Pattern.compile(
        "(?iu)\\b(funciona|funcionam|significa|significam|serve|servem|explique|explica|explicar|defina|define|definição|definicao|diferença|diferenca|"
        + "acontece|ocorre|existe|existem|chamado|chamada|chama|exatamente|basicamente|resumo|resuma)\\b");

    /** Query terms without the question frame, or all terms when nothing else would remain. */
    public static List<String> queryTerms(String query) {
        List<String> all = Lexical.terms(query);
        List<String> content = Lexical.terms(FRAME_WORDS.matcher(query).replaceAll(" "));
        return content.isEmpty() ? all : content;
    }

    /**
     * The question as asked; when nothing passes the gate, the alternatives of {@link QueryPlan} (spelling, synonyms) and
     * the two sides of a comparison. "Nothing found" is said only after all of them.
     */
    public List<Evidence> search(String query, int k) { return search(query, k, null); }

    public List<Evidence> search(String query, int k, Filter filter) {
        long limit = limitMs;
        if (limit == Long.MAX_VALUE) return searchAll(query, k, filter);
        stopAt.set(System.nanoTime() + limit * 1_000_000L);
        try { return searchAll(query, k, filter); } finally { stopAt.remove(); }
    }

    private List<Evidence> searchAll(String query, int k, Filter filter) {
        List<Evidence> out = search1(query, k, query, false, filter);
        String[] sides = QueryPlan.sides(query);
        if (sides != null && out.size() < 2) {
            List<Evidence> both = new ArrayList<>(out);
            for (String s : sides) for (Evidence e : search1(s, 1, s, false, filter)) if (!sameChunk(both, e)) both.add(e);
            if (both.size() > out.size()) { lastSearch += "; comparação separada em 2 buscas"; return both.size() > k ? new ArrayList<>(both.subList(0, k)) : both; }
        }
        double cover = bestCoverage(out);
        if (cover >= 1) return out;
        // Nothing, or only passages that lack some of the question's words: an alternative reading (spelling, synonyms)
        // whose passages hold more of its own words is preferred; ties keep the question as asked.
        String asked = lastSearch;
        Set<String> vocabulary = new HashSet<>();
        for (Pack p : list(filter)) vocabulary.addAll(p.vocabulary());
        int tried = 0;
        for (String alt : QueryPlan.alternatives(query, vocabulary)) {
            if (leftMs() <= 0) { lastSearch += "; tempo esgotado"; break; }
            tried++;
            List<Evidence> a = search1(alt, k, query, false, filter);
            if (!a.isEmpty() && bestCoverage(a) > cover) {
                lastSearch += "; achado com a " + tried + "ª consulta alternativa" + (out.isEmpty() ? "" : " (cobre mais palavras que a pergunta como feita)");
                return a;
            }
        }
        if (!out.isEmpty()) { lastSearch = asked; return out; }
        String alts = tried > 0 ? "; " + tried + " consultas alternativas sem resultado" : "";
        // Last: passages that have only part of the question's words, admitted only by the semantic gates (never without an embedder).
        if (embedder != null && leftMs() > 0) out = search1(query, k, query, true, filter);
        lastSearch += alts;
        return out;
    }

    /** Topics of the text packs (the built-in knowledge and imported ones) that match the question, best first. */
    public List<Evidence> topics(String question, int k) { return topics(question, k, null); }

    public List<Evidence> topics(String question, int k, Filter filter) {
        List<Evidence> out = new ArrayList<>();
        String domain = filter == null ? null : filter.domain;
        for (Pack p : list(filter)) {
            if (!p.topics) continue;
            for (Topics.Match m : Topics.find(p, question, domain == null ? k : 60)) if (domain == null || domain.equals(m.domain))
                try { out.add(Topics.evidence(p, m)); } catch (java.io.IOException ignored) { }
        }
        String[] sides = out.isEmpty() || !out.get(0).direct ? QueryPlan.sides(question) : null;
        if (sides != null) for (String s : sides) for (Pack p : list(filter)) if (p.topics) for (Topics.Match m : Topics.find(p, s, 1)) {
            boolean dup = !m.direct || domain != null && !domain.equals(m.domain);
            for (Evidence e : out) dup |= e.title.equals(m.title);
            if (!dup) try { Evidence e = Topics.evidence(p, m); e.direct = false; out.add(e); } catch (java.io.IOException ignored) { }
        }
        out.sort((a, b) -> Double.compare(b.score, a.score));
        return out.size() > k ? new ArrayList<>(out.subList(0, k)) : out;
    }

    /** True when some pack besides the built-in knowledge is installed. */
    public boolean encyclopedia() { for (Pack p : list()) if (!EssentialPack.ID.equals(p.id)) return true; return false; }

    private static double bestCoverage(List<Evidence> l) {
        double b = l.isEmpty() ? -1 : 0;
        for (Evidence e : l) b = Math.max(b, e.coverage);
        return b;
    }

    /**
     * One search. semanticQuery is the question as asked (alternatives are searched lexically, judged against it).
     * relaxed: also single-term candidates, each kept only when the semantic stage says it is about the question.
     */
    private List<Evidence> search1(String query, int k, String semanticQuery, boolean relaxed, Filter filter) {
        List<String> terms = queryTerms(query);
        List<Pack> ps = list(filter);
        ps.removeIf(p -> p.topics);   // text packs answer by topic, in topics()
        String asked = fold((semanticQuery == null ? "" : semanticQuery + " ") + query);
        ps.removeIf(p -> p.cue != null && !p.cue.matcher(asked).find());   // a pack of one field answers only questions of it
        if (terms.isEmpty() || ps.isEmpty()) return Collections.emptyList();
        long t0 = System.nanoTime();
        List<Evidence> cands = new ArrayList<>();
        String wanted = titleKey(query);
        List<Evidence> titled = new ArrayList<>();
        for (Pack p : ps) {
            // Title search (homologação 2026-12-21, "Dispersão de Rayleigh"): the exact phrase of the query, accents
            // ignored, keeps the article whose title is the query first, whatever its BM25 rank among long articles.
            String phrase = phrase(query);
            Evidence exact = p.titleIndex && phrase != null ? byTitle(p, query.trim().replaceAll("[?!.]+$", "")) : null;
            if (exact != null) titled.add(exact);
            else if (phrase != null) {
                for (Lexical.Hit h : Lexical.searchExpr(p.db, "chunk_fts", phrase, 400)) {
                    Db.Row r = p.db.first("SELECT c.id, c.article, c.ord, c.heading, c.body, a.title FROM chunks c JOIN articles a ON a.id = c.article WHERE c.id = ?", h.id);
                    if (r == null || r.num("ord") != 0 || !titleKey(r.str("title")).equals(wanted)) continue;
                    try {
                        Evidence e = Evidence.fromPack(h.id, r.str("title"), r.str("heading"), PackBuilder.inflate(r.blob("body")), Double.MAX_VALUE, "pacote:título", p.title, p.snapshot, p.license);
                        e.coverage = 1.0;
                        titled.add(e);
                    } catch (java.io.IOException ignored) { }
                    break;
                }
            }
            Map<Long, Lexical.Hit> hits = new LinkedHashMap<>();
            for (Lexical.Hit h : Lexical.searchExpr(p.db, "chunk_fts", String.join(" ", terms), 60)) hits.put(h.id, h);
            if (hits.size() < CANDIDATES && terms.size() >= 3 && !p.allTerms)
                for (int drop = 0; drop < terms.size(); drop++) {
                    List<String> sub = new ArrayList<>(terms);
                    sub.remove(drop);
                    for (Lexical.Hit h : Lexical.searchExpr(p.db, "chunk_fts", String.join(" ", sub), 30)) hits.putIfAbsent(h.id, new Lexical.Hit(h.id, h.score, terms.size() - 1, terms.size()));
                }
            List<Lexical.Hit> ranked = new ArrayList<>(hits.values());
            ranked.sort((a, b) -> a.matched != b.matched ? b.matched - a.matched : Double.compare(b.score, a.score));
            Map<Long, Integer> perArticle = new HashMap<>();
            for (Lexical.Hit h : ranked) {
                if (cands.size() >= CANDIDATES * ps.size()) break;
                Db.Row r = p.db.first("SELECT c.id, c.article, c.heading, c.body, a.title FROM chunks c JOIN articles a ON a.id = c.article WHERE c.id = ?", h.id);
                if (r == null || perArticle.merge(r.num("article"), 1, Integer::sum) > PER_ARTICLE) continue;
                String text;
                try { text = PackBuilder.inflate(r.blob("body")); } catch (java.io.IOException x) { continue; }
                Evidence e = Evidence.fromPack(h.id, r.str("title"), r.str("heading"), text, h.score, "pacote:bm25", p.title, p.snapshot, p.license);
                e.coverage = h.matched / (double) Math.max(1, terms.size());
                if (p.allTerms && e.coverage < 1) continue;
                cands.add(e);
                if (perArticle.size() >= CANDIDATES) break;
            }
        }
        int strict = cands.size();
        if (relaxed) {
            if (!titled.isEmpty() || strict >= CANDIDATES / 2) return Collections.emptyList();   // the strict search already answered or had enough
            List<String> single = new ArrayList<>(terms);
            single.removeIf(t -> t.replace("*", "").length() < 4);
            single.sort((a, b) -> b.length() - a.length());   // longer, more specific terms first
            // A common prefix scans a long posting list on a multi-part encyclopedia: the lexical half of the budget bounds it.
            long stop = t0 + semanticBudgetMs * 500_000L;
            for (String t : single.subList(0, Math.min(TERM_MAX, single.size())))
                for (Pack p : ps) {
                    if (p.allTerms || System.nanoTime() > stop) continue;
                    Map<Long, Integer> perArticle = new HashMap<>();
                    for (Lexical.Hit h : Lexical.searchExpr(p.db, "chunk_fts", t, TERM_HITS)) {
                        Db.Row r = p.db.first("SELECT c.id, c.article, c.heading, c.body, a.title FROM chunks c JOIN articles a ON a.id = c.article WHERE c.id = ?", h.id);
                        if (r == null || perArticle.merge(r.num("article"), 1, Integer::sum) > PER_ARTICLE) continue;
                        String text;
                        try { text = PackBuilder.inflate(r.blob("body")); } catch (java.io.IOException x) { continue; }
                        Evidence e = Evidence.fromPack(h.id, r.str("title"), r.str("heading"), text, h.score, "pacote:termo", p.title, p.snapshot, p.license);
                        e.coverage = 0;   // below every lexical gate: only the semantic gates can admit it
                        if (!sameChunk(cands, e)) cands.add(e);
                    }
                }
        }
        String diag = String.format(Locale.ROOT, "pacotes: %d candidatos em %d ms", cands.size(), (System.nanoTime() - t0) / 1_000_000);
        Semantic sem = cands.isEmpty() ? null : semantic(semanticQuery, cands, relaxed);
        if (sem != null) diag += sem.diag;
        if (sem != null && sem.ranked == null) sem = null;   // the embedder failed: the lexical result stands
        if (sem != null) cands = sem.ranked;
        else if (relaxed) { lastSearch = diag; return Collections.emptyList(); }
        Reranker rr = reranker;
        if (rr != null && !cands.isEmpty()) {
            try {
                List<String> texts = new ArrayList<>();
                long left = leftMs();
                if (left <= 0) throw new java.io.IOException("sem tempo");
                if (left != Long.MAX_VALUE && cands.size() > RERANK_LIMITED) cands = cands.subList(0, RERANK_LIMITED);
                for (Evidence e : cands) texts.add(e.text);
                float[] m = rr.score(query, texts, left);
                List<Evidence> out = new ArrayList<>();
                for (int i = 0; i < cands.size(); i++) if (m[i] >= 0) {
                    Evidence c = cands.get(i);
                    Evidence e = Evidence.fromPack(c.chunk, c.title, c.heading, c.text, m[i], c.via + "+reranker", c.origin, c.asOf, c.license);
                    e.coverage = c.coverage;
                    out.add(e);
                }
                out.sort((a, b) -> Double.compare(b.score, a.score));
                lastSearch = diag + "; reranker " + rr.modelId() + ": " + out.size() + " aprovados";
                return out.size() > k ? new ArrayList<>(out.subList(0, k)) : out;
            } catch (Exception x) {
                diag += "; reranker indisponível (" + x.getMessage() + ")";
            }
        }
        List<Evidence> out = new ArrayList<>(titled);
        // 2 of 3 terms, 3 of 4, all of 1–2; with the semantic stage, see Semantic.admits
        for (Evidence e : cands) if ((sem == null ? e.coverage >= 0.6 : sem.admits(e)) && !sameChunk(titled, e)) out.add(e);
        lastSearch = diag + (titled.isEmpty() ? "" : "; título exato: " + titled.size()) + "; portão de cobertura: " + (out.size() - titled.size());
        if (relaxed && out.isEmpty()) return out;
        return out.size() > k ? new ArrayList<>(out.subList(0, k)) : out;
    }

    /** Outcome of the semantic stage: candidates in fused order, those the semantic gates admit, and the diagnostic. */
    private static final class Semantic {
        /** In fused order; judged: the candidates the stage embedded and scored; approved: those its gates admit. */
        final List<Evidence> ranked; final Set<Evidence> judged, approved; final String diag;
        Semantic(List<Evidence> r, Set<Evidence> j, Set<Evidence> a, String d) { ranked = r; judged = j; approved = a; diag = d; }

        /**
         * Gate without a reranker: a passage with every question word keeps the lexical gate; a partial match (some words
         * missing) that the stage scored stands only if the semantic gates admit it; one it did not score (time budget)
         * keeps the lexical gate.
         */
        boolean admits(Evidence e) {
            if (approved.contains(e)) return true;
            if (judged.contains(e) && e.coverage < 1) return false;
            return e.coverage >= 0.6;
        }
    }

    /**
     * Embeds the question and the candidates (lexical order, within the time budget, cached), fuses the lexical order
     * with the order by cosine (RRF, k = 60) and marks the candidates the semantic gates admit: cosine with the question
     * of at least the minimum and, for a candidate lacking some question words (the relaxed route), the same cosine
     * between each missing word and the passage, so "tratamento do câncer" never lands on "tratamento da cefaleia".
     * Without an embedder, or if it fails, null: the lexical result stands unchanged.
     */
    private Semantic semantic(String question, List<Evidence> cands, boolean relaxed) {
        Embedder e = embedder;
        if (e == null) return null;
        long left = leftMs();
        if (left <= 0) return null;
        long t0 = System.nanoTime(), deadline = t0 + Math.min(semanticBudgetMs, left) * 1_000_000L;
        double min = minCos;
        try {
            float[] q = e.embedQuery(question);
            List<String[]> words = new ArrayList<>();   // {FTS term, the word as asked}
            for (String w : Text.words(FRAME_WORDS.matcher(question).replaceAll(" "))) {
                List<String> t = Lexical.terms(w);
                if (!t.isEmpty()) words.add(new String[] {t.get(0), w});
            }
            Map<String, float[]> wordVec = new HashMap<>();
            double[] cos = new double[cands.size()];
            Arrays.fill(cos, Double.NaN);
            int embedded = 0, cached = 0;
            Set<Evidence> approved = new HashSet<>();
            for (int i = 0; i < cands.size() && i < SEMANTIC_TOP; i++) {
                Evidence c = cands.get(i);
                String key = e.modelId() + "|" + c.origin + "|" + c.chunk;
                float[] v;
                synchronized (vectors) { v = vectors.get(key); }
                if (v == null) {
                    if (System.nanoTime() > deadline) break;
                    v = e.embedDocument(c.text);
                    synchronized (vectors) { vectors.put(key, v); }
                    embedded++;
                } else cached++;
                cos[i] = cosine(q, v);
                if (cos[i] < min) continue;
                boolean ok = true;
                if (c.coverage < 1 || relaxed) {
                    Set<String> present = new HashSet<>(Text.words(c.text));
                    for (String[] w : words) {
                        if (contains(present, w[0])) continue;
                        float[] wv = wordVec.get(w[1]);
                        if (wv == null) { wv = e.embedQuery(w[1]); wordVec.put(w[1], wv); }
                        if (cosine(wv, v) < min) { ok = false; break; }
                    }
                }
                if (ok) approved.add(c);
            }
            List<Long> lexical = new ArrayList<>(), semantic = new ArrayList<>();
            List<Integer> bySim = new ArrayList<>();
            for (int i = 0; i < cands.size(); i++) {
                if (cands.get(i).coverage > 0) lexical.add((long) i);   // single-term candidates have no lexical rank of their own
                if (!Double.isNaN(cos[i])) bySim.add(i);
            }
            bySim.sort((a, b) -> Double.compare(cos[b], cos[a]));
            for (int i : bySim) semantic.add((long) i);
            List<Evidence> ranked = new ArrayList<>();
            Set<Evidence> admitted = new HashSet<>(), judged = new HashSet<>();
            for (Map.Entry<Long, Double> x : Fusion.rrf(Arrays.asList(lexical, semantic), 60).entrySet()) {
                Evidence c = cands.get(x.getKey().intValue());
                boolean sem = approved.contains(c);
                if (relaxed && !sem) continue;   // a partial match the semantic gates did not admit is not even a candidate
                Evidence f = Evidence.fromPack(c.chunk, c.title, c.heading, c.text, c.score, sem ? "pacote:bm25+semântica" : c.via, c.origin, c.asOf, c.license);
                f.coverage = c.coverage;
                ranked.add(f);
                if (sem) admitted.add(f);
                if (!Double.isNaN(cos[x.getKey().intValue()])) judged.add(f);
            }
            for (int i = 0; i < cands.size(); i++) if (!relaxed && !lexical.contains((long) i) && !semantic.contains((long) i)) ranked.add(cands.get(i));
            double best = Double.NaN;
            for (double c : cos) if (!Double.isNaN(c) && (Double.isNaN(best) || c > best)) best = c;
            String d = String.format(Locale.ROOT, "; semântica %s: %d trechos embutidos (%d do cache) em %d ms, maior cosseno %s, %d aprovados%s", e.modelId(), embedded, cached,
                (System.nanoTime() - t0) / 1_000_000, Double.isNaN(best) ? "-" : String.format(Locale.ROOT, "%.2f", best), approved.size(), relaxed ? " (rota por termos)" : "");
            return new Semantic(ranked, judged, admitted, d);
        } catch (Exception x) {
            return new Semantic(null, Collections.<Evidence>emptySet(), Collections.<Evidence>emptySet(), "; semântica indisponível (" + x.getMessage() + ")");
        }
    }

    /** True when a passage word matches the FTS term ("tratamen*" matches "tratamento"). */
    private static boolean contains(Set<String> words, String term) {
        if (!term.endsWith("*")) return words.contains(term);
        String prefix = term.substring(0, term.length() - 1);
        for (String w : words) if (w.startsWith(prefix)) return true;
        return false;
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return 0;
        double d = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : d / Math.sqrt(na * nb);
    }

    /** The first chunk of the article titled exactly like the query (case ignored; accents tried as typed and capitalized). */
    private static Evidence byTitle(Pack p, String q) {
        if (q.isEmpty()) return null;
        for (String t : new String[] {q, Character.toUpperCase(q.charAt(0)) + q.substring(1)}) {
            Db.Row r = p.db.first("SELECT c.id, c.heading, c.body, a.title FROM articles a JOIN chunks c ON c.article = a.id AND c.ord = 0 WHERE a.title = ? COLLATE NOCASE LIMIT 1", t);
            if (r == null) continue;
            try {
                Evidence e = Evidence.fromPack(r.num("id"), r.str("title"), r.str("heading"), PackBuilder.inflate(r.blob("body")), Double.MAX_VALUE, "pacote:título", p.title, p.snapshot, p.license);
                e.coverage = 1.0;
                return e;
            } catch (java.io.IOException x) { return null; }
        }
        return null;
    }

    private static boolean sameChunk(List<Evidence> a, Evidence e) { for (Evidence x : a) if (x.chunk == e.chunk && Objects.equals(x.origin, e.origin)) return true; return false; }

    /** Title comparison key: accents, case and punctuation ignored. */
    static String titleKey(String s) { return tech.elonext.ai.util.Text.fold(s == null ? "" : s).replaceAll("[^a-z0-9]+", " ").trim(); }

    /** FTS phrase for a short query that may be an article title (2 to 8 words), or null. */
    static String phrase(String query) {
        String k = titleKey(query);
        int n = k.isEmpty() ? 0 : k.split(" ").length;
        return n >= 1 && n <= 8 ? "\"" + k + "\"" : null;
    }

    /**
     * Why a query found nothing, pack by pack: whether the index answers at all, how many chunks have all the terms,
     * how many had most of them, and what the relevance gate kept. Shown in Diagnóstico; nothing is guessed.
     */
    public List<String> explain(String query) {
        List<String> out = new ArrayList<>();
        List<String> terms = Lexical.terms(query);
        List<Pack> ps = list();
        if (ps.isEmpty()) { out.add("Nenhum pacote registrado para busca (instalado no disco não basta: veja o estado de cada parte)."); return out; }
        if (terms.isEmpty()) { out.add("A consulta só tem palavras ignoradas na busca (artigos, preposições)."); return out; }
        out.add("Termos buscados: " + String.join(" ", terms));
        for (Pack p : ps) {
            int all = Lexical.searchExpr(p.db, "chunk_fts", String.join(" ", terms), 5000).size();
            String ph = phrase(query);
            int phrase = ph == null ? 0 : Lexical.searchExpr(p.db, "chunk_fts", ph, 5000).size();
            out.add(p.id + ": " + all + " trechos com todos os termos, " + phrase + " com a frase exata" + (all == 0 && phrase == 0 ? " → o índice desta parte não tem esses termos" : ""));
        }
        List<Evidence> got = search(query, 5);
        out.add(got.isEmpty() ? "Resultado: nada passou no portão de relevância (" + lastSearch + ")." : "Resultado: " + got.size() + " trechos (" + lastSearch + ").");
        return out;
    }

    private static String fold(String s) {
        return java.text.Normalizer.normalize(s.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }
}
