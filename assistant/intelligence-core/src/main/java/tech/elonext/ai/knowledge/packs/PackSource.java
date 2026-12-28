package tech.elonext.ai.knowledge.packs;

import java.io.*;

/**
 * A file the owner chose (file picker, USB drive), read as a stream so nothing depends on its size. The app wraps the
 * chosen document; {@link #of} wraps a plain file.
 */
public interface PackSource {
    /** File name as shown to the owner. */
    String name();
    /** Size in bytes, or -1 when the provider does not say. */
    long size();
    /** A new stream positioned at offset. */
    InputStream open(long offset) throws IOException;

    static PackSource of(File f) {
        return new PackSource() {
            @Override public String name() { return f.getName(); }
            @Override public long size() { return f.length(); }
            @Override public InputStream open(long offset) throws IOException {
                FileInputStream in = new FileInputStream(f);
                try { in.getChannel().position(offset); } catch (IOException e) { in.close(); throw e; }
                return in;
            }
        };
    }
}
