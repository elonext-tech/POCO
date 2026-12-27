package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.storage.Db;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Builds a knowledge pack (one SQLite file) from licensed article datasets in Parquet (id, url, title, text). Runs on
 * the phone, in the background, from source files downloaded and verified by SHA-256 against pinned revisions, so no
 * pack hosting of our own is needed and the content is exactly the published one.
 *
 * <p>Pack layout: {@code meta(key, value)}, {@code articles(id, title, url)}, {@code chunks(id, article, ord, heading,
 * body)} with the text DEFLATE-compressed, and {@code chunk_fts}, a contentless FTS4 index (matchinfo/BM25 need no
 * stored text). Measured on a real 184k-article shard this takes the file from 781 MB to the size in
 * KNOWLEDGE_PACKS.md. One pack file is built per source shard, so each source can be deleted right after. Chunks are paragraphs
 * grouped up to ~800 characters under their section, prefixed with the article title so the lexical index and the
 * reranker see what each passage is about. The build is resumable: progress is committed per row group.
 */
public final class PackBuilder {
    public static final int FORMAT = 2;
    static final int CHUNK_CHARS = 800;
    /** Closing sections that carry no prose worth retrieving. */
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
        "referencias", "referências", "ligacoes externas", "ligações externas", "bibliografia", "ver tambem", "ver também", "notas", "leitura adicional", "notas e referencias", "notas e referências"));

    public static final class Progress {
        public int shard, group, groups; public long articles, chunks;
        @Override public String toString() { return "arquivo " + (shard + 1) + ", grupo " + group + "/" + groups + " — " + articles + " artigos, " + chunks + " trechos"; }
    }

    public interface Listener { void progress(Progress p); }

    /** Rows {id, url, title, text} of a source file, plus {domain, domain name, other questions} in a {@link TextPack}, in fixed groups (the unit of resumption). */
    interface Source extends java.io.Closeable {
        int groups() throws IOException;
        List<String[]> read(int g) throws IOException;
    }

    static String zimDate(File f) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            byte[] h = new byte[4];
            in.readFully(h);
            if (ZimReader.le32(h, 0) != ZimReader.MAGIC) return null;
        } catch (IOException e) { return null; }
        try (ZimReader z = new ZimReader(f)) {
            String d = z.metadata("Date");
            return d != null && d.matches("\\d{4}-\\d{2}-\\d{2}") ? d : null;
        } catch (IOException e) { return null; }
    }

    /** Meta key of the catalog's column map ({@link ColumnMap}, JSON); absent for the wikimedia layout. */
    public static final String COLUMNS = "columns";

    /** Rows in the row groups before g (ordinal ids of mapped Parquet sources). */
    static long rowsBefore(ParquetReader p, int g) { long n = 0; for (int i = 0; i < g; i++) n += p.rowsIn(i); return n; }

    /**
     * A Parquet file (wikimedia layout, or any flat text table with a column map), JSON Lines plain or gzip (by content),
     * a Kiwix ZIM file (by its signature), or a text pack (by name).
     */
    static Source open(File f, Map<String, String> meta) throws IOException {
        if (TextPack.isTextPack(f)) return TextPack.open(f);
        boolean zim;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            byte[] h = new byte[4];
            in.readFully(h);
            zim = ZimReader.le32(h, 0) == ZimReader.MAGIC;
        }
        if (zim) {
            ZimReader z = new ZimReader(f);
            String own;
            try { own = z.articleBase(); } catch (IOException | RuntimeException e) { z.close(); throw e; }
            // A catalog entry of a Wikipedia file that does not state its origin keeps the address the catalog implies.
            String base = own != null ? own : meta.containsKey("imported") ? "" : "https://" + (meta.containsKey("language") ? meta.get("language") : "pt") + ".wikipedia.org/wiki/";
            return new Source() {
                @Override public int groups() throws IOException { return z.groups(); }
                @Override public List<String[]> read(int g) throws IOException { return z.read(g, base); }
                @Override public void close() throws IOException { z.close(); }
            };
        }
        ColumnMap map = ColumnMap.parse(meta.get(COLUMNS));
        if (JsonlSource.looksLikeJsonl(f)) return new JsonlSource(f, map);
        ParquetReader p = new ParquetReader(f);
        if (map == ColumnMap.WIKIMEDIA) return new Source() {
            @Override public int groups() { return p.rowGroups(); }
            @Override public List<String[]> read(int g) throws IOException { return p.read(g, "id", "url", "title", "text"); }
            @Override public void close() throws IOException { p.close(); }
        };
        // Another layout: the mapped fields, row by row through the column map (ordinal ids count rows across groups).
        List<String> fields = map.fields();
        return new Source() {
            @Override public int groups() { return p.rowGroups(); }
            @Override public List<String[]> read(int g) throws IOException {
                List<String[]> raw = p.read(g, fields.toArray(new String[0]));
                long base = rowsBefore(p, g);
                List<String[]> out = new ArrayList<>(raw.size());
                for (int i = 0; i < raw.size(); i++) {
                    Map<String, String> rec = new HashMap<>();
                    for (int c = 0; c < fields.size(); c++) rec.put(fields.get(c), raw.get(i)[c]);
                    String[] row = map.row(rec, base + i + 1);
                    if (row != null) out.add(row);
                }
                return out;
            }
            @Override public void close() throws IOException { p.close(); }
        };
    }

    private PackBuilder() {}

    public static void createSchema(Db db) {
        db.exec("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        db.exec("CREATE TABLE IF NOT EXISTS articles (id INTEGER PRIMARY KEY, title TEXT NOT NULL, url TEXT)");
        db.exec("CREATE TABLE IF NOT EXISTS chunks (id INTEGER PRIMARY KEY, article INTEGER NOT NULL, ord INTEGER NOT NULL, heading TEXT, body BLOB NOT NULL)");
        db.exec("CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts4(content=\"\", text, tokenize=unicode61 \"remove_diacritics=1\")");
        // Only text packs fill it: the domain of an article and the other ways to ask for it.
        db.exec("CREATE TABLE IF NOT EXISTS topics (article INTEGER PRIMARY KEY, domain TEXT NOT NULL, name TEXT NOT NULL, aliases TEXT NOT NULL)");
    }

    static void put(Db db, String k, String v) { db.exec("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)", k, v); }

    static String get(Db db, String k) { Db.Row r = db.first("SELECT value FROM meta WHERE key = ?", k); return r == null ? null : r.str("value"); }

    /**
     * Converts the shards into the pack. meta must carry id, title, source, license, snapshot (yyyy-MM-dd) and language.
     * Returns false if cancelled (the pack stays resumable), true when complete.
     */
    public static boolean build(Db db, List<File> shards, Map<String, String> meta, Listener listener, BooleanSupplier cancelled) throws IOException {
        createSchema(db);
        db.transaction(() -> { for (Map.Entry<String, String> e : meta.entrySet()) put(db, e.getKey(), e.getValue()); put(db, "format", String.valueOf(FORMAT)); return null; });
        // A ZIM states its own content date (metadata "Date"): that is the snapshot the answers cite, not the catalog's guess.
        for (File f : shards) {
            String d = zimDate(f);
            if (d != null) db.transaction(() -> { put(db, "snapshot", d); return null; });
        }
        if ("complete".equals(get(db, "state"))) return true;
        String resume = get(db, "resume");
        int startShard = 0, startGroup = 0;
        if (resume != null) { String[] p = resume.split(":"); startShard = Integer.parseInt(p[0]); startGroup = Integer.parseInt(p[1]); }
        Progress pr = new Progress();
        pr.articles = db.count("SELECT COUNT(*) FROM articles");
        pr.chunks = db.count("SELECT COUNT(*) FROM chunks");
        for (int s = startShard; s < shards.size(); s++) {
            try (Source r = open(shards.get(s), meta)) {
                pr.shard = s; pr.groups = r.groups();
                for (int g = s == startShard ? startGroup : 0; g < r.groups(); g++) {
                    if (cancelled.getAsBoolean()) return false;
                    List<String[]> rows = r.read(g);
                    final int fs = s, fg = g;
                    long[] added = db.transaction(() -> {
                        long a = 0, c = 0;
                        for (String[] row : rows) {
                            if (row[2] == null || row[3] == null || row[3].length() < 80) continue;
                            long id;
                            try { id = Long.parseLong(row[0]); } catch (RuntimeException e) { continue; }
                            if (db.first("SELECT 1 FROM articles WHERE id = ?", id) != null) continue; // resumed group
                            db.insert("INSERT INTO articles(id, title, url) VALUES (?,?,?)", id, row[2], row[1]);
                            a++;
                            String asks = "";
                            if (row.length > TextPack.ALIASES) {
                                db.insert("INSERT INTO topics(article, domain, name, aliases) VALUES (?,?,?,?)", id, row[TextPack.DOMAIN], row[TextPack.DOMAIN_NAME], row[TextPack.ALIASES]);
                                asks = "\n" + row[TextPack.ALIASES];
                            }
                            int ord = 0;
                            for (String[] ch : chunks(row[2], row[3])) {
                                long cid = db.insert("INSERT INTO chunks(article, ord, heading, body) VALUES (?,?,?,?)", id, ord++, ch[0], deflate(ch[1]));
                                db.exec("INSERT INTO chunk_fts(docid, text) VALUES (?, ?)", cid, ch[1] + asks);
                                c++;
                            }
                        }
                        put(db, "resume", fs + ":" + (fg + 1));
                        return new long[] {a, c};
                    });
                    pr.group = g + 1; pr.articles += added[0]; pr.chunks += added[1];
                    if (listener != null) listener.progress(pr);
                }
            }
            final String next = (s + 1) + ":0";
            db.transaction(() -> { put(db, "resume", next); return null; });
        }
        db.exec("INSERT INTO chunk_fts(chunk_fts) VALUES ('optimize')");
        db.transaction(() -> {
            put(db, "articles", String.valueOf(pr.articles));
            put(db, "chunks", String.valueOf(pr.chunks));
            put(db, "state", "complete");
            return null;
        });
        titleIndex(db);
        db.exec("VACUUM"); // the index merge leaves free pages behind (≈ 20 % of the file before this)
        return true;
    }

    /**
     * Rebuilds the full-text index of a complete pack from its own stored chunks, without the source files: the
     * repair for a pack whose index does not answer. Resumable (meta "repair" holds the last chunk indexed); the pack
     * is "repairing" until done, so it is not searched half-built and is never downloaded again for this.
     */
    public static boolean repairIndex(Db db, Listener listener, BooleanSupplier cancelled) throws IOException {
        String st = get(db, "state");
        if (!"complete".equals(st) && !"repairing".equals(st)) throw new IOException("parte ainda não construída: instale primeiro");
        if ("complete".equals(st)) {
            db.transaction(() -> { put(db, "state", "repairing"); put(db, "repair", "0"); return null; });
            db.exec("DROP TABLE IF EXISTS chunk_fts");
            db.exec("CREATE VIRTUAL TABLE chunk_fts USING fts4(content=\"\", text, tokenize=unicode61 \"remove_diacritics=1\")");
        }
        long last = Long.parseLong(get(db, "repair") == null ? "0" : get(db, "repair"));
        long total = db.count("SELECT COUNT(*) FROM chunks"), done = db.count("SELECT COUNT(*) FROM chunks WHERE id <= ?", last);
        Progress pr = new Progress();
        pr.chunks = done;
        final boolean topics = hasTopics(db);
        for (;;) {
            if (cancelled.getAsBoolean()) return false;
            final long from = last;
            long[] next = db.transaction(() -> {
                long upto = from, n = 0;
                for (Db.Row r : db.query("SELECT id, article, body FROM chunks WHERE id > ? ORDER BY id LIMIT 2000", from)) {
                    Db.Row asks = topics ? db.first("SELECT aliases FROM topics WHERE article = ?", r.num("article")) : null;
                    db.exec("INSERT INTO chunk_fts(docid, text) VALUES (?, ?)", r.num("id"), inflate(r.blob("body")) + (asks == null ? "" : "\n" + asks.str("aliases")));
                    upto = r.num("id"); n++;
                }
                put(db, "repair", String.valueOf(upto));
                return new long[] {upto, n};
            });
            if (next[1] == 0) break;
            last = next[0];
            pr.chunks += next[1];
            pr.groups = (int) Math.min(Integer.MAX_VALUE, total);
            if (listener != null) listener.progress(pr);
        }
        db.exec("INSERT INTO chunk_fts(chunk_fts) VALUES ('optimize')");
        titleIndex(db);
        db.transaction(() -> { put(db, "state", "complete"); put(db, "chunks", String.valueOf(total)); return null; });
        return true;
    }

    /** Index for exact title lookup (case ignored), so "Dispersão de Rayleigh" finds its article in one seek. */
    static void titleIndex(Db db) {
        db.exec("CREATE INDEX IF NOT EXISTS articles_title ON articles(title COLLATE NOCASE)");
        db.exec("CREATE INDEX IF NOT EXISTS chunks_article ON chunks(article, ord)");
    }

    /** True when the pack states domains and other questions for its articles (built from a {@link TextPack}). */
    static boolean hasTopics(Db db) {
        return db.first("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'topics'") != null && db.first("SELECT 1 FROM topics LIMIT 1") != null;
    }

    /** True when the index answers: the first word of the first article's title finds at least one chunk. */
    public static boolean indexAnswers(Db db) {
        Db.Row a = db.first("SELECT title FROM articles ORDER BY id LIMIT 1");
        if (a == null) return false;
        for (String w : tech.elonext.ai.util.Text.fold(a.str("title")).split("[^a-z0-9]+"))
            if (w.length() >= 3) return db.first("SELECT docid FROM chunk_fts WHERE chunk_fts MATCH ? LIMIT 1", w) != null;
        return true;
    }

    static byte[] deflate(String text) {
        byte[] in = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.util.zip.Deflater d = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION, true);
        try {
            d.setInput(in);
            d.finish();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(in.length / 2 + 16);
            byte[] buf = new byte[4096];
            while (!d.finished()) out.write(buf, 0, d.deflate(buf));
            return out.toByteArray();
        } finally { d.end(); }
    }

    /** Text of a stored chunk body. */
    public static String inflate(byte[] body) throws IOException {
        java.util.zip.Inflater f = new java.util.zip.Inflater(true);
        try {
            f.setInput(body);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(body.length * 3);
            byte[] buf = new byte[4096];
            while (!f.finished()) {
                int n = f.inflate(buf);
                if (n == 0 && (f.needsInput() || f.needsDictionary())) break;
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.util.zip.DataFormatException e) {
            throw new IOException("trecho corrompido no pacote", e);
        } finally { f.end(); }
    }

    /** Splits an article into [heading, "Title — heading: text"] chunks of up to ~800 characters, paragraph-aligned. */
    static List<String[]> chunks(String title, String text) {
        List<String[]> out = new ArrayList<>();
        String heading = null;
        boolean skipping = false;
        StringBuilder b = new StringBuilder();
        for (String raw : text.split("\n\\s*\n")) {
            String p = raw.trim();
            if (p.isEmpty()) continue;
            if (isHeading(p)) {
                flush(out, title, heading, b);
                heading = p;
                skipping = SKIP.contains(p.toLowerCase(Locale.ROOT));
                continue;
            }
            if (skipping) continue;
            if (b.length() > 0 && b.length() + p.length() > CHUNK_CHARS) flush(out, title, heading, b);
            while (p.length() > CHUNK_CHARS * 2) { // very long paragraph: cut at a sentence end
                int cut = p.lastIndexOf(". ", CHUNK_CHARS);
                if (cut < CHUNK_CHARS / 2) cut = CHUNK_CHARS;
                b.append(p, 0, cut + 1);
                flush(out, title, heading, b);
                p = p.substring(cut + 1).trim();
            }
            if (b.length() > 0) b.append('\n');
            b.append(p);
        }
        flush(out, title, heading, b);
        return out;
    }

    /** A section title in these datasets is a short line without final punctuation. */
    static boolean isHeading(String p) {
        if (p.length() > 70 || p.indexOf('\n') >= 0) return false;
        char last = p.charAt(p.length() - 1);
        return last != '.' && last != '!' && last != '?' && last != ':' && last != ';' && last != ',' && last != ')' && !p.matches(".*\\d{3,}.*\\d.*") && p.split(" ").length <= 9;
    }

    /** A stored chunk without the "Title — heading: " prefix the index needs, for showing it as an answer. */
    public static String body(String title, String heading, String chunk) {
        String prefix = title + (heading == null ? "" : " — " + heading) + ": ";
        return chunk.startsWith(prefix) ? chunk.substring(prefix.length()) : chunk;
    }

    private static void flush(List<String[]> out, String title, String heading, StringBuilder b) {
        String t = b.toString().trim();
        b.setLength(0);
        if (t.length() < 40) return;
        out.add(new String[] {heading, title + (heading == null ? "" : " — " + heading) + ": " + t});
    }
}
