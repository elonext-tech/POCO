package tech.elonext.ai.voice;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Speech through an engine that has its own queue and reports each utterance by id (Android's TextToSpeech). Keeps
 * what the engine does not: which answer an utterance belongs to, whether anything is still being said, and one
 * "started" and one "finished" per stretch of speech. Late reports of a cancelled answer change nothing.
 */
public final class UtteranceOutput implements SpokenOutput {
    /** The engine. Every call returns at once; the end of each utterance is reported to {@link #finished(String)}. */
    public interface Engine {
        /** False when the engine refused it: nothing will be reported for this id. */
        boolean speak(String id, String text, int pauseAfterMs, float speed, float volume);
        void stop();
        /** Nothing left to say: give the audio focus back. */
        default void idle() {}
        default void close() {}
    }

    private final Engine engine;
    private final SpeechOutput.Listener listener;
    private final Set<String> pending = new LinkedHashSet<>();
    private long generation, next;
    private boolean speaking, closed, reported;
    private final Object reports = new Object();
    private float speed = 1f, volume = 1f;

    public UtteranceOutput(Engine engine, SpeechOutput.Listener listener) { this.engine = engine; this.listener = listener; }

    @Override public synchronized void setSpeed(float s) { speed = Math.max(0.6f, Math.min(1.6f, s)); }
    @Override public synchronized void setVolume(float v) { volume = Math.max(0f, Math.min(1f, v)); }

    @Override public long begin() { cancel(); synchronized (this) { return generation; } }

    @Override public void enqueue(long gen, SpeechPlanner.Chunk c) {
        boolean accepted;
        synchronized (this) {
            if (closed || gen != generation) return;
            String id = gen + ":" + next++;
            pending.add(id);
            accepted = engine.speak(id, c.text, c.pauseAfterMs, SpeechOutput.effectiveSpeed(speed, c.speedFactor), volume);
            if (accepted) speaking = true; else pending.remove(id);
        }
        report();
        if (!accepted) { listener.onError("a voz do aparelho não falou"); finished(""); }
    }

    /** The engine finished, dropped or failed this utterance. */
    public void finished(String id) {
        synchronized (this) {
            pending.remove(id);
            if (speaking && pending.isEmpty()) { speaking = false; engine.idle(); }
        }
        report();
    }

    /** Tells the listener the state as it is now, one report at a time, so a late "started" never follows its "finished". */
    private void report() {
        synchronized (reports) {
            boolean now = speaking();
            if (now == reported) return;
            reported = now;
            listener.onSpeaking(now);
        }
    }

    @Override public synchronized boolean speaking() { return speaking; }

    @Override public void cancel() {
        synchronized (this) { generation++; pending.clear(); engine.stop(); }
        finished("");
    }

    @Override public void close() {
        synchronized (this) { if (closed) return; closed = true; }
        cancel();
        engine.close();
    }
}
