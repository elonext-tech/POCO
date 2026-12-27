package tech.elonext.ai.learning;

import java.util.*;

/**
 * Small incremental classifiers over sparse text features (MASTER §10): logistic regression trained by
 * SGD, multiclass Passive-Aggressive (PA-I), class prototypes (centroids, cosine) and k-nearest neighbours.
 * Each one learns an example in O(features) and returns a probability vector over label indexes. They
 * never touch LLM weights. Combined with Naive Bayes in {@link IntentLearner}.
 */
public final class OnlineModels {
    private OnlineModels() {}

    /** Binary, L2-normalized features: word unigrams, bigrams and a 4-letter prefix of longer words (cheap stemming). */
    public static final class Vec {
        final String[] keys; final double[] vals;
        Vec(String[] k, double[] v) { keys = k; vals = v; }

        public static Vec of(String normalized) { return of(normalized, false); }

        /** With chars, also letter trigrams of each padded word ("#op", "opa", "pa#"): robustness to slang and typos. */
        public static Vec of(String normalized, boolean chars) {
            LinkedHashSet<String> f = new LinkedHashSet<>();
            String[] w = normalized.trim().split(" +");
            for (int i = 0; i < w.length; i++) {
                if (w[i].isEmpty()) continue;
                f.add(w[i]);
                if (w[i].length() >= 5) f.add("p:" + w[i].substring(0, 4));
                if (chars) { String p = "#" + w[i] + "#"; for (int j = 0; j + 3 <= p.length(); j++) f.add("c:" + p.substring(j, j + 3)); }
                if (i + 1 < w.length && !w[i + 1].isEmpty()) f.add(w[i] + "_" + w[i + 1]);
            }
            String[] k = f.toArray(new String[0]);
            double[] v = new double[k.length];
            Arrays.fill(v, k.length == 0 ? 0 : 1 / Math.sqrt(k.length));
            return new Vec(k, v);
        }

        double dot(Map<String, Double> m) {
            double s = 0;
            for (int i = 0; i < keys.length; i++) { Double x = m.get(keys[i]); if (x != null) s += x * vals[i]; }
            return s;
        }
        boolean isEmpty() { return keys.length == 0; }
    }

    public interface Model {
        void learn(int label, Vec x);
        /** Probabilities over label indexes 0..n-1. */
        double[] probs(Vec x, int n);
    }

    static double[] softmax(double[] s, double t) {
        double max = Double.NEGATIVE_INFINITY, sum = 0;
        for (double x : s) max = Math.max(max, x);
        double[] p = new double[s.length];
        for (int i = 0; i < s.length; i++) { p[i] = Math.exp((s[i] - max) / t); sum += p[i]; }
        for (int i = 0; i < s.length; i++) p[i] /= sum;
        return p;
    }

    /**
     * Per-label sparse weights with a bias feature; shared by the two linear models. Training uses the current
     * weights; predictions use the average of the weights over all steps (averaged perceptron trick: w − u/c),
     * which makes the model far less sensitive to the order of the examples when it is rebuilt.
     */
    abstract static class Linear implements Model {
        final List<Map<String, Double>> w = new ArrayList<>(), u = new ArrayList<>();
        long steps = 1;
        static final String BIAS = "\u0000b";

        Map<String, Double> weights(int label) { grow(label); return w.get(label); }
        private void grow(int label) { while (w.size() <= label) { w.add(new HashMap<String, Double>()); u.add(new HashMap<String, Double>()); } }
        double score(int label, Vec x) {
            Map<String, Double> m = weights(label);
            return x.dot(m) + m.getOrDefault(BIAS, 0.0);
        }
        double averaged(int label, Vec x) {
            grow(label);
            Map<String, Double> m = w.get(label), a = u.get(label);
            double s = m.getOrDefault(BIAS, 0.0) - a.getOrDefault(BIAS, 0.0) / steps;
            for (int i = 0; i < x.keys.length; i++) {
                Double wv = m.get(x.keys[i]);
                if (wv == null) continue;
                s += (wv - a.getOrDefault(x.keys[i], 0.0) / steps) * x.vals[i];
            }
            return s;
        }
        double[] scores(Vec x, int n) {
            double[] s = new double[n];
            for (int c = 0; c < n; c++) s[c] = score(c, x);
            return s;
        }
        double[] averagedScores(Vec x, int n) {
            double[] s = new double[n];
            for (int c = 0; c < n; c++) s[c] = averaged(c, x);
            return s;
        }
        void add(int label, Vec x, double step) {
            grow(label);
            Map<String, Double> m = w.get(label), a = u.get(label);
            for (int i = 0; i < x.keys.length; i++) {
                m.merge(x.keys[i], step * x.vals[i], Double::sum);
                a.merge(x.keys[i], steps * step * x.vals[i], Double::sum);
            }
            m.merge(BIAS, step, Double::sum);
            a.merge(BIAS, steps * step, Double::sum);
        }
        /** One training step happened (called once per example seen). */
        void tick() { steps++; }
    }

