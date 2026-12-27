package tech.elonext.ai.learning;

import tech.elonext.ai.language.*;
import java.util.*;

/**
 * Intent classifier that combines incremental Naive Bayes with the {@link OnlineModels} (MASTER §10):
 * the members' probability vectors are averaged. Learning is immediate for every member; a rollback
 * ({@link #unlearn}) rebuilds the discriminative members from the remaining examples on the next
 * prediction, so an undone correction leaves no trace in any weight. Which members are used is chosen by
 * cross-validation on the training data only (LEARNING_BENCHMARK.md), never on the blind set.
 */
public final class IntentLearner implements IntentModel {
    public enum Member { NB, LR, PA, PROTO, KNN }

    private final EnumSet<Member> members;
    private final IntentClassifier nb = new IntentClassifier();
    private final List<String> labels = new ArrayList<>();
    private final List<String[]> examples = new ArrayList<>();
    private OnlineModels.Logistic lr; private OnlineModels.PassiveAggressive pa;
    private OnlineModels.Prototypes proto; private OnlineModels.Knn knn;
    private boolean dirty;
    static final int LR_EPOCHS = 12, PA_EPOCHS = 6, KNN_CAPACITY = 5000;

    private final double paTemperature;

    public IntentLearner(Set<Member> members) { this(members, PA_TEMPERATURE); }

    public IntentLearner(Set<Member> members, double paTemperature) {
        if (members.isEmpty()) throw new IllegalArgumentException("no members");
        this.members = EnumSet.copyOf(members);
        this.paTemperature = paTemperature;
        reset();
    }

    /** Softmax temperature of the Passive-Aggressive scores, chosen by cross-validated log-loss (LearningBenchTest). */
    public static final double PA_TEMPERATURE = 0.1;

    /** Parses "nb+lr+knn". */
    public static IntentLearner of(String spec) { return of(spec, PA_TEMPERATURE); }

    public static IntentLearner of(String spec, double paTemperature) {
        EnumSet<Member> m = EnumSet.noneOf(Member.class);
        String[] parts = spec.split("/");
        for (String s : parts[0].split("\\+")) m.add(Member.valueOf(s.trim().toUpperCase(Locale.ROOT)));
        IntentLearner l = new IntentLearner(m, paTemperature);
        l.chars = parts.length > 1 && parts[1].equals("chars");
        return l;
    }

    /** Letter-trigram features on ("…/chars"); chosen or not by cross-validation like the members. */
    private boolean chars;
    private OnlineModels.Vec vec(String normalized) { return OnlineModels.Vec.of(normalized, chars); }

    /** Members selected by 5-fold cross-validation on seeds + correction stream (LearningBenchTest). */
    public static IntentLearner standard() { return of(STANDARD); }
    public static final String STANDARD = "pa/chars";

    public Set<Member> members() { return Collections.unmodifiableSet(members); }

    private void reset() {
        lr = new OnlineModels.Logistic(0.8);
        pa = new OnlineModels.PassiveAggressive(0.5, paTemperature);
        proto = new OnlineModels.Prototypes(0.08);
        knn = new OnlineModels.Knn(5, KNN_CAPACITY);
    }

    private int label(String intent) {
        int i = labels.indexOf(intent);
        if (i < 0) { labels.add(intent); i = labels.size() - 1; }
        return i;
    }

    @Override public synchronized void learn(String intent, String normalized) {
        normalized = asMeasured(normalized);
        nb.learn(intent, normalized);
        examples.add(new String[] {intent, normalized});
        int y = label(intent);
        if (dirty) return;
        OnlineModels.Vec x = vec(normalized);
        if (members.contains(Member.LR)) for (int i = 0; i < 3; i++) lr.learn(y, x);   // a correction weighs like a few passes
        if (members.contains(Member.PA)) pa.learn(y, x);
        proto.learn(y, x);
        knn.learn(y, x);
    }

    @Override public synchronized void unlearn(String intent, String normalized) {
        normalized = asMeasured(normalized);
        for (int i = examples.size() - 1; i >= 0; i--) {
            String[] e = examples.get(i);
            if (e[0].equals(intent) && e[1].equals(normalized)) {
                examples.remove(i);
                nb.unlearn(intent, normalized);
                dirty = true;
                return;
            }
        }
    }

    /**
     * The model was chosen and measured with "num" read as "número"; the normalizer now leaves the word ("num carro").
     * Words and training order (a hash of the text) stay as measured.
     */
    private static String asMeasured(String t) { return t.indexOf("num") < 0 ? t : (" " + t + " ").replace(" num ", " numero ").trim(); }

