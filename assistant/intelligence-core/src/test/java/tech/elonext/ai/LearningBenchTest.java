package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.language.*;
import tech.elonext.ai.learning.IntentLearner;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * §10 benchmark: incremental classifiers on seeds + simulated owner corrections (Intents.SEED_2).
 * The configuration is selected by 5-fold cross-validation on the training data; the blind set is only
 * evaluated, after the choice, and reported for every configuration for transparency.
 */
class LearningBenchTest {
    static final String[] CONFIGS = {"nb", "lr", "pa", "proto", "knn", "nb+lr", "nb+pa", "nb+proto", "nb+knn", "lr+knn",
        "nb+lr+knn", "nb+lr+pa", "nb+lr+proto", "nb+lr+pa+proto+knn",
        "pa/chars", "lr/chars", "knn/chars", "nb+pa/chars", "nb+lr+pa+proto+knn/chars"};
    static final Normalizer N = new Normalizer();
    static final long[] CV_SEEDS = {7, 11, 13, 17, 19};   // 5 × 5-fold, deterministic

    static List<String[]> norm(List<String[]> rows) {
        List<String[]> out = new ArrayList<>();
        for (String[] r : rows) out.add(new String[] {r[0], N.normalize(r[1])});
        return out;
    }
    static List<String[]> seeds() { return norm(Arrays.asList(Intents.SEED)); }
    static List<String[]> canary() { return norm(Arrays.asList(Intents.CANARY)); }
    static List<String[]> feedback() { return norm(Arrays.asList(Intents.SEED_2)); }
    static List<String[]> blind() throws Exception { return norm(Bench.tsv("intents-blind.tsv")); }
    static List<String[]> blind2() throws Exception { return norm(Bench.tsv("intents-blind-2.tsv")); }

    static IntentLearner train(String spec, List<String[]> data) {
        IntentLearner l = IntentLearner.of(spec);
        for (String[] r : data) l.learn(r[0], r[1]);
        l.fit();
        return l;
    }

    static double[] eval(IntentModel m, List<String[]> test) {
        int right = 0, confident = 0, confidentRight = 0;
        for (String[] r : test) {
            IntentClassifier.Prediction p = m.predict(r[1]);
            boolean ok = r[0].equals(p.intent);
            if (ok) right++;
            if (p.confidence >= 0.45 && p.margin >= 0.1) { confident++; if (ok) confidentRight++; }
        }
        return new double[] {right / (double) test.size(), confident, confidentRight / (double) Math.max(1, confident)};
    }

    static double crossValidate(String spec, List<String[]> data, int folds) {
        int right = 0;
        for (int f = 0; f < folds; f++) {
            List<String[]> tr = new ArrayList<>(), te = new ArrayList<>();
            for (int i = 0; i < data.size(); i++) (i % folds == f ? te : tr).add(data.get(i));
            IntentLearner l = train(spec, tr);
            for (String[] r : te) if (r[0].equals(l.predict(r[1]).intent)) right++;
        }
        return right / (double) data.size();
    }

