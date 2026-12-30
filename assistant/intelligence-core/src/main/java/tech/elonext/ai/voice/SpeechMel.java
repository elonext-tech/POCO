package tech.elonext.ai.voice;

/**
 * Log-mel input of the speech embedding model: 25 ms periodic Hann window, 10 ms hop, 512-point FFT magnitude, 32 HTK
 * mel bands from 60 to 3800 Hz, natural log of (energy + 0.001). Must match tools/voice/wake/feat.py number by number.
 */
final class SpeechMel {
    static final int BANDS = 32, FRAME = 400, HOP = 160;
    private static final int FFT = 512, BINS = FFT / 2 + 1;
    private static final double LOW = 60, HIGH = 3800;

    private final double[] window = new double[FRAME], cos = new double[FFT / 2], sin = new double[FFT / 2];
    private final int[] from = new int[BANDS];
    private final double[][] weight = new double[BANDS][];
    private final double[] re = new double[FFT], im = new double[FFT], magnitude = new double[BINS];

    SpeechMel() {
        for (int i = 0; i < FRAME; i++) window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / FRAME);
        for (int i = 0; i < FFT / 2; i++) { cos[i] = Math.cos(2 * Math.PI * i / FFT); sin[i] = -Math.sin(2 * Math.PI * i / FFT); }
        double low = mel(LOW), step = (mel(HIGH) - low) / (BANDS + 1);
        for (int b = 0; b < BANDS; b++) {
            double left = low + b * step, center = left + step, right = center + step;
            int first = -1, last = -1;
            for (int k = 1; k < BINS; k++) { double m = mel(k * 8000.0 / (BINS - 1)); if (m > left && m < right) { if (first < 0) first = k; last = k; } }
            from[b] = first;
            weight[b] = new double[last - first + 1];
            for (int k = first; k <= last; k++) { double m = mel(k * 8000.0 / (BINS - 1)); weight[b][k - first] = Math.min((m - left) / step, (right - m) / step); }
        }
    }

    private static double mel(double hz) { return 1127 * Math.log1p(hz / 700); }

    /** One frame of {@link #FRAME} samples starting at pcm[at], written to out[outAt..outAt+31]. */
    void frame(float[] pcm, int at, float[] out, int outAt) {
        java.util.Arrays.fill(im, 0);
        for (int i = 0; i < FFT; i++) {
            int r = Integer.reverse(i) >>> 23;
            re[r] = i < FRAME ? pcm[at + i] * window[i] : 0;
        }
        for (int size = 2; size <= FFT; size <<= 1) {
            int half = size / 2, step = FFT / size;
            for (int s = 0; s < FFT; s += size) for (int k = 0; k < half; k++) {
                int a = s + k, b = a + half;
                double c = cos[k * step], d = sin[k * step], x = re[b] * c - im[b] * d, y = re[b] * d + im[b] * c;
                re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y;
            }
        }
        for (int k = 0; k < BINS; k++) magnitude[k] = Math.sqrt(re[k] * re[k] + im[k] * im[k]);
        for (int b = 0; b < BANDS; b++) {
            double e = 0;
            for (int k = 0; k < weight[b].length; k++) e += weight[b][k] * magnitude[from[b] + k];
            out[outAt + b] = (float) Math.log(e + 1e-3);
        }
    }
}
