package tech.elonext.ai.governor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Crash recovery without restart loops (MASTER §40). The app records each crash of its own process (time and
 * exception class only, never the message, which may hold user text). If it crashed {@code limit} times within
 * {@code windowMs}, the next start is in safe mode: nothing heavy is started automatically (packs, indexing,
 * copies, models) until the owner leaves safe mode or the window passes. Android restarts the app; this only
 * decides how much the app does by itself after such a restart.
 */
public final class CrashLoop {
    private final File file;
    private final LongSupplier clock;
    private final int limit;
    private final long windowMs;

    public CrashLoop(File file, LongSupplier clock, int limit, long windowMs) { this.file = file; this.clock = clock; this.limit = limit; this.windowMs = windowMs; }

    /** Called from the uncaught-exception handler; must not throw. Keeps only recent entries. */
    public synchronized void record(Throwable t) {
        try {
            List<String> keep = recent();
            keep.add(clock.getAsLong() + " " + (t == null ? "?" : t.getClass().getName()));
            while (keep.size() > 20) keep.remove(0);
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), keep, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException ignored) { }
    }

    /** Crashes inside the window, oldest first ("epoch-ms class"). */
    public synchronized List<String> recent() {
        List<String> out = new ArrayList<>();
        if (!file.isFile()) return out;
        long since = clock.getAsLong() - windowMs;
        try {
            for (String l : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                int sp = l.indexOf(' ');
                try { if (sp > 0 && Long.parseLong(l.substring(0, sp)) >= since) out.add(l); } catch (NumberFormatException ignored) { }
            }
        } catch (IOException ignored) { }
        return out;
    }

    public boolean safeMode() { return recent().size() >= limit; }

    /** The owner leaves safe mode: the crash history is cleared. */
    public synchronized void clear() { if (file.exists() && !file.delete()) file.deleteOnExit(); }
}
