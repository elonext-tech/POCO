package tech.elonext.ai.voice;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The own voice with another behind it. From the first sentence the own one cannot make, that sentence and the rest of
 * the answer belong to the other: they never speak at the same time nor out of order. The next answer starts with the own one again.
 */
public final class BackedOutput implements SpokenOutput {
    private final SpeechOutput own;
    private final Supplier<SpokenOutput> other;
    private final Consumer<String> onHandedOver;
    private volatile SpokenOutput spare;
    private long current = -1, handed = -1, spareGen;

    /** {@code l} hears about the own voice only; the other reports to the listener it was made with. */
    public BackedOutput(SpeechEngines.Synthesizer tts, SpeechOutput.Player player, SpeechOutput.Listener l, Supplier<SpokenOutput> other, Consumer<String> onHandedOver) {
        this.other = other; this.onHandedOver = onHandedOver;
        own = new SpeechOutput(tts, player, new SpeechOutput.Listener() {
            @Override public void onSpeaking(boolean on) { l.onSpeaking(on); }
            @Override public void onChunk(String text) { l.onChunk(text); }
            @Override public void onError(String message) { l.onError(message); }
            @Override public void onUnsaid(long gen, SpeechPlanner.Chunk c, String why) { handOver(gen, c, why); }
        });
    }

    private void handOver(long gen, SpeechPlanner.Chunk c, String why) {
        SpokenOutput o = other.get();     // without the lock: whoever makes it may hold one that a caller of this voice also takes
        synchronized (this) {
            if (gen != current || handed == gen) return;
            spare = o;
            spareGen = spare.begin();
            handed = gen;
            spare.enqueue(spareGen, c);
            for (SpeechPlanner.Chunk rest : own.handOver(gen)) spare.enqueue(spareGen, rest);
        }
        onHandedOver.accept(why);
    }

    @Override public synchronized long begin() { hush(); return current = own.begin(); }
    @Override public synchronized void enqueue(long gen, SpeechPlanner.Chunk c) {
        if (gen == handed && gen == current) spare.enqueue(spareGen, c); else own.enqueue(gen, c);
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
