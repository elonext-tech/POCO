package tech.elonext.ai.voice;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Transcription of an audio file chosen by the owner (T41, objective 54), with the speech models already on the phone:
 * the audio is read in blocks (never whole in memory), mixed to mono, resampled to 16 kHz, cut into speech segments by
 * the VAD and each segment is decoded by the offline recognizer. Nothing leaves the phone. Segments carry their start
 * time, so the text can be followed against the recording.
 */
public final class FileTranscriber {
    /** Mono audio read in blocks. */
    public interface PcmSource extends Closeable {
        int sampleRate();
        /** Fills up to {@code out.length} mono samples in [-1, 1]; returns how many, or -1 at the end. */
        int read(float[] out) throws IOException;
    }

    public static final class Segment {
        public final long startMs, endMs; public final String text;
        Segment(long startMs, long endMs, String text) { this.startMs = startMs; this.endMs = endMs; this.text = text; }
        @Override public String toString() { return "[" + clock(startMs) + "] " + text; }
    }

    public interface Progress { void update(long processedMs, int segments); }

    public static final int RATE = 16_000;
    /** Speech starts after this many speech frames and ends after this much silence. */
    static final int START_FRAMES = 3, END_SILENCE_MS = 600, PAD_MS = 200;
    /** A segment longer than this is decoded and a new one begins (the recognizer's window). */
    public static final int MAX_SEGMENT_MS = 20_000;
    /** Longest recording accepted: 3 hours. */
    public static final long MAX_AUDIO_MS = 3L * 3600_000L;
    public static final float SPEECH = 0.5f;

    private final SpeechEngines.Vad vad;
    private final SpeechEngines.Recognizer asr;

    public FileTranscriber(SpeechEngines.Vad vad, SpeechEngines.Recognizer asr) { this.vad = vad; this.asr = asr; }

    /** The segments with text, in order. Stops early (returning what was done) when {@code cancelled} turns true. */
    public List<Segment> transcribe(PcmSource src, Progress progress, BooleanSupplier cancelled) throws IOException {
        int frame = vad.frameSize(), pad = RATE * PAD_MS / 1000, endSilence = RATE * END_SILENCE_MS / 1000 / frame, maxSeg = RATE * MAX_SEGMENT_MS / 1000;
        vad.reset();
        Resampler rs = new Resampler(src.sampleRate());
        float[] in = new float[8192];
        float[] f = new float[frame];
        int fill = 0;
        int keep = START_FRAMES * frame + pad;   // audio kept before speech starts, so the first syllable is not cut
        FloatList seg = new FloatList();
        boolean inSpeech = false;
        int speechRun = 0, silenceRun = 0;
        long processed = 0, segStart = 0;
        List<Segment> out = new ArrayList<>();
        for (int n; (n = src.read(in)) >= 0; ) {
            if (cancelled != null && cancelled.getAsBoolean()) break;
            float[] y = rs.push(in, n);
            for (float v : y) {
                f[fill++] = v;
                if (fill < frame) continue;
                fill = 0;
                processed += frame;
                if (processed * 1000L / RATE > MAX_AUDIO_MS) throw new IOException("a gravação passa de 3 horas");
                boolean speech = vad.speechProbability(f) >= SPEECH;
                seg.add(f);
                if (!inSpeech) {
                    speechRun = speech ? speechRun + 1 : 0;
                    if (seg.size() > keep) seg.take(seg.size() - keep);
                    if (speechRun >= START_FRAMES) { inSpeech = true; silenceRun = 0; segStart = processed - seg.size(); }
                    continue;
                }
                silenceRun = speech ? 0 : silenceRun + 1;
                if (silenceRun >= endSilence || seg.size() >= maxSeg) {
                    emit(out, seg, segStart);
                    seg = new FloatList(); inSpeech = false; speechRun = 0;
                    if (progress != null) progress.update(processed * 1000L / RATE, out.size());
                }
            }
        }
        if (inSpeech && seg.size() > 0) emit(out, seg, segStart);
        if (progress != null) progress.update(processed * 1000L / RATE, out.size());
        return out;
    }

    private void emit(List<Segment> out, FloatList seg, long startSample) {
        float[] pcm = seg.toArray();
        String text = asr.transcribe(pcm, RATE);
        text = text == null ? "" : text.trim();
        if (!text.isEmpty()) out.add(new Segment(startSample * 1000L / RATE, (startSample + pcm.length) * 1000L / RATE, text));
    }

    /** "[00:12] texto" lines, one per segment. */
    public static String toText(List<Segment> segs) {
        StringBuilder b = new StringBuilder();
        for (Segment s : segs) b.append(s).append('\n');
        return b.toString().trim();
    }

