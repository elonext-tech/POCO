package tech.elonext.ai.voice;

/** Level measurements in dBFS (0 dBFS = full scale sine peak 1.0; silence floors at -120). */
public final class Levels {
    private Levels() {}

    public static final double FLOOR_DB = -120.0;

    public static double rmsDb(float[] x, int off, int len) {
        if (len <= 0) return FLOOR_DB;
        double s = 0;
        for (int k = off; k < off + len; k++) s += (double) x[k] * x[k];
        double rms = Math.sqrt(s / len);
        return rms <= 1e-6 ? FLOOR_DB : 20 * Math.log10(rms);
    }

    public static double rmsDb(float[] x) { return rmsDb(x, 0, x.length); }

    public static double peak(float[] x) {
        double p = 0;
        for (float v : x) p = Math.max(p, Math.abs(v));
        return p;
    }

    /** Samples at or above 0.99 full scale: the signal was clipped before or during capture. */
    public static int clipped(float[] x) {
        int c = 0;
        for (float v : x) if (Math.abs(v) >= 0.99f) c++;
        return c;
    }

    /**
     * Frames louder than the room: the floor is the 20th percentile of the frame levels and a frame is
     * kept when it is {@code marginDb} above it (and above -60 dBFS). Used to feed the speaker model
     * voice only, without the pauses of an enrollment recording.
     */
    public static float[] voiced(float[] x, int frame, double marginDb) {
        int n = x.length / frame;
        if (n == 0) return new float[0];
        double[] db = new double[n];
        for (int i = 0; i < n; i++) db[i] = rmsDb(x, i * frame, frame);
        double[] sorted = db.clone();
        java.util.Arrays.sort(sorted);
        double floor = sorted[(int) (n * 0.2)], keep = Math.max(-60, floor + marginDb);
        float[] o = new float[n * frame]; int len = 0;
        for (int i = 0; i < n; i++) if (db[i] > keep) { System.arraycopy(x, i * frame, o, len, frame); len += frame; }
        return java.util.Arrays.copyOf(o, len);
    }

    public static double dbToGain(double db) { return Math.pow(10, db / 20.0); }

    public static float[] fromPcm16(short[] s, int len) {
        float[] f = new float[len];
        for (int k = 0; k < len; k++) f[k] = s[k] / 32768f;
        return f;
    }
}
