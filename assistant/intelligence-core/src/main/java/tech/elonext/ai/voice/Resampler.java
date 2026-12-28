package tech.elonext.ai.voice;

/** Streaming conversion to 16 kHz (windowed sinc), for phones whose microphone does not open at that rate. */
public final class Resampler {
    private static final int HALF = 48;
    private final int up, down;
    private final float[][] taps;
    private float[] tail = new float[2 * HALF];
    /** Position of the next output, in {@code 1/up} of an input sample, from the start of {@link #tail}. */
    private long at;

    public Resampler(int from, int to) {
        if (from < to || to <= 0) throw new IllegalArgumentException("taxa inválida: " + from + " para " + to);
        int g = gcd(from, to);
        up = to / g; down = from / g;
        double cut = 0.45 * to / from;    // a little under half of the new rate: nothing folds back over the voice
        taps = new float[up][2 * HALF];
        for (int p = 0; p < up; p++) {
            double sum = 0;
            for (int k = 0; k < 2 * HALF; k++) {
                double x = k - (HALF - 1) - (double) p / up;
                double w = 0.5 + 0.5 * Math.cos(Math.PI * x / HALF);
                double v = (Math.abs(x) < 1e-9 ? 2 * cut : Math.sin(2 * Math.PI * cut * x) / (Math.PI * x)) * (Math.abs(x) >= HALF ? 0 : w);
                taps[p][k] = (float) v; sum += v;
            }
            for (int k = 0; k < 2 * HALF; k++) taps[p][k] /= (float) sum;
        }
    }

    public float[] process(float[] in, int n) {
        float[] all = new float[tail.length + n];
        System.arraycopy(tail, 0, all, 0, tail.length);
        System.arraycopy(in, 0, all, tail.length, n);
        float[] out = new float[(int) ((long) all.length * up / down) + 2];
        int m = 0;
        while (at / up + 2 * HALF <= all.length) {
            int i = (int) (at / up);
            float[] h = taps[(int) (at % up)];
            float s = 0;
            for (int k = 0; k < h.length; k++) s += all[i + k] * h[k];
            out[m++] = s;
            at += down;
        }
        int used = (int) Math.min(at / up, all.length);
        tail = java.util.Arrays.copyOfRange(all, used, all.length);
        at -= (long) used * up;
        return java.util.Arrays.copyOf(out, m);
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }
}
