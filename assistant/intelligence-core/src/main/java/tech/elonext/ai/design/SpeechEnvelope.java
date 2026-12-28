package tech.elonext.ai.design;

/**
 * Loudness of synthesized speech, block by block, read at the audio actually being played (0.6.0). The 0.5.0 player
 * reported the level of each block when it was written, up to one buffer (about 200 ms) ahead of the sound; the
 * planet now reads the block under the playback head instead. Engines that give no samples have no envelope, and the
 * planet then glows steadily instead of pulsing on a guess.
 */
public final class SpeechEnvelope {
    private final float[] levels;
    private final int block;

    /** {@code block} samples per level (rate / 20 = 50 ms); {@code gain} is the player volume. */
    public SpeechEnvelope(float[] pcm, int block, float gain) {
        this.block = Math.max(1, block);
        int n = pcm == null ? 0 : (pcm.length + this.block - 1) / this.block;
        levels = new float[n];
        for (int b = 0; b < n; b++) {
            int from = b * this.block, to = Math.min(pcm.length, from + this.block);
            double sum = 0;
            for (int i = from; i < to; i++) sum += pcm[i] * pcm[i];
            levels[b] = (float) Math.sqrt(sum / Math.max(1, to - from)) * gain;
        }
    }

    public int blocks() { return levels.length; }

    /** Level at {@code played} samples from the start; 0 before the start and after the end. */
    public float at(long played) {
        if (played < 0) return 0f;
        long b = played / block;
        return b < levels.length ? levels[(int) b] : 0f;
    }
}
