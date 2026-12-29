package tech.elonext.ai.voice;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The own voice with another behind it. From the first sentence the own one cannot make, or takes too long to make, that sentence and the rest of
 * the answer belong to the other: they never speak at the same time nor out of order. The next answer starts with the own one again.
 */
public final class BackedOutput implements SpokenOutput {
    private final SpeechOutput own;
    private final Supplier<SpokenOutput> other;
    private final Consumer<String> onHandedOver;
    private volatile SpokenOutput spare;
    private boolean watching;
    private long current = -1, handed = -1, spareGen;

    /** Longer than this without a sound looks like no answer at all: on a phone a sentence takes about one second. */
    static final int PATIENCE_MS = 5000;
    private final int patienceMs;

    /** {@code l} hears about the own voice only; the other reports to the listener it was made with. */
    public BackedOutput(SpeechEngines.Synthesizer tts, SpeechOutput.Player player, SpeechOutput.Listener l, Supplier<SpokenOutput> other, Consumer<String> onHandedOver) { this(tts, player, l, other, onHandedOver, PATIENCE_MS); }

    BackedOutput(SpeechEngines.Synthesizer tts, SpeechOutput.Player player, SpeechOutput.Listener l, Supplier<SpokenOutput> other, Consumer<String> onHandedOver, int patienceMs) {
        this.patienceMs = patienceMs; this.other = other; this.onHandedOver = onHandedOver;
        own = new SpeechOutput(tts, player, new SpeechOutput.Listener() {
            @Override public void onSpeaking(boolean on) { l.onSpeaking(on); }
            @Override public void onChunk(String text) { l.onChunk(text); }
            @Override public void onError(String message) { l.onError(message); }
            @Override public void onUnsaid(long gen, SpeechPlanner.Chunk c, String why) { handOver(gen, c, why); }
        });
    }

    /** {@code c}: the sentence that failed, or null when the own voice is only taking too long. */
    private void handOver(long gen, SpeechPlanner.Chunk c, String why) {
        SpokenOutput o = other.get();     // without the lock: whoever makes it may hold one that a caller of this voice also takes
        synchronized (this) {
            if (gen != current || handed == gen) return;
            java.util.List<SpeechPlanner.Chunk> rest = own.handOver(gen);
            if (c == null && rest.isEmpty()) return;
            spare = o;
            spareGen = o.begin();
            handed = gen;
            if (c != null) o.enqueue(spareGen, c);
            for (SpeechPlanner.Chunk r : rest) o.enqueue(spareGen, r);
        }
        onHandedOver.accept(why);
    }

    /** One watcher at a time, alive only while the own voice has something to say. */
    private void watch() {
        if (watching) return;
        watching = true;
        Thread t = new Thread(() -> {
            while (true) {
                try { Thread.sleep(Math.min(250, patienceMs)); } catch (InterruptedException e) { return; }
                long gen; boolean late;
                synchronized (this) {
                    gen = current;
                    late = own.waitingMs() > patienceMs;
                    if (!late && !own.speaking()) { watching = false; return; }
                }
                if (late) handOver(gen, null, "demorou mais de " + patienceMs / 1000 + " s");
            }
        }, "elx-tts-watch");
        t.setDaemon(true);
        t.start();
    }

    @Override public synchronized long begin() { hush(); return current = own.begin(); }
    @Override public synchronized void enqueue(long gen, SpeechPlanner.Chunk c) {
        if (gen == handed && gen == current) spare.enqueue(spareGen, c); else { own.enqueue(gen, c); watch(); }
    }
    @Override public synchronized void cancel() { current = -1; own.cancel(); hush(); }
    /** Without the lock: asked from inside the reports of the other voice, which may be waiting for it. */
    @Override public boolean speaking() { SpokenOutput s = spare; return own.speaking() || s != null && s.speaking(); }
    private void hush() { handed = -1; if (spare != null) { spare.cancel(); spare = null; } }

    @Override public void setSpeed(float s) { own.setSpeed(s); }
    @Override public void setVolume(float v) { own.setVolume(v); }
    public void setSpeaker(int id) { own.setSpeaker(id); }
    /** The other voice is not closed: it does not belong to this one. */
    @Override public synchronized void close() { cancel(); own.close(); }
}
