package tech.elonext.ai.voice;

import java.util.ArrayDeque;

/**
 * Between whoever reads the microphone and whoever understands it. Loading the recognizer takes about 4 s on the POCO and
 * a recognition is added to that; done on the reading thread, Android's own 4 s of memory overflowed and the start of the
 * next order was lost with nobody knowing. Here the reading never waits: the sound is kept in order for
 * {@link #CAPACITY} samples, and past that the oldest goes and is counted.
 *
 * <p>One writer, one thread of its own that delivers. What changes between two sounds (another microphone, silence
 * imposed by Android) travels in the same line ({@link #run}), so it applies to the right sound.
 */
public final class AudioPipe {
    /** Thirty seconds at 16 kHz: under 2 MB, and longer than any load measured. */
    public static final int CAPACITY = SpeechEngines.SAMPLE_RATE * 30;

    public interface Out {
        void onAudio(float[] samples, int n);
        /** Sound that did not fit was dropped just before the next one. */
        default void onLost(int samples) {}
        /** The delivery ended by an exception; nothing more comes. */
        default void onFailed(Throwable e) {}
    }

    private final int capacity;
    private final Out out;
    private final ArrayDeque<Object> line = new ArrayDeque<>();     // float[] or Runnable
    private final Thread thread;
    private int waiting, dropped;
    private boolean ending, closed;
    private Runnable last;

    public AudioPipe(int capacity, Out out) {
        this.capacity = capacity; this.out = out;
        thread = new Thread(this::deliver, "elx-voice-in");
        thread.setDaemon(true);
        thread.start();
    }

    /** Copies the block and returns at once. */
    public void write(float[] samples, int n) {
        float[] copy = java.util.Arrays.copyOf(samples, n);
        synchronized (line) {
            if (closed || ending) return;
            line.addLast(copy);
            waiting += n;
            for (java.util.Iterator<Object> i = line.iterator(); waiting > capacity && i.hasNext(); ) {
                Object o = i.next();
                if (!(o instanceof float[])) continue;
                i.remove();
                waiting -= ((float[]) o).length; dropped += ((float[]) o).length;
            }
            line.notifyAll();
        }
    }

    /** Something to do between the sound already written and the next, on the delivering thread. */
    public void run(Runnable r) { synchronized (line) { if (closed || ending) return; line.addLast(r); line.notifyAll(); } }

    /** Delivers what is waiting, does {@code then} and ends. */
    public void end(Runnable then) { synchronized (line) { if (closed || ending) return; ending = true; last = then; line.notifyAll(); } }

    /** Ends now: what was waiting is not delivered. Safe from any thread, more than once. */
    public void close() { synchronized (line) { closed = true; line.clear(); waiting = 0; line.notifyAll(); } }

    /** The sound waiting is thrown away; what was to be done between the blocks still is. */
    public void clear() { synchronized (line) { line.removeIf(o -> o instanceof float[]); waiting = dropped = 0; } }

    /** Samples written and not delivered yet. */
    public int waiting() { synchronized (line) { return waiting; } }

    void join(long ms) throws InterruptedException { thread.join(ms); }

    private void deliver() {
        try {
            while (true) {
                Object next; int gone;
                synchronized (line) {
                    while (line.isEmpty() && !closed && !ending) line.wait();
                    if (closed) return;
                    next = line.pollFirst();
                    if (next instanceof float[]) waiting -= ((float[]) next).length;
                    gone = next instanceof float[] ? dropped : 0;
                    if (gone > 0) dropped = 0;
                }
                if (next == null) { if (last != null) last.run(); return; }
                if (gone > 0) out.onLost(gone);
                if (next instanceof float[]) out.onAudio((float[]) next, ((float[]) next).length); else ((Runnable) next).run();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            close();
            out.onFailed(e);
        }
    }
}
