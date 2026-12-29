package tech.elonext.ai.storage;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** The app's own temporary folder, kept under a ceiling: what was forgotten there goes, the oldest first. Links are never followed. */
public final class TempFiles {
    private TempFiles() {}

    /** Ceiling of the temporary folder, and how old something has to be to count as forgotten. */
    public static final long LIMIT = 32L << 20, OLD_MS = 7 * 86_400_000L, IN_USE_MS = 3_600_000L;

    /** An update left halfway goes on from where it stopped: it counts by age, not by the ceiling. */
    public static final String UPDATE = "atualizacao";

    private static final class Entry {
        final Path path; final long bytes, time;
        Entry(Path p, long b, long t) { path = p; bytes = b; time = t; }
        boolean update() { return path.getFileName().toString().equals(UPDATE); }
    }

    /** Bytes in the folder now. */
    public static long size(File folder) { long n = 0; for (Entry e : entries(folder)) n += e.bytes; return n; }

    /**
     * Erases what is older than a week and then the oldest until the folder fits the ceiling. What changed in the last hour
     * may be in use and stays. With "all", the owner asked: everything goes but what may be in use or an update still to be finished. Returns the bytes that left.
     */
    public static long trim(File folder, long limit, long now, boolean all) {
        List<Entry> found = entries(folder);
        found.sort(Comparator.comparingLong(e -> e.time));
        long total = 0, gone = 0;
        for (Entry e : found) if (!e.update()) total += e.bytes;
        for (Entry e : found) {
            if (now - e.time < IN_USE_MS) continue;
            if (now - e.time < OLD_MS && (e.update() || !all && total <= limit)) continue;
            long[] left = {0};
            try { erase(e.path, left); } catch (IOException x) { /* what went is counted, the rest waits for the next time */ }
            gone += left[0];
            if (!e.update()) total -= left[0];
        }
        return gone;
    }

    private static List<Entry> entries(File folder) {
        List<Entry> out = new ArrayList<>();
        String[] names = folder == null || Files.isSymbolicLink(folder.toPath()) ? null : folder.list();
        if (names != null) for (String n : names) {
            Path p = folder.toPath().resolve(n);
            long[] seen = {0, 0};
            try {
                Files.walkFileTree(p, new SimpleFileVisitor<Path>() {
                    @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) { if (a.isRegularFile()) seen[0] += a.size(); seen[1] = Math.max(seen[1], a.lastModifiedTime().toMillis()); return FileVisitResult.CONTINUE; }
                    @Override public FileVisitResult visitFileFailed(Path f, IOException e) { return FileVisitResult.CONTINUE; }
                    @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) { seen[1] = Math.max(seen[1], a.lastModifiedTime().toMillis()); return FileVisitResult.CONTINUE; }
                });
            } catch (IOException e) { continue; }
            out.add(new Entry(p, seen[0], seen[1]));
        }
        return out;
    }

    /** Erases a file or a folder without following links: by default a link is visited as a file, so it goes and its target stays. "gone" grows with each file that really left. */
    public static void erase(Path p, long[] gone) throws IOException {
        Files.walkFileTree(p, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException { long n = a.isRegularFile() ? a.size() : 0; Files.delete(f); gone[0] += n; return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException { if (e != null) throw e; Files.delete(d); return FileVisitResult.CONTINUE; }
        });
    }
}
