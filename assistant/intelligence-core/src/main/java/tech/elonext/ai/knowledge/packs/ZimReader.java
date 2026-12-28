package tech.elonext.ai.knowledge.packs;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Reader for Kiwix ZIM files (openZIM format, major version 5 and 6): header, MIME list, directory entries and
 * clusters (uncompressed or zstd; xz clusters of very old files are refused with a clear message). Used to build a
 * text-only knowledge pack from an official Wikipedia "nopic" file: the articles are listed by the file's own
 * "front article" list when present (namespace C), otherwise every HTML entry of namespace C or A.
 *
 * <p>For the pack build the articles are read in cluster order, so each cluster is decompressed once. The work is cut
 * into fixed groups of articles (deterministic across restarts), so a build stopped half-way resumes by group.
 */
public final class ZimReader implements Closeable {
    public static final int MAGIC = 72173914;
    static final int REDIRECT = 0xFFFF, LINK_TARGET = 0xFFFE, DELETED = 0xFFFD;

    /** One directory entry. */
    public static final class Entry {
        public final int index, mime;
        public final char namespace;
        public final String path, title;
        public final int cluster, blob, redirect;
        Entry(int index, int mime, char ns, String path, String title, int cluster, int blob, int redirect) {
            this.index = index; this.mime = mime; namespace = ns; this.path = path; this.title = title.isEmpty() ? path : title;
            this.cluster = cluster; this.blob = blob; this.redirect = redirect;
        }
        public boolean isRedirect() { return mime == REDIRECT; }
    }

    private final RandomAccessFile f;
    private final long length;
    public final int major, minor, entryCount, clusterCount;
    private final long pathPtrPos, clusterPtrPos, checksumPos;
    public final List<String> mimeTypes = new ArrayList<>();
    private int[] order;          // article entry indexes, sorted by (cluster, blob)
    private int cachedCluster = -1;
    private byte[] cachedData;
    private long[] cachedOffsets;

    public static final int GROUP = 1000;

    public ZimReader(java.io.File file) throws IOException {
        f = new RandomAccessFile(file, "r");
        try {
            length = f.length();
            byte[] h = read(0, 80);
            if (le32(h, 0) != MAGIC) throw new IOException("não é um arquivo ZIM");
            major = le16(h, 4); minor = le16(h, 6);
            if (major != 5 && major != 6) throw new IOException("versão ZIM " + major + " não suportada");
            entryCount = le32(h, 24); clusterCount = le32(h, 28);
            pathPtrPos = le64(h, 32); clusterPtrPos = le64(h, 48);
            long mimePos = le64(h, 56);
            checksumPos = le64(h, 72);
            if (entryCount < 0 || clusterCount < 0 || pathPtrPos + 8L * entryCount > length || clusterPtrPos + 8L * clusterCount > length)
                throw new IOException("cabeçalho ZIM inconsistente");
            byte[] m = read(mimePos, (int) Math.min(64 * 1024, length - mimePos));
            int p = 0;
            for (;;) {
                int e = p;
                while (e < m.length && m[e] != 0) e++;
                if (e == p || e >= m.length) break;
                mimeTypes.add(new String(m, p, e - p, StandardCharsets.UTF_8));
                p = e + 1;
            }
        } catch (IOException | RuntimeException e) {
            f.close();
            throw e;
        }
    }

    // ---- entries --------------------------------------------------------------------------------

    private final byte[] ptrBuf = new byte[8];

    long entryPos(int i) throws IOException {
        f.seek(pathPtrPos + 8L * i);
        f.readFully(ptrBuf);
        return le64(ptrBuf, 0);
    }

    public Entry entry(int i) throws IOException {
        if (i < 0 || i >= entryCount) throw new IOException("entrada ZIM fora do intervalo: " + i);
        long pos = entryPos(i);
        byte[] b = read(pos, (int) Math.min(512, length - pos));
        int mime = le16(b, 0);
        int strings = mime == REDIRECT ? 12 : mime == LINK_TARGET || mime == DELETED ? 8 : 16;
        if (!twoStrings(b, strings) && b.length < length - pos) b = read(pos, (int) Math.min(64 * 1024, length - pos)); // long path or title
        char ns = (char) (b[3] & 0xFF);
        int p = 8, cluster = -1, blob = -1, redirect = -1;
        if (mime == REDIRECT) { redirect = le32(b, p); p += 4; }
        else if (mime != LINK_TARGET && mime != DELETED) { cluster = le32(b, p); blob = le32(b, p + 4); p += 8; }
        int e = p;
        while (e < b.length && b[e] != 0) e++;
        String path = new String(b, p, Math.min(e, b.length) - p, StandardCharsets.UTF_8);
        int t = Math.min(e + 1, b.length), te = t;
        while (te < b.length && b[te] != 0) te++;
        String title = new String(b, t, te - t, StandardCharsets.UTF_8);
        return new Entry(i, mime, ns, path, title, cluster, blob, redirect);
    }

