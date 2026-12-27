package tech.elonext.ai.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import tech.elonext.ai.voice.FileTranscriber;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * T41: any audio file Android can decode (MP3, M4A/AAC, OGG/Opus, FLAC, AMR, WAV) read as mono PCM blocks with the
 * platform decoder (MediaExtractor + MediaCodec), on the phone. WAV is read directly by {@link FileTranscriber#wav}.
 */
final class AudioFileSource implements FileTranscriber.PcmSource {
    private final MediaExtractor ex = new MediaExtractor();
    private final MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private int rate, channels;
    private boolean inputDone, outputDone;
    private float[] pending = new float[0];
    private int pendingPos;

    static FileTranscriber.PcmSource open(Context c, Uri u) throws IOException {
        String type = c.getContentResolver().getType(u);
        if (type != null && (type.equals("audio/wav") || type.equals("audio/x-wav") || type.equals("audio/wave"))) {
            InputStream in = c.getContentResolver().openInputStream(u);
            if (in == null) throw new IOException("arquivo não abriu");
            return FileTranscriber.wav(in);
        }
        return new AudioFileSource(c, u);
    }

    private AudioFileSource(Context c, Uri u) throws IOException {
        ex.setDataSource(c, u, null);
        int track = -1;
        MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
        }
        if (track < 0) { ex.release(); throw new IOException("o arquivo não tem faixa de áudio"); }
        ex.selectTrack(track);
        rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        try {
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
        } catch (IOException | RuntimeException e) {
            ex.release();
            throw new IOException("o Android não decodifica este formato: " + e.getMessage(), e);
        }
    }

    @Override public int sampleRate() { return rate; }

    @Override public int read(float[] out) throws IOException {
        int n = 0;
        while (n < out.length) {
            if (pendingPos < pending.length) {
                int k = Math.min(out.length - n, pending.length - pendingPos);
                System.arraycopy(pending, pendingPos, out, n, k);
                n += k; pendingPos += k;
                continue;
            }
            if (outputDone) break;
            decodeSome();
        }
        return n == 0 && outputDone ? -1 : n;
    }

    private void decodeSome() throws IOException {
        try {
            if (!inputDone) {
                int in = codec.dequeueInputBuffer(10_000);
                if (in >= 0) {
                    ByteBuffer b = codec.getInputBuffer(in);
                    int size = b == null ? -1 : ex.readSampleData(b, 0);
                    if (size < 0) { codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true; }
                    else { codec.queueInputBuffer(in, 0, size, ex.getSampleTime(), 0); ex.advance(); }
                }
            }
            int o = codec.dequeueOutputBuffer(info, 10_000);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat f = codec.getOutputFormat();
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            } else if (o >= 0) {
                ByteBuffer b = codec.getOutputBuffer(o);
                if (b != null && info.size > 0) {
                    b.position(info.offset); b.limit(info.offset + info.size);
                    java.nio.ShortBuffer s = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                    int frames = s.remaining() / Math.max(1, channels);
                    float[] mono = new float[frames];
                    for (int i = 0; i < frames; i++) {
                        float sum = 0;
                        for (int ch = 0; ch < channels; ch++) sum += s.get(i * channels + ch) / 32768f;
                        mono[i] = sum / channels;
                    }
                    pending = mono; pendingPos = 0;
                }
                codec.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
            }
        } catch (IllegalStateException e) {
            throw new IOException("o decodificador parou: " + e.getMessage(), e);
        }
    }

    @Override public void close() {
        try { codec.stop(); } catch (IllegalStateException ignored) { }
        codec.release();
        ex.release();
    }
}
