package tech.elonext.ai.voice;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The small trained classifier that turns the last {@link #span} sound vectors into one probability per ready-made
 * name, with the threshold of each name. File written by tools/voice/wake/export.py (big endian): "EWK1", number of
 * vectors, size of a vector, names (text, threshold, whether it may act alone), mean and scale, layers (rows, columns, weights, bias).
 */
final class WakeHeads {
    final int span, size;
    final List<String> names;
    final float[] threshold;
    final boolean[] alone;
    private final float[] mean, scale;
    private final float[][][] weight;
    private final float[][] bias;

    private WakeHeads(int span, int size, List<String> names, float[] threshold, boolean[] alone, float[] mean, float[] scale, float[][][] weight, float[][] bias) {
        this.span = span; this.size = size; this.names = names; this.threshold = threshold; this.alone = alone;
        this.mean = mean; this.scale = scale; this.weight = weight; this.bias = bias;
    }

    static WakeHeads read(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw));
        if (in.readInt() != 0x45574B31) throw new IOException("arquivo de nomes inválido");
        int span = bounded(in, 64), size = bounded(in, 1024), count = bounded(in, 64);
        List<String> names = new ArrayList<>();
        float[] threshold = new float[count];
        boolean[] alone = new boolean[count];
        for (int i = 0; i < count; i++) { names.add(in.readUTF()); threshold[i] = in.readFloat(); alone[i] = in.readBoolean(); }
        float[] mean = floats(in, size), scale = floats(in, size);
        int layers = bounded(in, 8), rows = span * size;
        float[][][] w = new float[layers][][];
        float[][] b = new float[layers][];
        for (int l = 0; l < layers; l++) {
            int r = bounded(in, 65536), c = bounded(in, 4096);
            if (r != rows) throw new IOException("camadas não encaixam");
            w[l] = new float[r][];
            for (int i = 0; i < r; i++) w[l][i] = floats(in, c);
            b[l] = floats(in, c);
            rows = c;
        }
        if (rows != count || in.read() >= 0) throw new IOException("arquivo de nomes inválido");
        return new WakeHeads(span, size, Collections.unmodifiableList(names), threshold, alone, mean, scale, w, b);
    }

    private static int bounded(DataInputStream in, int max) throws IOException {
        int v = in.readInt();
        if (v < 1 || v > max) throw new IOException("arquivo de nomes inválido");
        return v;
    }

    private static float[] floats(DataInputStream in, int n) throws IOException {
        float[] v = new float[n];
        for (int i = 0; i < n; i++) v[i] = in.readFloat();
        return v;
    }

    /** Probability of each name given the last vectors, oldest first from ring[first]. */
    float[] score(float[][] ring, int first) {
        float[] x = new float[weight[0][0].length];
        for (int t = 0; t < span; t++) {
            float[] v = ring[(first + t) % span];
            for (int i = 0; i < size; i++) add(x, weight[0][t * size + i], (v[i] - mean[i]) / scale[i]);
        }
        for (int l = 0; ; l++) {
            for (int i = 0; i < x.length; i++) x[i] += bias[l][i];
            if (l == weight.length - 1) break;
            float[] y = new float[weight[l + 1][0].length];
            for (int i = 0; i < x.length; i++) if (x[i] > 0) add(y, weight[l + 1][i], x[i]);
            x = y;
        }
        for (int i = 0; i < x.length; i++) x[i] = (float) (1 / (1 + Math.exp(-x[i])));
        return x;
    }

    private static void add(float[] to, float[] row, float by) { for (int i = 0; i < to.length; i++) to[i] += row[i] * by; }
}
