package tech.elonext.ai.voice;

/**
 * A detector that can be closed while the microphone thread still holds it. The native detector crashes the app when it
 * is used after release ("VoiceActivityDetector pointer is null", POCO, 2026-12-21): after {@link #close()} this one
 * answers "no speech" and never reaches the native object, and close waits for a frame that is being computed.
 */
public final class GuardedVad implements SpeechEngines.Vad {
    private final SpeechEngines.Vad vad;
    private final int frame;
    private boolean closed;

    public GuardedVad(SpeechEngines.Vad vad) { this.vad = vad; frame = vad.frameSize(); }

    @Override public int frameSize() { return frame; }
    @Override public synchronized float speechProbability(float[] f) { return closed ? 0f : vad.speechProbability(f); }
    @Override public synchronized void reset() { if (!closed) vad.reset(); }
    @Override public synchronized void close() { if (!closed) { closed = true; vad.close(); } }
    public synchronized boolean closed() { return closed; }
}
