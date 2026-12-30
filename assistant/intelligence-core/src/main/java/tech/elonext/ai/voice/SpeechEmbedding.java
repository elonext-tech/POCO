package tech.elonext.ai.voice;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;

/**
 * Turns a stream of 16 kHz audio into one 96-number description of the last 0.78 s of sound every 80 ms, with the small
 * convolutional model whose only input is the log-mel. Not thread safe: one owner, the thread that reads the audio.
 */
final class SpeechEmbedding {
    static final int SIZE = 96, STEP = 1280;
    private static final int FRAMES = 76, NEW = STEP / SpeechMel.HOP, KEEP = SpeechMel.FRAME - SpeechMel.HOP;

    interface Sink { void take(float[] vector, long endSample); }

    private final TensorModel model;
    private final SpeechMel mel = new SpeechMel();
    private final float[] audio = new float[KEEP + STEP], frames = new float[FRAMES * SpeechMel.BANDS];
    private int filled;
    private long samples;

    SpeechEmbedding(TensorModel model) {
        this.model = model;
        reset();
    }

    /** As if silence had come before: the first vector comes out after 80 ms. */
    void reset() {
        Arrays.fill(audio, 0);
        Arrays.fill(frames, (float) Math.log(1e-3));
        filled = 0;
        samples = 0;
    }

    void feed(float[] pcm, int n, Sink sink) {
        for (int at = 0; at < n; ) {
            int k = Math.min(n - at, STEP - filled);
            System.arraycopy(pcm, at, audio, KEEP + filled, k);
            at += k; filled += k; samples += k;
            if (filled < STEP) return;
            System.arraycopy(frames, NEW * SpeechMel.BANDS, frames, 0, (FRAMES - NEW) * SpeechMel.BANDS);
            for (int i = 0; i < NEW; i++) mel.frame(audio, i * SpeechMel.HOP, frames, (FRAMES - NEW + i) * SpeechMel.BANDS);
            System.arraycopy(audio, STEP, audio, 0, KEEP);
            filled = 0;
            try {
                sink.take(model.run(new Tensor(frames.clone(), 1, 1, FRAMES, SpeechMel.BANDS)).data, samples);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Every vector of one recording, from a clean start. */
    static List<float[]> of(TensorModel model, float[] pcm) {
        List<float[]> out = new ArrayList<>();
        new SpeechEmbedding(model).feed(pcm, pcm.length, (v, end) -> out.add(v));
        return out;
    }
}
