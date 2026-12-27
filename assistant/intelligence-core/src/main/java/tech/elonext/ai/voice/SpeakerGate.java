package tech.elonext.ai.voice;

import tech.elonext.ai.util.Json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional speaker verification: the owner's voice is enrolled as the mean of a few normalized
 * embeddings and later segments are compared by cosine. The result is a confidence signal for
 * personalization and for ignoring other voices in continuous listening; it is never the only
 * authentication of a sensitive action (those always ask for an explicit on-screen confirmation).
 */
public final class SpeakerGate {
    private float[] centroid;
    private int samples;
    private double threshold;
    /** Embedding model the centroid came from: vectors of another model live in another space. */
    private String model = "";
    /** Confident samples of the owner added after enrollment (etapa 51), at most {@link #MAX_ADAPT}. */
    private int adapted;
    public static final int MAX_ADAPT = 30;
    /** A sample must beat the threshold by this much to improve the profile: doubtful voices never change it. */
    public static final double ADAPT_MARGIN = 0.10;

    public SpeakerGate(double threshold) { this.threshold = threshold; }

    public String model() { return model; }

    /** Result of enrolling a set of recordings: the gate and how well each sample agrees with the others. */
    public static final class Enrollment {
        public final SpeakerGate gate;
        /** Leave-one-out score of each sample against the centroid of the others. */
        public final double[] selfScores;
        public final double minSelfScore;
        /** Samples whose leave-one-out score is under the threshold (record them again). */
        public final List<Integer> weak;
        Enrollment(SpeakerGate g, double[] s, List<Integer> w) {
            gate = g; selfScores = s; weak = Collections.unmodifiableList(w);
            double m = 1; for (double x : s) m = Math.min(m, x); minSelfScore = s.length == 0 ? 0 : m;
        }
    }

    /**
     * Enrolls the owner from several recordings. Each sample is also scored against the centroid of the
     * others: a sample far from the rest (another person, noise, a cough) is reported so the screen can
     * ask for it again. No impostor data exists on the phone, so the threshold is not tuned here.
     */
    public static Enrollment enroll(List<float[]> embeddings, double threshold, String model) {
        if (embeddings.size() < 3) throw new IllegalArgumentException("cadastro precisa de pelo menos 3 gravações");
        SpeakerGate g = new SpeakerGate(threshold);
        g.model = model == null ? "" : model;
        for (float[] e : embeddings) g.enroll(e);
        double[] self = new double[embeddings.size()];
        List<Integer> weak = new ArrayList<>();
        for (int i = 0; i < embeddings.size(); i++) {
            SpeakerGate rest = new SpeakerGate(threshold);
            for (int j = 0; j < embeddings.size(); j++) if (j != i) rest.enroll(embeddings.get(j));
            self[i] = rest.score(embeddings.get(i));
            if (self[i] < threshold) weak.add(i);
        }
        return new Enrollment(g, self, weak);
    }

    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", model); m.put("threshold", threshold); m.put("samples", (long) samples); m.put("adapted", (long) adapted);
        List<Object> c = new ArrayList<>();
        if (centroid != null) for (float x : centroid) c.add((double) x);
        m.put("centroid", c);
        return Json.write(m);
    }

    public static SpeakerGate fromJson(String json) {
        Map<String, Object> m = Json.object(json);
        List<Object> c = Json.list(m, "centroid");
        if (c.isEmpty()) throw new IllegalArgumentException("cadastro de voz sem centroide");
        float[] v = new float[c.size()];
        for (int i = 0; i < v.length; i++) v[i] = ((Number) c.get(i)).floatValue();
        SpeakerGate g = new SpeakerGate(Json.dbl(m, "threshold", 0.5));
        g.model = Json.str(m, "model", "");
        g.restore(v, (int) Json.num(m, "samples", 0));
        g.adapted = (int) Json.num(m, "adapted", 0);
        return g;
    }

    public boolean enrolled() { return centroid != null && samples >= 3; }
    public int enrollmentSamples() { return samples; }
    public double threshold() { return threshold; }
    public void setThreshold(double t) { threshold = t; }

    public void enroll(float[] embedding) {
        float[] e = normalize(embedding);
        if (centroid == null) centroid = new float[e.length];
        if (e.length != centroid.length) throw new IllegalArgumentException("embedding size");
        for (int i = 0; i < e.length; i++) centroid[i] = (centroid[i] * samples + e[i]) / (samples + 1);
        samples++;
    }

    public double score(float[] embedding) {
        if (centroid == null) return 0;
        return cosine(normalize(centroid), normalize(embedding));
    }

    public boolean isOwner(float[] embedding) { return enrolled() && score(embedding) >= threshold; }

    /**
     * Improves the profile with one more sample of the owner. Called only for speech the owner started (button to
     * talk, enrollment screen) and only when the owner allowed it; the sample must already score
     * {@link #ADAPT_MARGIN} above the threshold, so an unknown voice can never move the profile toward itself.
     * Each addition weighs at most 1/(samples+1) and the total is capped at {@link #MAX_ADAPT}.
     */
    public boolean adapt(float[] embedding) {
        if (!enrolled() || adapted >= MAX_ADAPT || score(embedding) < threshold + ADAPT_MARGIN) return false;
        enroll(embedding);
        adapted++;
        return true;
    }

    public int adaptedSamples() { return adapted; }

    /** False rejection and false acceptance at a threshold, from scores of the owner and of other people. */
    public static double[] errorRates(List<Double> owner, List<Double> others, double threshold) {
        int fr = 0, fa = 0;
        for (double s : owner) if (s < threshold) fr++;
        for (double s : others) if (s >= threshold) fa++;
        return new double[] {owner.isEmpty() ? Double.NaN : (double) fr / owner.size(), others.isEmpty() ? Double.NaN : (double) fa / others.size()};
    }

    public float[] centroid() { return centroid == null ? null : centroid.clone(); }
    public void restore(float[] c, int n) { centroid = c == null ? null : c.clone(); samples = n; }
    public void clear() { centroid = null; samples = 0; adapted = 0; }

    static float[] normalize(float[] v) {
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        float[] o = new float[v.length];
        for (int i = 0; i < v.length; i++) o[i] = n == 0 ? 0 : (float) (v[i] / n);
        return o;
    }

    public static double cosine(float[] a, float[] b) {
        double d = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : d / Math.sqrt(na * nb);
    }
}