    static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }

    /** Streaming linear resampler to 16 kHz that keeps its position across blocks. */
    static final class Resampler {
        final double step; double pos; float last; boolean primed;
        Resampler(int from) { step = (double) from / RATE; }
        float[] push(float[] x, int n) {
            if (step == 1.0) return Arrays.copyOf(x, n);
            FloatList y = new FloatList();
            // Positions are relative to the previous block's last sample (index -1).
            while (true) {
                double p = pos;
                int k = (int) Math.floor(p);
                if (k + 1 >= n) break;
                float a = k < 0 ? (primed ? last : x[0]) : x[k], c = x[k + 1];
                double fr = p - k;
                y.add((float) (a + (c - a) * fr));
                pos += step;
            }
            pos -= n;
            if (n > 0) { last = x[n - 1]; primed = true; }
            return y.toArray();
        }
    }

    /** Growable float array (no boxing). */
    static final class FloatList {
        float[] a = new float[4096]; int n;
        void add(float v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
        void add(float[] v) { for (float x : v) add(x); }
        void addAll(FloatList o) { for (int i = 0; i < o.n; i++) add(o.a[i]); }
        int size() { return n; }
        float[] toArray() { return Arrays.copyOf(a, n); }
        /** Removes and returns the first {@code k} values. */
        float[] take(int k) { float[] h = Arrays.copyOf(a, k); System.arraycopy(a, k, a, 0, n - k); n -= k; return h; }
    }

    // ---- WAV streaming ----

    /** A WAV file read in blocks (PCM 16/24/32-bit or float 32), channels averaged to mono. */
    public static PcmSource wav(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16));
        byte[] h = new byte[12];
        in.readFully(h);
        ByteBuffer hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        if (hb.getInt(0) != 0x46464952 || hb.getInt(8) != 0x45564157) throw new IOException("não é um arquivo WAV");
        int format = -1, channels = 0, rate = 0, bits = 0;
        byte[] ch = new byte[8];
        while (true) {
            in.readFully(ch);
            ByteBuffer cb = ByteBuffer.wrap(ch).order(ByteOrder.LITTLE_ENDIAN);
            int id = cb.getInt(0); long size = cb.getInt(4) & 0xffffffffL;
            if (id == 0x20746d66) {
                byte[] fmt = new byte[(int) size];
                in.readFully(fmt);
                ByteBuffer fb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN);
                format = fb.getShort(0) & 0xffff; channels = fb.getShort(2); rate = fb.getInt(4); bits = fb.getShort(14);
                if (format == 0xFFFE && size >= 26) format = fb.getShort(24) & 0xffff;
                if ((size & 1) == 1) in.skipBytes(1);
            } else if (id == 0x61746164) {
                break;
            } else {
                long skip = size + (size & 1);
                while (skip > 0) { int s = in.skipBytes((int) Math.min(skip, Integer.MAX_VALUE)); if (s <= 0) throw new EOFException(); skip -= s; }
            }
        }
        if (format < 0 || channels <= 0 || rate <= 0) throw new IOException("WAV sem cabeçalho de formato");
        if (!(format == 1 && (bits == 16 || bits == 24 || bits == 32)) && !(format == 3 && bits == 32)) throw new IOException("formato de WAV não suportado: " + format + "/" + bits + " bits");
        final int bytes = bits / 8, chans = channels, fmtCode = format, sr = rate;
        return new PcmSource() {
            final byte[] buf = new byte[bytes * chans * 4096];
            @Override public int sampleRate() { return sr; }
            @Override public int read(float[] out) throws IOException {
                int frames = Math.min(out.length, buf.length / (bytes * chans));
                int want = frames * bytes * chans, got = 0;
                while (got < want) { int r = in.read(buf, got, want - got); if (r < 0) break; got += r; }
                int n = got / (bytes * chans);
                if (n == 0) return -1;
                ByteBuffer bb = ByteBuffer.wrap(buf, 0, n * bytes * chans).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < n; i++) {
                    float sum = 0;
                    for (int c = 0; c < chans; c++) {
                        int o = (i * chans + c) * bytes;
                        float v;
                        if (fmtCode == 3) v = bb.getFloat(o);
                        else if (bytes == 2) v = bb.getShort(o) / 32768f;
                        else if (bytes == 3) v = ((bb.get(o) & 0xff) | (bb.get(o + 1) & 0xff) << 8 | bb.get(o + 2) << 16) / 8388608f;
                        else v = bb.getInt(o) / 2147483648f;
                        sum += v;
                    }
                    out[i] = sum / chans;
                }
                return n;
            }
            @Override public void close() throws IOException { in.close(); }
        };
    }
}
