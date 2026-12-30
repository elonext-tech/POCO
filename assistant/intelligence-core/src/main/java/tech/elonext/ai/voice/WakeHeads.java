package tech.elonext.ai.voice;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What was trained for the ready-made names (one probability each, with its threshold) and for a name the owner records
 * (a short description of a spoken word, close for the same word and far for others, with samples of ordinary speech to
 * compare with). File written by tools/voice/wake/export.py, big endian, starting with "EWK2".
 */
final class WakeHeads {
    static final int MAGIC = 0x45574B32;
    final List<String> names;
    final float[] threshold;
    /** Whether a hit on the name may be answered without being confirmed by a recognizer. */
    final boolean[] alone;
    final SmallNet ready, word;
    /** Descriptions of ordinary speech, and how far above it a recorded name must be. */
    final float[][] others;
    final float margin;

    WakeHeads(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw));
        if (in.readInt() != MAGIC) throw new IOException("arquivo de nomes inválido");
        int count = SmallNet.bounded(in, 64);
        List<String> list = new ArrayList<>();
        threshold = new float[count];
        alone = new boolean[count];
        for (int i = 0; i < count; i++) { list.add(in.readUTF()); threshold[i] = in.readFloat(); alone[i] = in.readBoolean(); }
        names = Collections.unmodifiableList(list);
        ready = new SmallNet(in);
        word = new SmallNet(in);
        if (ready.outputs != count || ready.span != word.span || ready.size != word.size) throw new IOException("arquivo de nomes inválido");
        margin = in.readFloat();
        others = new float[SmallNet.bounded(in, 20000)][];
        for (int i = 0; i < others.length; i++) {
            others[i] = new float[word.outputs];
            for (int k = 0; k < word.outputs; k++) others[i][k] = in.readByte() / 127f;
        }
        if (in.read() >= 0) throw new IOException("arquivo de nomes inválido");
    }

    float[] score(float[][] ring, int first) {
        float[] x = ready.run(ring, first);
        for (int i = 0; i < x.length; i++) x[i] = (float) (1 / (1 + Math.exp(-x[i])));
        return x;
    }

    /** Description of the word that ends with the last vector, with length one. */
    float[] describe(float[][] ring, int first) { return unit(word.run(ring, first)); }

    static float[] unit(float[] v) {
        double s = 0;
        for (float x : v) s += (double) x * x;
        float k = (float) (1 / (Math.sqrt(s) + 1e-9));
        for (int i = 0; i < v.length; i++) v[i] *= k;
        return v;
    }

    static float dot(float[] a, float[] b) {
        float s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }
}
