package tech.elonext.ai.core;

import tech.elonext.ai.rag.Embedder;

import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic cache of generated answers (capability 126): a repeated or paraphrased general question is answered
 * from the earlier generation instead of loading and running the LLM again.
 *
 * <p>Two tiers. First the canonical form (stop words dropped, words sorted): exact, deterministic, no model.
 * Then, if an embedder is available, the cosine of query embeddings at or above a threshold measured on a
 * development set (docs/SEMANTIC_CACHE.md). Numbers must be identical in both tiers: "15% de 200" never
 * answers "15% de 300". Entries are keyed by a scope (model id and the evidence used), so another model,
 * other evidence or a changed library never reuses an answer.
 *
 * <p>Only self-contained, timeless, impersonal questions are eligible ({@link #eligible}); the caller also
 * skips the cache when personal memories were retrieved. Kept in memory only, bounded (LRU) and with expiry.
 */
public final class SemanticCache {
    /**
     * Threshold chosen on half of test-fixtures/semantic-cache-dev.tsv (EmbeddingGemma 300M q8, host) and
     * reported on the other half by SemanticCacheIT.
     */
    public static final double EMBEDDING_THRESHOLD = 0.93;

    private static final Set<String> STOP = new HashSet<>(Arrays.asList(
        "o", "a", "os", "as", "um", "uma", "uns", "umas", "de", "da", "do", "das", "dos", "e", "é", "em", "no", "na",
        "nos", "nas", "ao", "aos", "à", "às", "me", "diga", "dizer", "favor", "por", "pra", "para", "você", "voce", "sabe",
        "foi", "era", "eh", "ser", "the", "is", "of"));
    // Kept on purpose (they change the answer): quem, qual, quando, onde, como, quanto(s), por que, maior/menor...
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+(?:-[\\p{L}\\p{N}]+)*");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern TEMPORAL = Pattern.compile(
        "\\b(hoje|agora|amanhã|amanha|ontem|atual|atualmente|ainda|recente|recentemente|ultimo|último|ultima|última|"
        + "este ano|esse ano|neste|nesta|essa semana|esta semana|semana que vem|horas?|previsão|previsao|clima|tempo faz|"
        + "cotação|cotacao|dólar|dolar|euro|preço|preco|placar|jogo de|resultado do|notícia|noticia)\\b");
    private static final Pattern PERSONAL = Pattern.compile(
        "\\b(eu|meu|minha|meus|minhas|mim|comigo|nosso|nossa|você|voce|seu|sua|te|ti|contigo)\\b");
    private static final Pattern ANAPHORA = Pattern.compile(
        "^(e|mas|então|entao|tambem|também)\\b|\\b(ele|ela|eles|elas|isso|isto|disso|nisso|dele|dela|deles|delas|"
        + "aquele|aquela|aquilo|esse|essa|lá|la)\\b");
    /** Polite wrappers of a question ("me diga qual...", "você sabe quem..."), removed before the checks. */
    private static final Pattern WRAPPER = Pattern.compile(
        "^(por favor,? )?(me (diga|fala|conta|explica|explique)|voce sabe|você sabe|sabe me dizer|sabe|diga|fala)( me)?\\s+");
    private static final Pattern QUESTION = Pattern.compile(
        "^(quem|qual|quais|quando|onde|como|quanto|quantos|quantas|o que|por que|porque|pra que|para que|que|existe|existem|explique|defina)\\b.*");

    /** A previous answer that serves this question. */
    public static final class Hit {
        public final String answer;
        public final double similarity;
        public final boolean exact;
        Hit(String answer, double similarity, boolean exact) { this.answer = answer; this.similarity = similarity; this.exact = exact; }
    }

    /** Result of a lookup; pass it to {@link #put} after generating, so the embedding is computed once. */
    public final class Probe {
        public final Hit hit;
        final String key, scope, numbers;
        final float[] vector;
        Probe(Hit hit, String key, String scope, String numbers, float[] vector) {
            this.hit = hit; this.key = key; this.scope = scope; this.numbers = numbers; this.vector = vector;
        }
        SemanticCache owner() { return SemanticCache.this; }
    }

    private static final class Entry {
        final String key, scope, numbers, answer;
        final float[] vector;
        final long created;
        Entry(String key, String scope, String numbers, String answer, float[] vector, long created) {
            this.key = key; this.scope = scope; this.numbers = numbers; this.answer = answer; this.vector = vector; this.created = created;
        }
    }

    private final int capacity;
    private final long ttlMs;
    private final double threshold;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);

    public SemanticCache(int capacity, long ttlMs, double threshold, LongSupplier clock) {
        this.capacity = capacity; this.ttlMs = ttlMs; this.threshold = threshold; this.clock = clock;
    }

    /** Self-contained, timeless, impersonal question: the only kind whose answer may be reused. */
    public static boolean eligible(String norm) {
        String n = WRAPPER.matcher(norm.toLowerCase(Locale.ROOT).trim()).replaceFirst("");
        return QUESTION.matcher(n).matches() && !TEMPORAL.matcher(n).find() && !PERSONAL.matcher(n).find() && !ANAPHORA.matcher(n).find();
    }

    /** Stop words dropped and the remaining words sorted: reorderings and fillers map to the same key. */
    public static String canonical(String norm) {
        TreeSet<String> words = new TreeSet<>();
        Matcher m = TOKEN.matcher(norm.toLowerCase(Locale.ROOT));
        while (m.find()) if (!STOP.contains(m.group())) words.add(m.group());
        return String.join(" ", words);
    }

    static String numbers(String norm) {
        TreeSet<String> n = new TreeSet<>();
        Matcher m = NUMBER.matcher(norm);
        while (m.find()) n.add(m.group().replace(',', '.'));
        return String.join(" ", n);
    }

    /**
     * Looks the question up. With an embedder, the query is embedded (once) when the canonical form misses.
     * Embedding failures only disable the semantic tier for this lookup.
     */
    public synchronized Probe probe(String norm, String scope, Embedder embedder) {
        String key = canonical(norm), nums = numbers(norm);
        long now = clock.getAsLong();
        Entry exact = entries.get(scope + "\u0000" + key);
        if (exact != null && fresh(exact, now)) return new Probe(new Hit(exact.answer, 1.0, true), key, scope, nums, exact.vector);
        float[] v = null;
        if (embedder != null) {
            try { v = embedder.embedQuery(norm); } catch (Exception e) { v = null; }
        }
        Entry best = null;
        double bestSim = -1;
        if (v != null) {
            for (Entry e : entries.values()) {
                if (e.vector == null || !e.scope.equals(scope) || !e.numbers.equals(nums) || !fresh(e, now) || e.vector.length != v.length) continue;
                double s = dot(e.vector, v);
                if (s > bestSim) { bestSim = s; best = e; }
            }
        }
        if (best != null && bestSim >= threshold) {
            entries.get(best.scope + "\u0000" + best.key); // touch for LRU
            return new Probe(new Hit(best.answer, bestSim, false), key, scope, nums, v);
        }
        return new Probe(null, key, scope, nums, v);
    }

    /** Stores a generated answer for the probed question (no-op for a probe of another cache or an empty key). */
    public synchronized void put(Probe p, String answer) {
        if (p == null || p.owner() != this || p.key.isEmpty() || answer == null || answer.isEmpty()) return;
        entries.put(p.scope + "\u0000" + p.key, new Entry(p.key, p.scope, p.numbers, answer, p.vector, clock.getAsLong()));
        while (entries.size() > capacity) {
            Iterator<String> it = entries.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    public synchronized void clear() { entries.clear(); }

    public synchronized int size() { return entries.size(); }

    private boolean fresh(Entry e, long now) { return now - e.created <= ttlMs; }

    private static double dot(float[] a, float[] b) {
        double d = 0;
        for (int i = 0; i < a.length; i++) d += a[i] * b[i];
        return d;
    }
}
