package tech.elonext.ai.voice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * RIFF/WAVE reading (PCM 16-bit or IEEE float 32-bit, mono or the first channel) and 16-bit writing,
 * with linear resampling to 16 kHz. Used for diagnostics recordings, calibration exports and tests.
 */
public final class Wav {
    private Wav() {}

    public static final class Audio {
        public final float[] samples; public final int sampleRate;
        public Audio(float[] samples, int sampleRate) { this.samples = samples; this.sampleRate = sampleRate; }
    }

    public static Audio read(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) bo.write(b, 0, n);
        ByteBuffer bb = ByteBuffer.wrap(bo.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        if (bb.remaining() < 12 || bb.getInt(0) != 0x46464952 || bb.getInt(8) != 0x45564157) throw new IOException("wav: not RIFF/WAVE");
        int pos = 12, format = -1, channels = 0, rate = 0, bits = 0;
        while (pos + 8 <= bb.limit()) {
            int id = bb.getInt(pos), size = bb.getInt(pos + 4);
            int body = pos + 8;
            if (size < 0 || body + size > bb.limit()) size = bb.limit() - body;
            if (id == 0x20746d66) {            // "fmt "
                format = bb.getShort(body) & 0xffff; channels = bb.getShort(body + 2); rate = bb.getInt(body + 4); bits = bb.getShort(body + 14);
                if (format == 0xFFFE && size >= 26) format = bb.getShort(body + 24) & 0xffff;
            } else if (id == 0x61746164) {     // "data"
                if (format < 0 || channels <= 0) throw new IOException("wav: data before fmt");
                int bytes = bits / 8, frameBytes = bytes * channels, n = size / frameBytes;
                float[] out = new float[n];
                for (int i = 0; i < n; i++) {
                    int o = body + i * frameBytes;
                    if (format == 1 && bits == 16) out[i] = bb.getShort(o) / 32768f;
                    else if (format == 3 && bits == 32) out[i] = bb.getFloat(o);
                    else if (format == 1 && bits == 32) out[i] = bb.getInt(o) / 2147483648f;
                    else throw new IOException("wav: unsupported format " + format + "/" + bits);
                }
                return new Audio(out, rate);
            }
            pos = body + size + (size & 1);
        }
        throw new IOException("wav: no data chunk");
    }

    public static byte[] write16(float[] x, int rate) {
        ByteBuffer bb = ByteBuffer.allocate(44 + x.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0x46464952).putInt(36 + x.length * 2).putInt(0x45564157);
        bb.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        bb.putInt(0x61746164).putInt(x.length * 2);
        for (float v : x) bb.putShort((short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f))));
        return bb.array();
    }

    /** Linear-interpolation resampling (enough for speech features at 16 kHz). */
    public static float[] resample(float[] x, int from, int to) {
        if (from == to) return x;
        int n = (int) ((long) x.length * to / from);
        float[] y = new float[n];
        for (int i = 0; i < n; i++) {
            double p = (double) i * from / to;
            int k = (int) p; double f = p - k;
            float a = x[Math.min(k, x.length - 1)], c = x[Math.min(k + 1, x.length - 1)];
            y[i] = (float) (a + (c - a) * f);
        }
        return y;
    }
}
