package tech.elonext.ai.voice;

import java.util.List;

/**
 * A light detector of the names that wake the assistant. It runs on this phone, hears only while the voice detector says
 * somebody is speaking, and writes nothing down. Optional: without one the names are looked for in the recognized text.
 */
public interface WakeSpotter extends AutoCloseable {
    final class Hit {
        public final String name;
        public final double score;
        /** Where the name ended, in samples given to {@link #feed} since the last {@link #reset}. */
        public final long endSample;
        public Hit(String name, double score, long endSample) { this.name = name; this.score = score; this.endSample = endSample; }
    }

    /** The names it knows. A name outside this list still needs a recognizer. */
    List<String> names();
    /** The next {@code n} samples, mono at 16 kHz; null while no name was heard. */
    Hit feed(float[] pcm16k, int n);
    /** The next samples do not follow the previous ones. */
    void reset();
    @Override void close();
}
