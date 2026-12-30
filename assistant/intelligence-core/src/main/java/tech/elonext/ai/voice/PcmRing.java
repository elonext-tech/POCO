package tech.elonext.ai.voice;

/**
 * Fixed-capacity circular buffer of PCM samples. It keeps the most recent audio so a segment can start
 * before the detector fired (pre-roll): the first syllable is not lost when speech begins softly.
 * Not thread-safe: owned by the capture thread.
 */
public final class PcmRing {
    private final float[] buf;
    private long written;

    public PcmRing(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        buf = new float[capacity];
    }

    public int capacity() { return buf.length; }

    /** What was kept is gone. */
    public void clear() { written = 0; java.util.Arrays.fill(buf, 0f); }

    public long written() { return written; }

    public void write(float[] src, int off, int len) {
        for (int k = 0; k < len; k++) buf[(int) ((written + k) % buf.length)] = src[off + k];
        written += len;
    }

    /** The last n samples (fewer if less was written), oldest first. */
    public float[] last(int n) {
        int m = (int) Math.min(Math.min(n, buf.length), written);
        float[] out = new float[m];
        long start = written - m;
        for (int k = 0; k < m; k++) out[k] = buf[(int) ((start + k) % buf.length)];
        return out;
    }
}
