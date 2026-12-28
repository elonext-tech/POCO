package tech.elonext.ai.voice;

/**
 * Capability 63, intonation the voice model does not give by itself. Measured on Cadu (Piper, ProsodyIT): a sentence
 * ending in "?" rose at the end more than the same words with "." in only 3 of 8 pairs. Here the last stretch of speech
 * of a question is read progressively faster (variable-rate resampling, linear interpolation), so its pitch climbs
 * smoothly up to {@link #TOP_RATE} at the last sound. The start of the stretch reads at rate 1, so there is no jump,
 * and the trailing silence is kept as it was. Deterministic; nothing else in the audio changes.
 */
public final class Intonation {
    /** Length of the rising stretch, before the trailing silence. */
    public static final int RISE_MS = 600;
    /** Reading rate at the last sound: 1.3 is about +4.5 semitones, the size of a pt-BR yes/no question's final rise. */
    public static final float TOP_RATE = 1.3f;

    private Intonation() {}

    private static final java.util.regex.Pattern WH = java.util.regex.Pattern.compile(
        "^(?:e |mas )?(?:o que|que|quem|qual|quais|quando|onde|aonde|como|quant[oa]s?|por ?qu[eê]|pra que|para que|cad[eê])\\b",
        java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /**
     * True for a yes/no question: its last sentence ends in "?" (maybe followed by quotes or brackets) and does not
     * open with a question word. In pt-BR "onde/quem/quando/como…?" questions usually fall at the end, so they are
     * left as the voice says them.
     */
    public static boolean isQuestion(String text) {
        String t = text == null ? "" : text.trim();
        while (!t.isEmpty() && "\"'»”)]".indexOf(t.charAt(t.length() - 1)) >= 0) t = t.substring(0, t.length() - 1).trim();
        if (!t.endsWith("?")) return false;
        String body = t.substring(0, t.length() - 1);
        int cut = Math.max(body.lastIndexOf('.'), Math.max(body.lastIndexOf('!'), body.lastIndexOf('?')));
        String last = body.substring(cut + 1).trim().replaceAll("^[\"'«“(¿]+", "");
        return !WH.matcher(last).find();
    }

    /** The same audio with the pitch rising over the last {@link #RISE_MS} ms of speech. */
    public static float[] questionRise(float[] pcm, int rate) {
        if (pcm == null || pcm.length == 0 || rate <= 0) return pcm;
        // End of speech by 10 ms frames: the last frame whose loudness is at least 10 % of the loudest one. Single
        // samples are no guide: the voices leave a faint breath or hiss after the last word.
        int frame = Math.max(1, rate / 100), frames = pcm.length / frame;
        if (frames == 0) return pcm;
        double[] rms = new double[frames];
        double top = 0;
        for (int f = 0; f < frames; f++) {
            double e = 0;
            for (int i = f * frame; i < (f + 1) * frame; i++) e += pcm[i] * pcm[i];
            rms[f] = Math.sqrt(e / frame);
            top = Math.max(top, rms[f]);
        }
        if (top == 0) return pcm;
        int last = frames - 1;
        while (last > 0 && rms[last] < 0.1 * top) last--;
        int end = Math.min(pcm.length - 1, (last + 1) * frame);    // first sample after the last loud frame
        int start = Math.max(0, end - rate * RISE_MS / 1000);
        int span = end - start;
        if (span < rate / 20) return pcm;                          // under 50 ms of speech: nothing to shape
        float[] out = new float[pcm.length];
        System.arraycopy(pcm, 0, out, 0, start);
        int w = start;
        double pos = start;
        while (pos < end - 1) {
            int i = (int) pos;
            double f = pos - i;
            out[w++] = (float) (pcm[i] * (1 - f) + pcm[i + 1] * f);
            double progress = (pos - start) / span;               // 0 at the start of the stretch, 1 at the last sound
            pos += 1 + (TOP_RATE - 1) * progress;
        }
        int tail = pcm.length - end;
        System.arraycopy(pcm, end, out, w, tail);
        w += tail;
        float[] r = new float[w];
        System.arraycopy(out, 0, r, 0, w);
        return r;
    }
}
