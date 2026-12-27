package tech.elonext.ai.knowledge.packs;

import java.io.IOException;

/** Snappy block decompression (raw format, as used inside Parquet pages). Pure Java, no native library. */
public final class Snappy {
    private Snappy() {}

    public static byte[] decompress(byte[] in, int off, int len) throws IOException {
        int end = off + len, p = off;
        // Preamble: uncompressed length as a little-endian varint.
        long size = 0;
        for (int shift = 0; ; shift += 7) {
            if (p >= end || shift > 28) throw new IOException("snappy: cabeçalho inválido");
            int b = in[p++] & 0xff;
            size |= (long) (b & 0x7f) << shift;
            if (b < 0x80) break;
        }
        if (size > Integer.MAX_VALUE - 8) throw new IOException("snappy: bloco grande demais");
        byte[] out = new byte[(int) size];
        int o = 0;
        while (p < end) {
            int tag = in[p++] & 0xff;
            switch (tag & 3) {
                case 0: { // literal
                    int n = tag >>> 2;
                    if (n >= 60) {
                        int bytes = n - 59;
                        if (p + bytes > end) throw new IOException("snappy: literal truncado");
                        n = 0;
                        for (int i = 0; i < bytes; i++) n |= (in[p++] & 0xff) << (8 * i);
                    }
                    n += 1;
                    if (n <= 0 || p + n > end || o + n > out.length) throw new IOException("snappy: literal fora dos limites");
                    System.arraycopy(in, p, out, o, n);
                    p += n; o += n;
                    break;
                }
                case 1: { // copy, 1-byte offset
                    if (p >= end) throw new IOException("snappy: cópia truncada");
                    int n = ((tag >>> 2) & 7) + 4;
                    int dist = ((tag >>> 5) << 8) | (in[p++] & 0xff);
                    o = copy(out, o, dist, n);
                    break;
                }
                case 2: { // copy, 2-byte offset
                    if (p + 2 > end) throw new IOException("snappy: cópia truncada");
                    int n = (tag >>> 2) + 1;
                    int dist = (in[p] & 0xff) | (in[p + 1] & 0xff) << 8;
                    p += 2;
                    o = copy(out, o, dist, n);
                    break;
                }
                default: { // copy, 4-byte offset
                    if (p + 4 > end) throw new IOException("snappy: cópia truncada");
                    int n = (tag >>> 2) + 1;
                    int dist = (in[p] & 0xff) | (in[p + 1] & 0xff) << 8 | (in[p + 2] & 0xff) << 16 | (in[p + 3] & 0xff) << 24;
                    p += 4;
                    o = copy(out, o, dist, n);
                }
            }
        }
        if (o != out.length) throw new IOException("snappy: tamanho final " + o + " ≠ " + out.length);
        return out;
    }

    private static int copy(byte[] out, int o, int dist, int n) throws IOException {
        if (dist <= 0 || dist > o || o + n > out.length) throw new IOException("snappy: cópia fora dos limites");
        int from = o - dist;
        for (int i = 0; i < n; i++) out[o + i] = out[from + i]; // may overlap (run-length)
        return o + n;
    }
}
