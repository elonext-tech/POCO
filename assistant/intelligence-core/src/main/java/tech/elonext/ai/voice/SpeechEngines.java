package tech.elonext.ai.voice;

/**
 * Engine contracts for the own offline voice stack. The intelligence code depends only on these; the
 * sherpa-onnx adapters (module voice-sherpa) implement them on the JVM and on Android with the same JNI
 * API, so every policy (gain, endpointing, wake word, turn-taking, speech queue) is tested against real
 * models on the host. All audio is mono float PCM in [-1, 1].
 */
public final class SpeechEngines {
    private SpeechEngines() {}

    public static final int SAMPLE_RATE = 16000;

    /** Voice activity detector working on fixed frames (Silero: 512 samples = 32 ms at 16 kHz). */
    public interface Vad extends AutoCloseable {
        int frameSize();
        /** Probability in [0,1] that the frame contains speech. Stateful: frames must arrive in order. */
        float speechProbability(float[] frame);
        void reset();
        @Override void close();
    }

    /** Offline recognizer: one call per endpointed segment (or per growing segment for partial results). */
    public interface Recognizer extends AutoCloseable {
        String id();
        String transcribe(float[] pcm, int sampleRate);
        /** The same with names that may have been said ({@link SpokenNames}); an engine that cannot use them hears as always. */
        default String transcribe(float[] pcm, int sampleRate, String names) { return transcribe(pcm, sampleRate); }
        /** Whether the names make any difference to this engine, so nobody waits for a second reading equal to the first. */
        default boolean usesNames() { return false; }
        /** False while the model still has to be loaded, so nobody waits for it before it is needed. Never blocks. */
        default boolean ready() { return true; }
        /** Hearing the same audio more than once costs only a moment of this phone. False: every turn is heard once, at its end. */
        default boolean cheap() { return true; }
        /** Why the last {@link #transcribe} was heard by no engine, in the owner's words; null when one listened, even to nothing. */
        default String trouble() { return null; }
        @Override void close();
    }

    /** Fixed-size embedding of a voice, for optional speaker verification (never the only authentication). */
    public interface SpeakerEmbedder extends AutoCloseable {
        float[] embed(float[] pcm, int sampleRate);
        @Override void close();
    }

    /** Neural speech synthesis of one sentence; long text is split before it gets here (SpeechPlanner). */
    public interface Synthesizer extends AutoCloseable {
        String id();
        int sampleRate();
        /** speed 1.0 = natural; speakerId selects a voice of multi-speaker models (0 otherwise). */
        float[] synthesize(String text, int speakerId, float speed);
        @Override void close();
    }

    /** Names the sounds of a short recording (AudioSet classes in English, most likely first). */
    public interface SoundTagger extends AutoCloseable {
        java.util.List<Sound> tag(float[] pcm, int sampleRate);
        @Override void close();
    }

    public static final class Sound {
        public final String label; public final float probability;
        public Sound(String label, float probability) { this.label = label; this.probability = probability; }
    }

    /** Speech enhancement (denoiser) of a whole segment; returns audio at the sample rate it was given. */
    public interface Denoiser extends AutoCloseable {
        String id();
        float[] denoise(float[] pcm, int sampleRate);
        @Override void close();
    }

    /**
     * Optional stage before recognition: the recognizer hears the denoised segment. Closing the result closes
     * both engines. With {@code denoiser == null} the recognizer is returned unchanged.
     */
    public static Recognizer denoised(final Recognizer asr, final Denoiser denoiser) {
        if (denoiser == null) return asr;
        return new Recognizer() {
            @Override public String id() { return asr.id() + "+" + denoiser.id(); }
            @Override public String transcribe(float[] pcm, int sampleRate) {
                return asr.transcribe(denoiser.denoise(pcm, sampleRate), sampleRate);
            }
            @Override public String transcribe(float[] pcm, int sampleRate, String names) {
                return asr.transcribe(denoiser.denoise(pcm, sampleRate), sampleRate, names);
            }
            @Override public boolean usesNames() { return asr.usesNames(); }
            @Override public boolean cheap() { return asr.cheap(); }
            @Override public String trouble() { return asr.trouble(); }
            @Override public void close() {
                try { asr.close(); } finally { denoiser.close(); }
            }
        };
    }
}