    /** Multinomial logistic regression, one SGD step per example (learning rate decays with the number of steps). */
    public static final class Logistic extends Linear {
        private final double eta0; private long t;
        public Logistic(double eta0) { this.eta0 = eta0; }
        @Override public void learn(int y, Vec x) {
            int n = Math.max(w.size(), y + 1);
            double[] p = softmax(scores(x, n), 1);
            double eta = eta0 / Math.sqrt(1 + t++ / 200.0);
            for (int c = 0; c < n; c++) {
                double g = p[c] - (c == y ? 1 : 0);
                if (Math.abs(g) > 1e-6) add(c, x, -eta * g);
            }
            tick();
        }
        @Override public double[] probs(Vec x, int n) { return softmax(scores(x, n), 1); }
    }

    /** Multiclass Passive-Aggressive (PA-I, Crammer et al. 2006), averaged: updates only when the margin to the best wrong label is below 1. */
    public static final class PassiveAggressive extends Linear {
        private final double c; private final double temperature;
        public PassiveAggressive(double c, double temperature) { this.c = c; this.temperature = temperature; }
        @Override public void learn(int y, Vec x) {
            int n = Math.max(w.size(), y + 1);
            double[] s = scores(x, n);
            int r = -1;
            for (int k = 0; k < n; k++) if (k != y && (r < 0 || s[k] > s[r])) r = k;
            if (r < 0) { add(y, x, c); tick(); return; }
            double loss = Math.max(0, 1 - (s[y] - s[r]));
            if (loss == 0) { tick(); return; }
            double norm2 = 2 * (1 + 1);   // ‖x‖² = 1 (normalized) + bias, counted on both weight vectors
            double tau = Math.min(c, loss / norm2);
            add(y, x, tau); add(r, x, -tau);
            tick();
        }
        @Override public double[] probs(Vec x, int n) { return softmax(averagedScores(x, n), temperature); }
    }

    /** One centroid per label; the score is the cosine to the centroid. */
    public static final class Prototypes implements Model {
        private final List<Map<String, Double>> sums = new ArrayList<>();
        private final double temperature;
        public Prototypes(double temperature) { this.temperature = temperature; }
        @Override public void learn(int y, Vec x) {
            while (sums.size() <= y) sums.add(new HashMap<String, Double>());
            Map<String, Double> m = sums.get(y);
            for (int i = 0; i < x.keys.length; i++) m.merge(x.keys[i], x.vals[i], Double::sum);
        }
        @Override public double[] probs(Vec x, int n) {
            double[] s = new double[n];
            for (int c = 0; c < n && c < sums.size(); c++) {
                Map<String, Double> m = sums.get(c);
                double norm = 0;
                for (double v : m.values()) norm += v * v;
                s[c] = norm == 0 ? 0 : x.dot(m) / Math.sqrt(norm);
            }
            return softmax(s, temperature);
        }
    }

    /** Distance-weighted k-nearest neighbours by cosine over the stored examples (bounded store). */
    public static final class Knn implements Model {
        private final int k, capacity;
        private final List<Vec> xs = new ArrayList<>();
        private final List<Integer> ys = new ArrayList<>();
        public Knn(int k, int capacity) { this.k = k; this.capacity = capacity; }
        @Override public void learn(int y, Vec x) {
            if (x.isEmpty()) return;
            if (xs.size() >= capacity) { xs.remove(0); ys.remove(0); }
            xs.add(x); ys.add(y);
        }
        @Override public double[] probs(Vec x, int n) {
            double[] p = new double[n];
            int m = xs.size();
            double[] sim = new double[m];
            for (int i = 0; i < m; i++) sim[i] = cosine(x, xs.get(i));
            Integer[] idx = new Integer[m];
            for (int i = 0; i < m; i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> Double.compare(sim[b], sim[a]));
            double total = 0;
            for (int j = 0; j < Math.min(k, m); j++) {
                int i = idx[j];
                if (sim[i] <= 0) break;
                int y = ys.get(i);
                if (y < n) { p[y] += sim[i]; total += sim[i]; }
            }
            if (total == 0) { Arrays.fill(p, 1.0 / n); return p; }
            for (int c = 0; c < n; c++) p[c] /= total;
            return p;
        }
        static double cosine(Vec a, Vec b) {
            double s = 0;
            for (int i = 0; i < a.keys.length; i++)
                for (int j = 0; j < b.keys.length; j++) if (a.keys[i].equals(b.keys[j])) { s += a.vals[i] * b.vals[j]; break; }
            return s;
        }
    }
}
