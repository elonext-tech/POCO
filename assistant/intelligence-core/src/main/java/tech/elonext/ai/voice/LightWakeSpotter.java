package tech.elonext.ai.voice;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.vision.TensorModel;

/**
 * Wake names without a speech recognizer: a 1.3 MB model describes the sound every 80 ms and a small classifier says
 * whether the last 1.5 s ended in one of the ready-made names. A name the owner chose is compared with the examples he
 * recorded ({@link WakeExamples}). Not thread safe: feed, reset and close belong to the thread that reads the audio.
 */
public final class LightWakeSpotter implements WakeSpotter {
    /** After a hit, the same speech does not count again for this many samples. */
    private static final int REST = 19200;

    private final TensorModel model;
    private final WakeHeads heads;
    private final SpeechEmbedding embedding;
    private final int[] ready;                     // index of each ready-made name wanted
    private final List<WakeExamples> own;
    private final List<String> names = new ArrayList<>();
    private final float[][] ring;
    private final float[] silence;
    private float[] before;
    private long vectors, quietUntil;
    private boolean closed;

    /**
     * @param model the sound model (app asset wake/embed.onnx); closed with this object
     * @param heads the classifier file (app asset wake/names.bin); read here and closed
     * @param wanted names the owner uses; the ones not in {@link #readyNames} need examples in {@code own}
     */
    public LightWakeSpotter(TensorModel model, InputStream heads, List<String> wanted, List<WakeExamples> own) throws IOException {
        this.model = model;
        try (InputStream in = heads) { this.heads = WakeHeads.read(in); }
        embedding = new SpeechEmbedding(model);
        ring = new float[this.heads.span][];
        this.own = new ArrayList<>();
        List<Integer> r = new ArrayList<>();
        for (String w : wanted) {
            int at = index(this.heads.names, w);
            WakeExamples mine = null;
            for (WakeExamples e : own) if (key(e.name).equals(key(w))) mine = e;
            if (at >= 0 && !r.contains(at)) { r.add(at); names.add(w); }
            if (mine != null) { this.own.add(mine); if (at < 0) names.add(w); }
        }
        if (names.isEmpty()) throw new IllegalArgumentException("nenhum nome pronto nem gravado");
        ready = new int[r.size()];
        for (int i = 0; i < ready.length; i++) ready[i] = r.get(i);
        silence = SpeechEmbedding.of(model, new float[SpeechEmbedding.STEP]).get(0);
        reset();
    }

    private static String key(String name) { return String.join("", Text.words(name)).toLowerCase(Locale.ROOT); }

    private static int index(List<String> all, String name) {
        for (int i = 0; i < all.size(); i++) if (key(all.get(i)).equals(key(name))) return i;
        return -1;
    }

    /** The names that work without examples. */
    public List<String> readyNames() { return heads.names; }

    /** False when a hit on this name must be confirmed by a recognizer before the assistant answers. */
    public boolean trusted(String name) {
        int at = index(heads.names, name);
        return at >= 0 && heads.alone[at];
    }

    @Override public List<String> names() { return Collections.unmodifiableList(names); }

    @Override public Hit feed(float[] pcm16k, int n) {
        if (closed) throw new IllegalStateException("detector encerrado");
        Hit[] best = new Hit[1];
        embedding.feed(pcm16k, n, (v, end) -> { Hit h = hear(v, end); if (h != null && best[0] == null) best[0] = h; });
        return best[0];
    }

    private Hit hear(float[] vector, long end) {
        ring[(int) (vectors % ring.length)] = vector;
        vectors++;
        int first = (int) (vectors % ring.length);
        float[] now = heads.score(ring, first);
        float[] last = before;
        before = now;
        Hit best = null;
        double most = 1;
        for (int k : ready) {
            double s = last == null ? now[k] : (now[k] + last[k]) / 2, over = s / heads.threshold[k];
            if (over >= most) { most = over; best = new Hit(heads.names.get(k), s, end); }
        }
        if (best == null) for (WakeExamples e : own) {
            double s = e.score(heads, ring, first);
            if (s >= e.threshold && (best == null || s > best.score)) best = new Hit(e.name, s, end);
        }
        if (best == null || end < quietUntil) return null;
        quietUntil = end + REST;
        return best;
    }

    @Override public void reset() {
        embedding.reset();
        java.util.Arrays.fill(ring, silence);
        before = null;
        vectors = 0;
        quietUntil = 0;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        model.close();
    }
}