    /** True when the two NUL-terminated strings (path, title) that start at 'from' both end inside b. */
    private static boolean twoStrings(byte[] b, int from) {
        int zeros = 0;
        for (int i = from; i < b.length; i++) if (b[i] == 0 && ++zeros == 2) return true;
        return false;
    }

    public String mime(Entry e) { return e.mime >= 0 && e.mime < mimeTypes.size() ? mimeTypes.get(e.mime) : ""; }

    /** Binary search by namespace and path (entries are sorted by them). */
    public Entry find(char ns, String path) throws IOException {
        int lo = 0, hi = entryCount - 1;
        String key = ns + "/" + path;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Entry e = entry(mid);
            int c = compareUtf8(e.namespace + "/" + e.path, key);
            if (c == 0) return e;
            if (c < 0) lo = mid + 1; else hi = mid - 1;
        }
        return null;
    }

    private static int compareUtf8(String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.UTF_8), y = b.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < Math.min(x.length, y.length); i++) { int d = (x[i] & 0xFF) - (y[i] & 0xFF); if (d != 0) return d; }
        return x.length - y.length;
    }

    /** A metadata value (namespace M: Date, Language, Title…), or null. */
    public String metadata(String key) throws IOException {
        Entry e = find('M', key);
        return e == null || e.cluster < 0 ? null : new String(blob(e), StandardCharsets.UTF_8).trim();
    }

    /** Length the header declares for the whole file (the checksum closes it), or -1. */
    static long declaredLength(byte[] header) { long c = header.length < 80 || le32(header, 0) != MAGIC ? -1 : le64(header, 72); return c < 80 ? -1 : c + 16; }

    long checksumPos() { return checksumPos; }

    private static final java.util.regex.Pattern WIKI_NAME = java.util.regex.Pattern.compile("(wikipedia|wikibooks|wiktionary|wikivoyage|wikiversity|wikisource|wikiquote|wikinews|vikidia)[_.-]([a-z]{2,3})(?:[_.-].*)?");

    /** Site the content came from ("pt.wikibooks.org"), from the file's own Source or Name; null when it does not say. */
    public String site() throws IOException {
        String s = metadata("Source");
        if (s != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:https?://)?([A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+)(?:[/:?].*)?").matcher(s);
            if (m.matches()) return m.group(1).toLowerCase(Locale.ROOT);
        }
        String n = metadata("Name");
        java.util.regex.Matcher m = n == null ? null : WIKI_NAME.matcher(n.toLowerCase(Locale.ROOT));
        return m == null || !m.matches() ? null : m.group(2) + "." + m.group(1) + ".org";
    }

    /** Address prefix of the articles, or null when the file does not say where it came from. */
    String articleBase() throws IOException {
        String h = site();
        return h == null ? null : "https://" + h + (wiki(h) ? "/wiki/" : "/");
    }

    static boolean wiki(String host) { return host.matches("(?:.*\\.)?(?:wikipedia|wikibooks|wiktionary|wikivoyage|wikiversity|wikisource|wikiquote|wikinews|vikidia)\\.org"); }

    // ---- blobs ----------------------------------------------------------------------------------

    public byte[] blob(Entry e) throws IOException {
        if (e.cluster < 0) throw new IOException("entrada sem conteúdo: " + e.path);
        loadCluster(e.cluster);
        if (e.blob < 0 || e.blob + 1 >= cachedOffsets.length) throw new IOException("blob fora do cluster: " + e.path);
        long a = cachedOffsets[e.blob], z = cachedOffsets[e.blob + 1];
        if (a < 0 || z < a || z > cachedData.length) throw new IOException("blob corrompido: " + e.path);
        return Arrays.copyOfRange(cachedData, (int) a, (int) z);
    }

    private void loadCluster(int c) throws IOException {
        if (c == cachedCluster) return;
        if (c < 0 || c >= clusterCount) throw new IOException("cluster fora do intervalo: " + c);
        f.seek(clusterPtrPos + 8L * c);
        f.readFully(ptrBuf);
        long start = le64(ptrBuf, 0), end;
        if (c + 1 < clusterCount) { f.seek(clusterPtrPos + 8L * (c + 1)); f.readFully(ptrBuf); end = le64(ptrBuf, 0); }
        else end = checksumPos > start ? checksumPos : length;
        if (start < 0 || end <= start || end > length || end - start > (128 << 20)) throw new IOException("cluster " + c + " inválido");
        byte[] raw = read(start, (int) (end - start));
        int info = raw[0] & 0xFF, comp = info & 0x0F;
        boolean extended = (info & 0x10) != 0;
        byte[] data;
        if (comp == 0 || comp == 1) data = Arrays.copyOfRange(raw, 1, raw.length);
        else if (comp == 5) data = Zstd.decompress(raw, 1, raw.length - 1);
        else if (comp == 4) throw new IOException("cluster comprimido com xz (ZIM antigo): use um arquivo ZIM recente (zstd)");
        else throw new IOException("compressão de cluster desconhecida: " + comp);
        int w = extended ? 8 : 4;
        long first = extended ? le64(data, 0) : (le32(data, 0) & 0xFFFFFFFFL);
        if (first < w || first % w != 0 || first > data.length) throw new IOException("cluster " + c + " com índice inválido");
        int n = (int) (first / w);
        long[] offs = new long[n];
        for (int i = 0; i < n; i++) offs[i] = extended ? le64(data, i * 8) : (le32(data, i * 4) & 0xFFFFFFFFL);
        cachedCluster = c; cachedData = data; cachedOffsets = offs;
    }

    // ---- articles for the pack build ------------------------------------------------------------

    /** Article entries (HTML, not redirects), in cluster order. Computed once per reader. */
    public synchronized int[] articles() throws IOException {
        if (order != null) return order;
        int[] idx;
        Entry listing = find('X', "listing/titleOrdered/v1");
        if (listing != null && !listing.isRedirect() && listing.cluster >= 0) {
            byte[] b = blob(listing);
            idx = new int[b.length / 4];
            for (int i = 0; i < idx.length; i++) idx[i] = le32(b, i * 4);
        } else {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < entryCount; i++) {
                Entry e = entry(i);
                if ((e.namespace == 'C' || e.namespace == 'A') && !e.isRedirect() && e.cluster >= 0 && mime(e).startsWith("text/html")) all.add(i);
            }
            idx = new int[all.size()];
            for (int i = 0; i < idx.length; i++) idx[i] = all.get(i);
        }
        // Sort by (cluster, blob) so each cluster is decompressed once; ties cannot happen (one blob per article).
        long[] key = new long[idx.length];
        int n = 0;
        for (int i : idx) {
            if (i < 0 || i >= entryCount) continue;
            Entry e = entry(i);
            if (e.isRedirect() || e.cluster < 0 || !mime(e).startsWith("text/html")) continue;
            key[n] = ((long) e.cluster << 32) | (e.blob & 0xFFFFFFFFL);
            idx[n] = i; // n <= position of i, so this never overwrites an index still to be read
            n++;
        }
        Integer[] pos = new Integer[n];
        for (int i = 0; i < n; i++) pos[i] = i;
        final long[] k = key;
        Arrays.sort(pos, (x, y) -> Long.compare(k[x], k[y]));
        order = new int[n];
        for (int i = 0; i < n; i++) order[i] = idx[pos[i]];
        return order;
    }

    public int groups() throws IOException { return (articles().length + GROUP - 1) / GROUP; }

    /** Rows {id, url, title, text} of group g: plain text made from each article's HTML. */
    public List<String[]> read(int g, String baseUrl) throws IOException {
        int[] a = articles();
        List<String[]> rows = new ArrayList<>();
        for (int i = g * GROUP; i < Math.min(a.length, (g + 1) * GROUP); i++) {
            Entry e = entry(a[i]);
            String html;
            try { html = new String(blob(e), StandardCharsets.UTF_8); }
            catch (IOException x) { continue; } // one damaged article does not stop the build
            rows.add(new String[] {String.valueOf(e.index), baseUrl.isEmpty() ? "" : baseUrl + e.path, e.title, HtmlText.of(html)});
        }
        return rows;
    }

    // ---- io -------------------------------------------------------------------------------------

    private byte[] read(long pos, int n) throws IOException {
        if (pos < 0 || n < 0 || pos + n > length) throw new IOException("leitura fora do arquivo ZIM");
        byte[] b = new byte[n];
        f.seek(pos);
        f.readFully(b);
        return b;
    }

    @Override public void close() throws IOException { f.close(); }

    static int le16(byte[] b, int p) { return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8; }
    static int le32(byte[] b, int p) { return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8 | (b[p + 2] & 0xFF) << 16 | (b[p + 3] & 0xFF) << 24; }
    static long le64(byte[] b, int p) { return (le32(b, p) & 0xFFFFFFFFL) | (long) le32(b, p + 4) << 32; }
}
