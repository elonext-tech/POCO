package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.util.Json;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * A licensed dataset published as JSON Lines, plain or gzip (recognized by content, since downloaded sources are stored
 * without their extension), read in fixed groups of records so a build can pause and resume like a Parquet one. Fields
 * become pack rows through a {@link ColumnMap}. Read sequentially: a group follows the previous one without re-reading
 * the file; a resumed build skips to its group once. A line that is not a JSON object is skipped, never guessed.
 */
final class JsonlSource implements PackBuilder.Source {
    static final int GROUP = 500;

    private final File file;
    private final ColumnMap map;
    private final int groups;
    private BufferedReader in;
    private int next;          // group the reader is positioned at
    private long line;         // records read so far (0-based ordinal of the next one)

    JsonlSource(File file, ColumnMap map) throws IOException {
        this.file = file; this.map = map;
        long n = 0;
        try (BufferedReader r = reader(file)) { for (String l; (l = r.readLine()) != null; ) if (!l.trim().isEmpty()) n++; }
        groups = (int) ((n + GROUP - 1) / GROUP);
    }

    /** True for a gzip stream or a file whose first non-blank byte opens a JSON object. */
    static boolean looksLikeJsonl(File f) {
        try (InputStream s = new BufferedInputStream(new FileInputStream(f))) {
            int a = s.read(), b = s.read();
            if (a == 0x1f && b == 0x8b) return true;
            for (int c = a; c >= 0; c = s.read()) {
                if (c == '{') return true;
                if (c != ' ' && c != '\n' && c != '\r' && c != '\t' && c != 0xEF && c != 0xBB && c != 0xBF) return false;
            }
        } catch (IOException e) { return false; }
        return false;
    }

    private static BufferedReader reader(File f) throws IOException {
        InputStream s = new BufferedInputStream(new FileInputStream(f), 1 << 16);
        s.mark(2);
        int a = s.read(), b = s.read();
        s.reset();
        if (a == 0x1f && b == 0x8b) s = new GZIPInputStream(s, 1 << 16);
        return new BufferedReader(new InputStreamReader(s, StandardCharsets.UTF_8), 1 << 16);
    }

    @Override public int groups() { return groups; }

    @Override public List<String[]> read(int g) throws IOException {
        if (in == null || g < next) { close(); in = reader(file); next = 0; line = 0; }
        while (next < g) { skipRecords(GROUP); next++; }
        List<String[]> out = new ArrayList<>(GROUP);
        int seen = 0;
        for (String l; seen < GROUP && (l = in.readLine()) != null; ) {
            if (l.trim().isEmpty()) continue;
            seen++;
            long ordinal = ++line;
            Map<String, Object> rec;
            try { rec = Json.object(l); } catch (IllegalArgumentException e) { continue; }
            String[] row = map.row(rec, ordinal);
            if (row != null) out.add(row);
        }
        next = g + 1;
        return out;
    }

    private void skipRecords(int n) throws IOException {
        for (int seen = 0; seen < n; ) {
            String l = in.readLine();
            if (l == null) return;
            if (!l.trim().isEmpty()) { seen++; line++; }
        }
    }

    @Override public void close() throws IOException { if (in != null) { in.close(); in = null; } }
}
