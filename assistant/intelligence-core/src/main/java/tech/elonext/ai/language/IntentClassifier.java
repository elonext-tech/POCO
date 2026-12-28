package tech.elonext.ai.language;

import java.util.*;

/**
 * Incremental multinomial Naive Bayes over word unigrams and bigrams of normalized text.
 * Learning a new example is O(tokens) and immediate (MASTER §20 Incremental Classification);
 * confidence is the calibrated-by-softmax posterior and is reported with the margin to the second
 * intent and the share of known tokens, so the router can ask instead of guessing.
 * The LLM never decides intents alone (measured: Qwen3.5-0.8B mislabelled an alarm request).
 */
public final class IntentClassifier implements IntentModel {
    public static final class Prediction {
        public final String intent; public final double confidence; public final double margin; public final double coverage;
        public final String second;
        public Prediction(String intent, double confidence, String second, double margin, double coverage) {
            this.intent = intent; this.confidence = confidence; this.second = second; this.margin = margin; this.coverage = coverage;
        }
        @Override public String toString() { return String.format(Locale.ROOT, "%s %.2f (2º %s, margem %.2f, cobertura %.2f)", intent, confidence, second, margin, coverage); }
    }

    private final Map<String, Map<String, Integer>> counts = new HashMap<>();
    private final Map<String, Integer> totals = new HashMap<>();
    private final Map<String, Integer> docs = new HashMap<>();
    private final Set<String> vocabulary = new HashSet<>();
    private int nDocs;
    private final double alpha = 0.5;

    public static List<String> features(String normalized) {
        String[] w = normalized.split(" ");
        List<String> f = new ArrayList<>();
        for (int i = 0; i < w.length; i++) {
            if (w[i].isEmpty()) continue;
            f.add(w[i]);
            if (i + 1 < w.length && !w[i + 1].isEmpty()) f.add(w[i] + "_" + w[i + 1]);
        }
        return f;
    }

    @Override public synchronized void learn(String intent, String normalized) {
        Map<String, Integer> c = counts.computeIfAbsent(intent, k -> new HashMap<>());
        for (String f : features(normalized)) {
            c.merge(f, 1, Integer::sum);
            totals.merge(intent, 1, Integer::sum);
            vocabulary.add(f);
        }
        docs.merge(intent, 1, Integer::sum);
        nDocs++;
    }

    /** Removes one previously learned example (used by learning rollback). */
    @Override public synchronized void unlearn(String intent, String normalized) {
        Map<String, Integer> c = counts.get(intent);
        if (c == null) return;
        for (String f : features(normalized)) {
            Integer v = c.get(f);
            if (v == null) continue;
            if (v <= 1) c.remove(f); else c.put(f, v - 1);
            totals.merge(intent, -1, Integer::sum);
        }
        docs.merge(intent, -1, Integer::sum);
        nDocs--;
    }

    @Override public synchronized Set<String> intents() {
        Set<String> s = new TreeSet<>();
        for (Map.Entry<String, Integer> e : docs.entrySet()) if (e.getValue() > 0) s.add(e.getKey());
        return s;
    }

    @Override public synchronized Prediction predict(String normalized) {
        List<String> f = features(normalized);
        if (nDocs == 0 || f.isEmpty()) return new Prediction(null, 0, null, 0, 0);
        int known = 0;
        for (String x : f) if (vocabulary.contains(x)) known++;
        double coverage = known / (double) f.size();
        Map<String, Double> logp = new HashMap<>();
        int v = vocabulary.size() + 1;
        for (String intent : docs.keySet()) {
            if (docs.get(intent) <= 0) continue;
            Map<String, Integer> c = counts.get(intent);
            double lp = Math.log(docs.get(intent) / (double) nDocs);
            double denom = totals.getOrDefault(intent, 0) + alpha * v;
            for (String x : f) {
                if (!vocabulary.contains(x)) continue;  // unknown words carry no evidence
                lp += Math.log((c.getOrDefault(x, 0) + alpha) / denom);
            }
            logp.put(intent, lp);
        }
        // Softmax with a temperature that keeps posteriors from collapsing to 1.0 on short inputs.
        double max = Double.NEGATIVE_INFINITY;
        for (double x : logp.values()) max = Math.max(max, x);
        double t = 1.6, sum = 0;
        Map<String, Double> p = new HashMap<>();
        for (Map.Entry<String, Double> e : logp.entrySet()) { double q = Math.exp((e.getValue() - max) / t); p.put(e.getKey(), q); sum += q; }
        String best = null, second = null; double b = -1, s = -1;
        for (Map.Entry<String, Double> e : p.entrySet()) {
            double q = e.getValue() / sum;
            if (q > b) { s = b; second = best; b = q; best = e.getKey(); }
            else if (q > s) { s = q; second = e.getKey(); }
        }
        // With no known token the classifier has no evidence at all.
        if (known == 0) return new Prediction(null, 0, null, 0, 0);
        return new Prediction(best, b * Math.min(1.0, 0.4 + coverage), second, b - Math.max(s, 0), coverage);
    }

    /** Share of the input's features seen in training (0 when nothing is known). */
    public synchronized double coverage(String normalized) {
        List<String> f = features(normalized);
        if (f.isEmpty()) return 0;
        int known = 0;
        for (String x : f) if (vocabulary.contains(x)) known++;
        return known / (double) f.size();
    }

    /** Posterior over every intent (softmax of the log-likelihoods, temperature 1.6); empty without evidence. */
    public synchronized Map<String, Double> posterior(String normalized) {
        List<String> f = features(normalized);
        Map<String, Double> p = new HashMap<>();
        if (nDocs == 0 || f.isEmpty()) return p;
        int v = vocabulary.size() + 1, known = 0;
        double max = Double.NEGATIVE_INFINITY;
        for (String intent : docs.keySet()) {
            if (docs.get(intent) <= 0) continue;
            Map<String, Integer> c = counts.get(intent);
            double lp = Math.log(docs.get(intent) / (double) nDocs), denom = totals.getOrDefault(intent, 0) + alpha * v;
            known = 0;
            for (String x : f) { if (!vocabulary.contains(x)) continue; known++; lp += Math.log((c.getOrDefault(x, 0) + alpha) / denom); }
            p.put(intent, lp); max = Math.max(max, lp);
        }
        if (known == 0) { p.clear(); return p; }
        double sum = 0;
        for (Map.Entry<String, Double> e : p.entrySet()) { double q = Math.exp((e.getValue() - max) / 1.6); e.setValue(q); sum += q; }
        for (Map.Entry<String, Double> e : p.entrySet()) e.setValue(e.getValue() / sum);
        return p;
    }
}
