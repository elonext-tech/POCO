package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A name of the owner's choice, learned from three to five recordings of it. Only a short list of numbers is kept, never
 * the sound, and it does not leave the phone.
 */
public final class WakeExamples {
    public static final int FEWEST = 3, MOST = 5;
    private static final int RATE = SpeechEngines.SAMPLE_RATE, FRAME = RATE / 50;
    private static final double SAME_WORD = 0.5;

    public final String name;
    private final float[] center;

    /** What {@link #numbers} returned before. */
    public WakeExamples(String name, float[] numbers) {
        if (name.trim().isEmpty() || numbers.length == 0) throw new IllegalArgumentException("nome sem gravação");
        this.name = name.trim();
        center = WakeHeads.unit(numbers.clone());
    }

    /** To be stored with the owner's settings. */
    public float[] numbers() { return center.clone(); }

    static WakeExamples learn(String name, List<float[]> takes, SpeechEmbeddingSource source, WakeHeads heads) {
        if (takes.size() < FEWEST || takes.size() > MOST) throw new IllegalArgumentException("Grave o nome de três a cinco vezes.");
        List<float[]> all = new ArrayList<>();
        for (float[] take : takes) {
            int end = end(take);
            if (end < 0) throw new IllegalArgumentException("Não ouvi o nome em uma das gravações. Grave de novo, num lugar mais quieto.");
            float[] sum = new float[heads.word.outputs];
            for (double snr : new double[] {Double.POSITIVE_INFINITY, 15, 8}) {   // as recorded and in two noisier rooms
                List<float[]> v = source.of(noisy(Arrays.copyOf(take, Math.max(take.length, end + 3 * SpeechEmbedding.STEP)), snr));
                int last = end / SpeechEmbedding.STEP + 1;
                for (int f = last; f <= last + 1; f++) {
                    float[][] ring = new float[heads.word.span][];
                    for (int i = 0; i < ring.length; i++) ring[i] = v.get(Math.max(0, f - ring.length + 1 + i));
                    float[] d = heads.describe(ring, 0);
                    for (int i = 0; i < d.length; i++) sum[i] += d[i];
                }
            }
            all.add(WakeHeads.unit(sum));
        }
        float[] mean = new float[heads.word.outputs];
        for (int i = 0; i < all.size(); i++) {
            for (int j = 0; j < i; j++) if (WakeHeads.dot(all.get(i), all.get(j)) < SAME_WORD) throw new IllegalArgumentException("As gravações ficaram diferentes entre si. Fale o mesmo nome em todas.");
            for (int k = 0; k < mean.length; k++) mean[k] += all.get(i)[k];
        }
        return new WakeExamples(name, mean);
    }

    /** The recording with a low hiss under the voice, always the same one. */
    private static float[] noisy(float[] x, double snr) {
        if (Double.isInfinite(snr)) return x;
        java.util.Random r = new java.util.Random(5);
        double[] z = new double[x.length];
        double power = 0, loudest = 0, voice = 0, last = 0;
        for (int i = 0; i < z.length; i++) { last = 0.9 * last + r.nextGaussian(); z[i] = last; power += last * last; }
        int frames = x.length / FRAME, voiced = 0;
        double[] p = new double[frames];
        for (int f = 0; f < frames; f++) { for (int i = f * FRAME; i < (f + 1) * FRAME; i++) p[f] += x[i] * x[i] / (double) FRAME; loudest = Math.max(loudest, p[f]); }
        for (double e : p) if (e >= loudest / 1000) { voice += e; voiced++; }
        double gain = Math.sqrt(voice / voiced / (power / z.length)) / Math.pow(10, snr / 20);
        float[] y = new float[x.length];
        for (int i = 0; i < y.length; i++) y[i] = (float) (x[i] + z[i] * gain);
        return y;
    }

    interface SpeechEmbeddingSource { List<float[]> of(float[] pcm); }

    /** Last sample of voice: 20 ms frames within 35 dB of the loudest and 8 dB above the quietest tenth; -1 without voice. */
    static int end(float[] pcm) {
        int n = pcm.length / FRAME;
        if (n < 10) return -1;
        double[] db = new double[n];
        for (int i = 0; i < n; i++) db[i] = Levels.rmsDb(pcm, i * FRAME, FRAME);
        double[] sorted = db.clone();
        Arrays.sort(sorted);
        double keep = Math.max(sorted[n - 1] - 35, Math.max(sorted[n / 10] + 8, -60));
        for (int i = n - 1; i > 0; i--) if (db[i] >= keep && db[i - 1] >= keep) return (i + 1) * FRAME;
        return -1;
    }

    /** How close a sound must be: above the ordinary speech that most resembles this name. */
    double threshold(WakeHeads heads) {
        double[] s = new double[heads.others.length];
        for (int i = 0; i < s.length; i++) s[i] = WakeHeads.dot(heads.others[i], center);
        Arrays.sort(s);
        int top = Math.min(20, s.length);
        double sum = 0;
        for (int i = s.length - top; i < s.length; i++) sum += s[i];
        return sum / top + heads.margin;
    }

    double score(float[] description) { return WakeHeads.dot(description, center); }
}
