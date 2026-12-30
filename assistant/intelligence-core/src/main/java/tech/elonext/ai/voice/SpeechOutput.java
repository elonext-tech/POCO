package tech.elonext.ai.voice;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Streaming speech output: chunks are queued as soon as they are known, the next chunk is synthesized
 * while the current one plays (only one ahead, so memory stays small), and {@link #cancel()} (barge-in, "pare", a new request) drops
 * the queue and stops playback at once. Every chunk carries the generation it belongs to, so audio
 * synthesized for a cancelled answer is never played.
 */
public final class SpeechOutput implements SpokenOutput {
    public interface Player {
        /** Blocks until played or stopped. */
        void play(float[] pcm, int sampleRate);
        void stop();
        /** Called before {@link #play}, never after the {@link #stop} of a cancelled answer: forgets an earlier stop. */
        default void arm() {}
        /** The answer ended by itself: give the audio focus back. */
        default void idle() {}
        /** Silence between chunks (the pause of the plan). */
        void pause(int ms);
    }

    public interface Listener {
        /** True when the first sound starts, never while it is still being made; false when it ends, or when nothing came of it. */
        default void onSpeaking(boolean speaking) {}
        default void onChunk(String text) {}
        default void onError(String message) {}
        /** A sentence is about to be heard: for how long its sound was waited for, and how long it lasts. */
        default void onMade(int waitedMs, int soundMs) {}
        /** This voice could not make a sentence of the answer in progress: another one has to say it, or it would be lost in silence. */
        default void onUnsaid(long generation, SpeechPlanner.Chunk c, String why) { onError(why); }
    }

    private final SpeechEngines.Synthesizer tts;
    private final Player player;
    private final Listener listener;
    private final Deque<Item> queue = new ArrayDeque<>();
    private final AtomicLong generation = new AtomicLong();
    private volatile float speed = 1.0f;
    private volatile int speaker;
    private volatile float volume = 1.0f;
    private Thread worker;
    private boolean speaking, closed;

    private static final class Item {
        final long gen; final SpeechPlanner.Chunk chunk;
        /** The audio being made ahead of time; null until someone needs it. */
        java.util.concurrent.FutureTask<float[]> audio;
        Item(long gen, SpeechPlanner.Chunk chunk) { this.gen = gen; this.chunk = chunk; }
    }

    private boolean playing;
    /** The answer told as "speaking", or -1. Worker thread only. */
    private long told = -1;
    /** The sentence being made and not heard yet, and since when the queue waits for its first sound. */
    private Item making;
    private long waitingSince, handed = -1;

    public SpeechOutput(SpeechEngines.Synthesizer tts, Player player, Listener listener) {
        this.tts = tts; this.player = player; this.listener = listener;
    }

    public void setSpeed(float s) { speed = Math.max(0.6f, Math.min(1.6f, s)); }
    public void setVolume(float v) { volume = Math.max(0f, Math.min(1f, v)); }
    public void setSpeaker(int id) { speaker = Math.max(0, id); }
    public float speed() { return speed; }

    /** The owner's speed multiplied by the style's, within the engines' range (0.6–1.6). */
    static float effectiveSpeed(float owner, float style) { return Math.max(0.6f, Math.min(1.6f, owner * style)); }

    /** Starts a new answer: whatever was queued or playing for the previous one is dropped. */
    public long begin() { cancel(); return generation.get(); }

    public synchronized void enqueue(long gen, SpeechPlanner.Chunk c) {
        if (closed || gen != generation.get()) return;
        if (gen == handed) return;
        if (queue.isEmpty() && !playing && making == null) waitingSince = System.nanoTime();
        queue.addLast(new Item(gen, c));
        if (playing) ahead();
        ensureWorker();
        notifyAll();
    }

    public synchronized boolean speaking() { return speaking && handed != generation.get() || !queue.isEmpty(); }

    public synchronized void cancel() { generation.incrementAndGet(); queue.clear(); notifyAll(); player.stop(); }

    /** The voice may be closed right after: a sentence being synthesized ends on its own and is not played. */
    public synchronized void close() { closed = true; cancel(); }

    /** Starts the next sentence while the current one is heard. Called with the lock. */
    private void ahead() {
        Item next = queue.peekFirst();
        if (closed || next == null || next.audio != null) return;
        next.audio = new java.util.concurrent.FutureTask<>(() -> next.gen == generation.get() ? pcm(next.chunk) : new float[0]);
        Thread t = new Thread(next.audio, "elx-tts-next");
        t.setDaemon(true);
        t.start();
    }

    private float[] pcm(SpeechPlanner.Chunk c) {    // the owner's speed times the style's; the owner's voice unless one was chosen for the style
        float[] pcm = tts.synthesize(c.text, c.speaker >= 0 ? c.speaker : speaker, effectiveSpeed(speed, c.speedFactor));
        if (mute(pcm)) return new float[0];
        if (pcm.length > 0 && Intonation.isQuestion(c.text)) pcm = Intonation.questionRise(pcm, tts.sampleRate());   // the voice alone barely rises (ProsodyIT)
        if (volume < 1f) for (int i = 0; i < pcm.length; i++) pcm[i] *= volume;
        return pcm;
    }

    /** Some processors make the model return the right length with almost no sound: it is a failure, not a quiet voice. */
    static boolean mute(float[] pcm) {
        for (float x : pcm) if (Math.abs(x) >= 0.02f) return false;
        return true;
    }

    private float[] audio(Item it) {
        if (it.audio == null) return pcm(it.chunk);
        try { return it.audio.get(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return new float[0]; }
        catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof UnsatisfiedLinkError) throw (UnsatisfiedLinkError) e.getCause();
            throw e.getCause() instanceof RuntimeException ? (RuntimeException) e.getCause() : new IllegalStateException(e.getCause());
        }
    }

    private void ensureWorker() {
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(this::loop, "elx-tts");
        worker.setDaemon(true);
        worker.start();
    }

    private void loop() {
        while (true) {
            Item it;
            // Reports go out without the lock: whoever listens may call back or wait for a thread that does.
            if (!hasNext()) { quiet(); if (!awaitNext()) return; }
            synchronized (this) {
                it = queue.pollFirst();
                if (it == null || it.gen != generation.get()) continue;
                making = it; waitingSince = System.nanoTime();
                speaking = true;     // with the poll: speaking() never says "no" between the two
            }
            if (told >= 0 && told != it.gen) { told = -1; listener.onSpeaking(false); }     // the one before was cut; this one has no sound yet
            try {
                long began = System.nanoTime();
                float[] pcm = audio(it);
                int tookMs = (int) ((System.nanoTime() - began) / 1_000_000);
                if (pcm.length == 0) { unsaid(it, "a voz não gerou som"); continue; }
                synchronized (this) {
                    if (it.gen != generation.get() || it.gen == handed) continue;          // cancelled or given to another voice while synthesizing
                    making = null;
                    player.arm();
                    playing = true;
                    ahead();
                }
                if (told < 0) { told = it.gen; listener.onSpeaking(true); }
                listener.onMade(tookMs, (int) (pcm.length * 1000L / tts.sampleRate()));
                listener.onChunk(it.chunk.text);
                player.play(pcm, tts.sampleRate());
                if (it.gen == generation.get()) player.pause(it.chunk.pauseAfterMs);
            } catch (RuntimeException | UnsatisfiedLinkError e) { unsaid(it, "síntese falhou: " + e.getMessage()); }
            finally { synchronized (this) { playing = false; making = null; waitingSince = System.nanoTime(); } }
        }
    }

    /** Nothing to say about an answer already dropped, nor about a sentence without words. */
    private void unsaid(Item it, String why) {
        synchronized (this) { if (closed || it.gen != generation.get() || it.gen == handed) return; making = it; }
        if (it.chunk.text.chars().anyMatch(Character::isLetterOrDigit)) listener.onUnsaid(it.gen, it.chunk, why);
    }

    /** Whether the next sentence is taking more than {@code baseMs} plus {@code perCharMs} for each letter: a long one takes longer in any voice. */
    synchronized boolean late(int baseMs, int perCharMs) {
        Item next = making != null && making.gen == generation.get() ? making : playing ? null : queue.peekFirst();
        return next != null && next.gen != handed && (System.nanoTime() - waitingSince) / 1_000_000 > baseMs + (long) perCharMs * next.chunk.text.length();
    }

    /**
     * Gives up the sentence not heard yet and what is still queued of that answer, in order, so that another voice says it.
     * The answer stays the current one. With {@code baseMs} >= 0 only if it is still {@link #late}: the sound may have come meanwhile.
     */
    synchronized java.util.List<SpeechPlanner.Chunk> handOver(long gen, int baseMs, int perCharMs) {
        java.util.List<SpeechPlanner.Chunk> rest = new java.util.ArrayList<>();
        if (gen != generation.get() || gen == handed || baseMs >= 0 && !late(baseMs, perCharMs)) return rest;
        handed = gen;
        if (making != null && making.gen == gen) rest.add(making.chunk);
        for (Item it : queue) if (it.gen == gen) rest.add(it.chunk);
        queue.clear();
        return rest;
    }

    private synchronized boolean hasNext() { return !closed && !queue.isEmpty(); }

    private synchronized boolean awaitNext() {
        while (queue.isEmpty() && !closed) { try { wait(); } catch (InterruptedException e) { return false; } }
        return !closed;
    }

    private void quiet() {
        synchronized (this) { if (!speaking) return; speaking = false; player.idle(); }
        told = -1;
        listener.onSpeaking(false);
    }
}
