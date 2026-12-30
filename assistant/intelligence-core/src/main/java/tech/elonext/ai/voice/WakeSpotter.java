package tech.elonext.ai.voice;

import java.util.List;

/**
 * Listens for a few names in a continuous 16 kHz stream without transcribing anything. Everything stays in memory on
 * the phone. A hit says "this sounded like the name": how much it can be trusted alone depends on the name, so the
 * caller decides whether to confirm it with a recognizer first.
 */
public interface WakeSpotter extends AutoCloseable {
    /** One detection. {@link #endSample} counts samples fed since the start or the last reset; the name ended just before it. */
    final class Hit {
        public final String name;
        public final double score;
        public final long endSample;

        public Hit(String name, double score, long endSample) {
            this.name = name;
            this.score = score;
            this.endSample = endSample;
        }

        @Override public String toString() { return String.format(java.util.Locale.ROOT, "%s %.3f @%d", name, score, endSample); }
    }

    /** The names it can hear, in the order they were given. */
    List<String> names();

    /** Takes the first n samples (-1 to 1, 16 kHz, mono); null when no name was heard. */
    Hit feed(float[] pcm16k, int n);

    /** Forgets the audio heard so far; the names stay. */
    void reset();

    @Override void close();
}