    static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }
    static double jaccard(String a, String b) {
        Set<String> x = words(a), y = words(b), u = new HashSet<>(x); u.addAll(y); x.retainAll(y);
        return x.size() / (double) u.size();
    }

    @Test void fixturesAreDisjointFromBlind() throws Exception {
        List<String[]> blind = new ArrayList<>(blind()); blind.addAll(blind2());
        Map<String, List<String[]>> sets = new LinkedHashMap<>();
        sets.put("feedback", feedback()); sets.put("canary", canary());
        for (Map.Entry<String, List<String[]>> e : sets.entrySet())
            for (String[] a : e.getValue()) {
                for (String[] b : blind) assertTrue(jaccard(a[1], b[1]) < 0.75, e.getKey() + " quase igual ao cego: " + a[1] + " ~ " + b[1]);
                for (String[] s : seeds()) assertTrue(jaccard(a[1], s[1]) < 0.75 || e.getKey().equals("feedback"), "canário quase igual à semente: " + a[1]);
            }
        for (String[] a : canary()) for (String[] b : feedback()) assertTrue(jaccard(a[1], b[1]) < 0.75, "canário ~ treino: " + a[1] + " ~ " + b[1]);
    }

    @Test void selectByCrossValidationThenReportBlind() throws Exception {
        List<String[]> seeds = seeds(), fb = feedback(), blind = blind();
        List<String[]> all = new ArrayList<>(seeds); all.addAll(fb);
        StringBuilder r = new StringBuilder(String.format(Locale.ROOT,
            "Aprendizado (§10): %d sementes + %d correções simuladas; cego %d frases (só avaliação).%n", seeds.size(), fb.size(), blind.size()));
        r.append(String.format(Locale.ROOT, "%-22s %8s | %-24s | %-24s | %s%n", "config", "CV 5×5", "cego só sementes", "cego + correções", "canário + correções"));
        Map<String, Double> cvs = new LinkedHashMap<>();
        for (String spec : CONFIGS) {
            double cv = 0;
            for (long seed : CV_SEEDS) { List<String[]> sh = new ArrayList<>(all); Collections.shuffle(sh, new Random(seed)); cv += crossValidate(spec, sh, 5); }
            cv /= CV_SEEDS.length;
            double[] b0 = eval(train(spec, seeds), blind);
            IntentLearner full = train(spec, concat(seeds, fb));
            double[] b1 = eval(full, blind), c1 = eval(full, canary());
            r.append(String.format(Locale.ROOT, "%-22s %8.3f | acc %.3f conf %2.0f p %.3f | acc %.3f conf %2.0f p %.3f | acc %.3f%n",
                spec, cv, b0[0], b0[1], b0[2], b1[0], b1[1], b1[2], c1[0]));
            cvs.put(spec, cv);
        }
        // Rule fixed before looking at the blind set: the simplest configuration (fewest members, then list
        // order) whose CV accuracy is within 0.01 (≈2 of 216 examples) of the best one.
        double top = Collections.max(cvs.values());
        String best = null; double bestCv = 0;
        for (Map.Entry<String, Double> e : cvs.entrySet())
            if (e.getValue() >= top - 0.01 && (best == null || members(e.getKey()) < members(best))) { best = e.getKey(); bestCv = e.getValue(); }
        r.append("Selecionada por validação cruzada: ").append(best).append(String.format(Locale.ROOT, " (CV %.3f)%n", bestCv));
        Bench.report("learning.txt", r.toString());
        assertEquals(IntentLearner.STANDARD, best, "IntentLearner.STANDARD deve ser a configuração escolhida pela validação cruzada\n" + r);
        double[] base = eval(train("nb", seeds), blind), chosen = eval(train(best, concat(seeds, fb)), blind);
        assertTrue(chosen[0] >= base[0], "as correções não podem piorar o cego: " + chosen[0] + " < " + base[0]);
    }

    @Test void paTemperatureByCrossValidatedLogLoss() throws Exception {
        List<String[]> all = concat(seeds(), feedback());
        double[] temps = {0.05, 0.1, 0.15, 0.2, 0.3, 0.5, 0.8};
        StringBuilder r = new StringBuilder("Temperatura do PA (log-loss médio, 5×5 dobras, só treino):\n");
        double best = 0, bestLoss = Double.MAX_VALUE;
        for (double t : temps) {
            double loss = 0; int n = 0;
            for (long seed : CV_SEEDS) {
                List<String[]> sh = new ArrayList<>(all); Collections.shuffle(sh, new Random(seed));
                for (int f = 0; f < 5; f++) {
                    List<String[]> tr = new ArrayList<>(), te = new ArrayList<>();
                    for (int i = 0; i < sh.size(); i++) (i % 5 == f ? te : tr).add(sh.get(i));
                    IntentLearner l = IntentLearner.of(IntentLearner.STANDARD, t);
                    for (String[] x : tr) l.learn(x[0], x[1]);
                    l.fit();
                    for (String[] x : te) { loss -= Math.log(Math.max(1e-6, l.probability(x[1], x[0]))); n++; }
                }
            }
            loss /= n;
            r.append(String.format(Locale.ROOT, "  T=%.2f  %.4f%n", t, loss));
            if (loss < bestLoss) { bestLoss = loss; best = t; }
        }
        Bench.report("learning-temperature.txt", r.toString());
        assertEquals(best, IntentLearner.PA_TEMPERATURE, 1e-9, r.toString());
    }

    static int members(String spec) { return spec.split("/")[0].split("\\+").length + (spec.contains("/") ? 1 : 0); }

    static List<String[]> concat(List<String[]> a, List<String[]> b) { List<String[]> o = new ArrayList<>(a); o.addAll(b); return o; }
}
