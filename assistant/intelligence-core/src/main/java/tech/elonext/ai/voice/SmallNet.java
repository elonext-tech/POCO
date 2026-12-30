package tech.elonext.ai.voice;

import java.io.DataInputStream;
import java.io.IOException;

/** A few dense layers with ReLU between them, over the last {@link #span} sound vectors. Trained by tools/voice/wake. */
final class SmallNet {
    static final int SPAN = 10;
    final int span, size, outputs;
    private final float[] mean, scale;
    private final float[][][] weight;
    private final float[][] bias;

    /** Big endian: vectors, size, mean, scale, layers (rows, columns, weights by row, bias). */
    SmallNet(DataInputStream in) throws IOException {
        span = bounded(in, 64);
        size = bounded(in, 1024);
        mean = floats(in, size);
        scale = floats(in, size);
        weight = new float[bounded(in, 8)][][];
        bias = new float[weight.length][];
        int rows = span * size;
        for (int l = 0; l < weight.length; l++) {
            int r = bounded(in, 65536), c = bounded(in, 4096);
            if (r != rows) throw new IOException("camadas não encaixam");
            weight[l] = new float[r][];
            for (int i = 0; i < r; i++) weight[l][i] = floats(in, c);
            bias[l] = floats(in, c);
            rows = c;
        }
        outputs = rows;
    }

    static int bounded(DataInputStream in, int max) throws IOException {
        int v = in.readInt();
        if (v < 1 || v > max) throw new IOException("arquivo de nomes inválido");
        return v;
    }

    static float[] floats(DataInputStream in, int n) throws IOException {
        float[] v = new float[n];
        for (int i = 0; i < n; i++) v[i] = in.readFloat();
        return v;
    }

    /** Raw outputs for the vectors ring[first], ring[first + 1]…, oldest first, around the end of the ring. */
    float[] run(float[][] ring, int first) {
        float[] x = new float[weight[0][0].length];
        for (int t = 0; t < span; t++) {
            float[] v = ring[(first + t) % ring.length];
            for (int i = 0; i < size; i++) add(x, weight[0][t * size + i], (v[i] - mean[i]) / scale[i]);
        }
        for (int l = 0; ; l++) {
            for (int i = 0; i < x.length; i++) x[i] += bias[l][i];
            if (l == weight.length - 1) return x;
            float[] y = new float[weight[l + 1][0].length];
            for (int i = 0; i < x.length; i++) if (x[i] > 0) add(y, weight[l + 1][i], x[i]);
            x = y;
        }
    }

    private static void add(float[] to, float[] row, float by) { for (int i = 0; i < to.length; i++) to[i] += row[i] * by; }
}
