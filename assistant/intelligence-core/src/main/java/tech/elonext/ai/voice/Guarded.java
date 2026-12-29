package tech.elonext.ai.voice;

/**
 * Native engines that can be closed from one thread while another still holds them. The sherpa objects keep a raw
 * pointer: using one after release, or releasing it twice, ends the whole app. These wait for the call in progress,
 * close once, and answer with nothing afterwards ({@link GuardedVad} does the same for the detector).
 */
public final class Guarded {
    private Guarded() {}

    public static SpeechEngines.Recognizer recognizer(final SpeechEngines.Recognizer r) {
        return new SpeechEngines.Recognizer() {
            private boolean closed;
            @Override public String id() { return r.id(); }
            @Override public synchronized String transcribe(float[] pcm, int rate) { return closed ? "" : r.transcribe(pcm, rate); }
            @Override public synchronized String transcribe(float[] pcm, int rate, String names) { return closed ? "" : r.transcribe(pcm, rate, names); }
            @Override public boolean usesNames() { return r.usesNames(); }
            @Override public synchronized void close() { if (!closed) { closed = true; r.close(); } }
        };
    }

    public static SpeechEngines.SpeakerEmbedder embedder(final SpeechEngines.SpeakerEmbedder e) {
        return new SpeechEngines.SpeakerEmbedder() {
            private boolean closed;
            @Override public synchronized float[] embed(float[] pcm, int rate) { return closed ? new float[0] : e.embed(pcm, rate); }
            @Override public synchronized void close() { if (!closed) { closed = true; e.close(); } }
        };
    }

    public static SpeechEngines.Synthesizer synthesizer(final SpeechEngines.Synthesizer s) {
        final int rate = s.sampleRate();   // native too: read once while it is certainly open
        return new SpeechEngines.Synthesizer() {
            private boolean closed;
            @Override public String id() { return s.id(); }
            @Override public int sampleRate() { return rate; }
            @Override public synchronized float[] synthesize(String text, int speaker, float speed) { return closed ? new float[0] : s.synthesize(text, speaker, speed); }
            @Override public synchronized void close() { if (!closed) { closed = true; s.close(); } }
        };
    }
}
