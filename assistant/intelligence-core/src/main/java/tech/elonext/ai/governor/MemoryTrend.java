package tech.elonext.ai.governor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Memory trend for leak detection (objective 82, T47). Samples of the app's own memory (Java heap in use plus native
 * heap, in MB) are taken while nothing loads or unloads a model; a model change starts a new series, because a
 * model is a planned step, not a leak.
 *
 * <p>Leak = a robust slope (Theil–Sen: median of the pairwise slopes, so garbage-collection saw-teeth and single
 * spikes do not move it) above {@link #slopeMbPerHour} over at least {@link #minSpanMs}, with the series growing by
 * more than {@link #minGrowthMb} from its lowest quarter to its highest. The verdict is a signal for the Guardian
 * and the Diagnóstico: the reaction is to free idle models, never to kill the app or delete anything.
 */
public final class MemoryTrend {
    public static final class Verdict {
        public final boolean leak; public final double slopeMbPerHour, growthMb; public final int samples; public final long spanMs;
        Verdict(boolean leak, double slope, double growth, int samples, long spanMs) {
            this.leak = leak; this.slopeMbPerHour = slope; this.growthMb = growth; this.samples = samples; this.spanMs = spanMs;
        }
        @Override public String toString() {
            return String.format(java.util.Locale.ROOT, "%s: %.1f MB/h, +%.0f MB em %d min (%d amostras)",
                leak ? "crescimento contínuo" : "estável", slopeMbPerHour, growthMb, spanMs / 60_000, samples);
        }
    }

    private final int capacity;
    private final double slopeMbPerHour, minGrowthMb;
    private final long minSpanMs;
    private final List<long[]> samples = new ArrayList<>();   // {time, kb}

    /** Defaults for the phone: 120 samples, 20 MB/h, 30 minutes, 24 MB. */
    public MemoryTrend() { this(120, 20, 30 * 60_000L, 24); }

    public MemoryTrend(int capacity, double slopeMbPerHour, long minSpanMs, double minGrowthMb) {
        this.capacity = capacity; this.slopeMbPerHour = slopeMbPerHour; this.minSpanMs = minSpanMs; this.minGrowthMb = minGrowthMb;
    }

    public synchronized void sample(long time, double usedMb) {
        samples.add(new long[]{time, Math.round(usedMb * 1024)});
        while (samples.size() > capacity) samples.remove(0);
    }

    /** A model was loaded or unloaded: the memory level moved on purpose, so the series starts again. */
    public synchronized void reset() { samples.clear(); }

    public synchronized int size() { return samples.size(); }

    public synchronized Verdict verdict() {
        int n = samples.size();
        if (n < 8) return new Verdict(false, 0, 0, n, n == 0 ? 0 : samples.get(n - 1)[0] - samples.get(0)[0]);
        long span = samples.get(n - 1)[0] - samples.get(0)[0];
        double[] slopes = new double[n * (n - 1) / 2];
        int k = 0;
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++) {
                long dt = samples.get(j)[0] - samples.get(i)[0];
                if (dt <= 0) continue;
                slopes[k++] = (samples.get(j)[1] - samples.get(i)[1]) / 1024.0 / (dt / 3_600_000.0);
            }
        double slope = median(Arrays.copyOf(slopes, k));
        int q = Math.max(1, n / 4);
        double first = 0, last = 0;
        for (int i = 0; i < q; i++) { first += samples.get(i)[1]; last += samples.get(n - 1 - i)[1]; }
        double growth = (last - first) / q / 1024.0;
        boolean leak = span >= minSpanMs && slope >= slopeMbPerHour && growth >= minGrowthMb;
        return new Verdict(leak, slope, growth, n, span);
    }

    private static double median(double[] x) {
        if (x.length == 0) return 0;
        Arrays.sort(x);
        return x.length % 2 == 1 ? x[x.length / 2] : (x[x.length / 2 - 1] + x[x.length / 2]) / 2;
    }
}