    /** Retrains the discriminative members from the stored examples (deterministic order). */
    private void rebuild() {
        reset();
        List<OnlineModels.Vec> xs = new ArrayList<>();
        int[] ys = new int[examples.size()];
        for (int i = 0; i < examples.size(); i++) { xs.add(vec(examples.get(i)[1])); ys[i] = label(examples.get(i)[0]); }
        for (int i = 0; i < xs.size(); i++) { proto.learn(ys[i], xs.get(i)); knn.learn(ys[i], xs.get(i)); }
        // Order each epoch by a hash of (text, epoch): adding or removing one example only inserts or removes it,
        // the others keep their relative order, so a correction changes the rebuilt model by its own effect only.
        // The hash goes in the high half of a long and the position in the low half: same order, no text built per comparison.
        int[] seeds = new int[xs.size()];
        for (int i = 0; i < seeds.length; i++) seeds[i] = seed(examples.get(i)[1], examples.get(i)[0]);
        long[] order = new long[seeds.length];
        int epochs = Math.max(members.contains(Member.LR) ? LR_EPOCHS : 0, members.contains(Member.PA) ? PA_EPOCHS : 0);
        for (int e = 0; e < epochs; e++) {
            for (int i = 0; i < order.length; i++) order[i] = (long) mix(seeds[i], e) << 32 | i;
            Arrays.sort(order);
            for (long o : order) {
                int i = (int) o;
                if (members.contains(Member.LR) && e < LR_EPOCHS) lr.learn(ys[i], xs.get(i));
                if (members.contains(Member.PA) && e < PA_EPOCHS) pa.learn(ys[i], xs.get(i));
            }
        }
        dirty = false;
    }

    private static int seed(String text, String label) { return (text + "\u0000" + label).hashCode() * 0x9E3779B1; }

    private static int mix(int seed, int epoch) {
        int h = seed + epoch * 0x85EBCA6B;
        h ^= h >>> 16; h *= 0x7FEB352D; h ^= h >>> 15;
        return h;
    }

    /** Trains from scratch on the examples learned so far (used after bulk loading). */
    public synchronized void fit() { rebuild(); }

    private double[] distribution(String normalized) {
        if (dirty) rebuild();
        if (nb.coverage(normalized) == 0 || labels.isEmpty()) return null;
        int n = labels.size();
        double[] p = new double[n];
        OnlineModels.Vec x = vec(normalized);
        if (members.contains(Member.NB)) {
            Map<String, Double> q = nb.posterior(normalized);
            for (int c = 0; c < n; c++) p[c] += q.getOrDefault(labels.get(c), 0.0);
        }
        if (members.contains(Member.LR)) add(p, lr.probs(x, n));
        if (members.contains(Member.PA)) add(p, pa.probs(x, n));
        if (members.contains(Member.PROTO)) add(p, proto.probs(x, n));
        if (members.contains(Member.KNN)) add(p, knn.probs(x, n));
        Set<String> live = nb.intents();
        double sum = 0;
        for (int c = 0; c < n; c++) {
            if (!live.contains(labels.get(c))) p[c] = 0;   // every example of this intent was undone
            sum += p[c];
        }
        for (int c = 0; c < n; c++) p[c] = sum == 0 ? 0 : p[c] / sum;
        return p;
    }

    @Override public synchronized IntentClassifier.Prediction predict(String normalized) {
        normalized = asMeasured(normalized);
        double[] p = distribution(normalized);
        // No known word: no member has evidence (same contract as Naive Bayes alone).
        if (p == null) return new IntentClassifier.Prediction(null, 0, null, 0, 0);
        double coverage = nb.coverage(normalized);
        int best = -1, second = -1;
        for (int c = 0; c < p.length; c++) {
            if (best < 0 || p[c] > p[best]) { second = best; best = c; }
            else if (second < 0 || p[c] > p[second]) second = c;
        }
        double b = p[best], s = second < 0 ? 0 : p[second];
        return new IntentClassifier.Prediction(labels.get(best), b * Math.min(1.0, 0.4 + coverage), second < 0 ? null : labels.get(second), b - s, coverage);
    }

    /** Ensemble probability of one intent (0 when there is no evidence); used for calibration. */
    public synchronized double probability(String normalized, String intent) {
        double[] p = distribution(normalized);
        int i = labels.indexOf(intent);
        return p == null || i < 0 ? 0 : p[i];
    }

    private static void add(double[] p, double[] q) { for (int i = 0; i < p.length; i++) p[i] += q[i]; }

    @Override public synchronized Set<String> intents() { return nb.intents(); }

    public synchronized int size() { return examples.size(); }
}
