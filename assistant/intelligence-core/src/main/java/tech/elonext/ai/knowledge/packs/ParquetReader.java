package tech.elonext.ai.knowledge.packs;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Minimal Apache Parquet reader for flat tables of text columns (BYTE_ARRAY/UTF-8, required or optional), which is
 * how the licensed text datasets used for knowledge packs are published (e.g. wikimedia/wikipedia). Supports the
 * codecs UNCOMPRESSED and SNAPPY, PLAIN and dictionary encodings, data pages v1 and v2. Reads one row group at a time
 * (a few MB), so a 400 MB shard is converted on the phone without loading it whole. Pure Java: no Hadoop, no native
 * library. Anything outside this subset is refused with an explicit error instead of being misread.
 */
public final class ParquetReader implements Closeable {
    private final RandomAccessFile file;
    private final long rows;
    private final List<String> columns = new ArrayList<>();
    private final List<Boolean> optional = new ArrayList<>();
    private final List<Map<Short, Object>> rowGroups = new ArrayList<>();

    public ParquetReader(File f) throws IOException {
        file = new RandomAccessFile(f, "r");
        try {
            long len = file.length();
            if (len < 12) throw new IOException("parquet: arquivo curto demais");
            byte[] tail = new byte[8];
            file.seek(len - 8);
            file.readFully(tail);
            if (tail[4] != 'P' || tail[5] != 'A' || tail[6] != 'R' || tail[7] != '1') throw new IOException("parquet: assinatura ausente");
            int metaLen = (tail[0] & 0xff) | (tail[1] & 0xff) << 8 | (tail[2] & 0xff) << 16 | (tail[3] & 0xff) << 24;
            if (metaLen <= 0 || metaLen > len - 12 || metaLen > 64 << 20) throw new IOException("parquet: rodapé inválido");
            byte[] meta = new byte[metaLen];
            file.seek(len - 8 - metaLen);
            file.readFully(meta);
            Map<Short, Object> fm = new Thrift(meta, 0).struct();
            rows = num(fm, 3);
            List<Object> schema = list(fm, 2);
            for (int i = 1; i < schema.size(); i++) { // element 0 is the root group
                @SuppressWarnings("unchecked") Map<Short, Object> el = (Map<Short, Object>) schema.get(i);
                if (el.containsKey((short) 5) && num(el, 5) > 0) throw new IOException("parquet: esquema aninhado não suportado");
                if (num(el, 1) != 6) throw new IOException("parquet: coluna " + str(el, 4) + " não é texto (BYTE_ARRAY)");
                columns.add(str(el, 4));
                optional.add(num(el, 3) == 1);
            }
            for (Object o : list(fm, 4)) { @SuppressWarnings("unchecked") Map<Short, Object> rg = (Map<Short, Object>) o; rowGroups.add(rg); }
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e instanceof IOException ? (IOException) e : new IOException("parquet: metadados inválidos (" + e + ")");
        }
    }

    public long rows() { return rows; }
    public int rowGroups() { return rowGroups.size(); }
    /** Rows in row group g. */
    public long rowsIn(int g) { return num(rowGroups.get(g), 3); }
    public List<String> columns() { return Collections.unmodifiableList(columns); }

    /** Rows of row group g with the given columns (null cells stay null). */
    public List<String[]> read(int g, String... wanted) throws IOException {
        Map<Short, Object> rg = rowGroups.get(g);
        int n = (int) num(rg, 3);
        List<String[]> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(new String[wanted.length]);
        List<Object> chunks = list(rg, 1);
        for (int w = 0; w < wanted.length; w++) {
            int c = columns.indexOf(wanted[w]);
            if (c < 0) throw new IOException("parquet: coluna ausente: " + wanted[w]);
            @SuppressWarnings("unchecked") Map<Short, Object> cc = (Map<Short, Object>) chunks.get(c);
            @SuppressWarnings("unchecked") Map<Short, Object> md = (Map<Short, Object>) cc.get((short) 3);
            String[] values = column(md, optional.get(c), n);
            for (int i = 0; i < n; i++) out.get(i)[w] = values[i];
        }
        return out;
    }

    private String[] column(Map<Short, Object> md, boolean opt, int n) throws IOException {
        int codec = (int) num(md, 4);
        if (codec != 0 && codec != 1) throw new IOException("parquet: compressão " + codec + " não suportada (só SNAPPY ou nenhuma)");
        long start = md.containsKey((short) 11) && num(md, 11) > 0 ? Math.min(num(md, 11), num(md, 9)) : num(md, 9);
        long size = num(md, 7);
        if (size <= 0 || size > 512L << 20) throw new IOException("parquet: bloco de coluna inválido");
        byte[] buf = new byte[(int) size];
        synchronized (file) { file.seek(start); file.readFully(buf); }
        String[] dict = null;
        String[] out = new String[n];
        int filled = 0, p = 0;
        while (filled < n && p < buf.length) {
            Thrift t = new Thrift(buf, p);
            Map<Short, Object> ph = t.struct();
            p = t.pos;
            int type = (int) num(ph, 1), csize = (int) num(ph, 3), usize = (int) num(ph, 2);
            if (csize < 0 || p + csize > buf.length) throw new IOException("parquet: página truncada");
            if (type == 2) { // dictionary page
                byte[] page = inflate(buf, p, csize, usize, codec);
                @SuppressWarnings("unchecked") Map<Short, Object> dh = (Map<Short, Object>) ph.get((short) 7);
                int count = (int) num(dh, 1);
                dict = new String[count];
                int[] q = {0};
                for (int i = 0; i < count; i++) dict[i] = plain(page, q);
            } else if (type == 0) { // data page v1: levels and values compressed together
                @SuppressWarnings("unchecked") Map<Short, Object> dh = (Map<Short, Object>) ph.get((short) 5);
                byte[] page = inflate(buf, p, csize, usize, codec);
                int count = (int) num(dh, 1), enc = (int) num(dh, 2);
                int[] q = {0};
                boolean[] present = new boolean[count];
                if (opt) {
                    int l = le32(page, 0);
                    int[] lv = hybrid(page, 4, 4 + l, 1, count);
                    for (int i = 0; i < count; i++) present[i] = lv[i] == 1;
                    q[0] = 4 + l;
                } else Arrays.fill(present, true);
                filled = values(page, q, page.length, enc, dict, present, out, filled);
            } else if (type == 3) { // data page v2: levels uncompressed in front
                @SuppressWarnings("unchecked") Map<Short, Object> dh = (Map<Short, Object>) ph.get((short) 8);
                int count = (int) num(dh, 1), enc = (int) num(dh, 4);
                int dl = (int) num(dh, 5), rl = (int) num(dh, 6);
                boolean compressed = !Boolean.FALSE.equals(dh.get((short) 7));
                boolean[] present = new boolean[count];
                if (opt && dl > 0) {
                    int[] lv = hybrid(buf, p + rl, p + rl + dl, 1, count);
                    for (int i = 0; i < count; i++) present[i] = lv[i] == 1;
                } else Arrays.fill(present, true);
                int vstart = p + rl + dl, vlen = csize - rl - dl;
                byte[] page = compressed && codec == 1 ? Snappy.decompress(buf, vstart, vlen) : Arrays.copyOfRange(buf, vstart, vstart + vlen);
                filled = values(page, new int[] {0}, page.length, enc, dict, present, out, filled);
            } // index pages and unknown types are skipped
            p += csize;
        }
        if (filled != n) throw new IOException("parquet: coluna com " + filled + " valores para " + n + " linhas");
        return out;
    }

    private static int values(byte[] page, int[] q, int end, int enc, String[] dict, boolean[] present, String[] out, int filled) throws IOException {
        int nonNull = 0;
        for (boolean b : present) if (b) nonNull++;
        String[] vals = new String[nonNull];
        if (enc == 0) {
            for (int i = 0; i < nonNull; i++) vals[i] = plain(page, q);
        } else if (enc == 2 || enc == 8) {
            if (dict == null) throw new IOException("parquet: página com dicionário sem dicionário");
            int width = page[q[0]] & 0xff;
            int[] idx = hybrid(page, q[0] + 1, end, width, nonNull);
            for (int i = 0; i < nonNull; i++) {
                if (idx[i] < 0 || idx[i] >= dict.length) throw new IOException("parquet: índice de dicionário inválido");
                vals[i] = dict[idx[i]];
            }
        } else throw new IOException("parquet: codificação " + enc + " não suportada");
        int v = 0;
        for (boolean b : present) {
            if (filled >= out.length) throw new IOException("parquet: valores além das linhas do grupo");
            out[filled++] = b ? vals[v++] : null;
        }
        return filled;
    }

    private static byte[] inflate(byte[] buf, int off, int csize, int usize, int codec) throws IOException {
        byte[] out = codec == 1 ? Snappy.decompress(buf, off, csize) : Arrays.copyOfRange(buf, off, off + csize);
        if (out.length != usize) throw new IOException("parquet: página com tamanho inesperado");
        return out;
    }

    private static String plain(byte[] b, int[] q) throws IOException {
        if (q[0] + 4 > b.length) throw new IOException("parquet: valor truncado");
        int l = le32(b, q[0]);
        q[0] += 4;
        if (l < 0 || q[0] + l > b.length) throw new IOException("parquet: valor truncado");
        String s = new String(b, q[0], l, StandardCharsets.UTF_8);
        q[0] += l;
        return s;
    }

    private static int le32(byte[] b, int p) { return (b[p] & 0xff) | (b[p + 1] & 0xff) << 8 | (b[p + 2] & 0xff) << 16 | (b[p + 3] & 0xff) << 24; }

    /** RLE / bit-packed hybrid decoding of `count` values of `width` bits from b[p, end). */
    static int[] hybrid(byte[] b, int p, int end, int width, int count) throws IOException {
        int[] out = new int[count];
        int n = 0, bytesPerValue = (width + 7) / 8;
        while (n < count) {
            if (p >= end) throw new IOException("parquet: níveis truncados");
            int header = 0;
            for (int shift = 0; ; shift += 7) {
                int x = b[p++] & 0xff;
                header |= (x & 0x7f) << shift;
                if (x < 0x80) break;
                if (shift > 28 || p >= end) throw new IOException("parquet: varint inválido");
            }
            if ((header & 1) == 0) { // RLE run
                int run = header >>> 1, v = 0;
                for (int i = 0; i < bytesPerValue; i++) v |= (b[p++] & 0xff) << (8 * i);
                for (int i = 0; i < run && n < count; i++) out[n++] = v;
            } else { // bit-packed groups of 8
                int groups = header >>> 1, total = groups * 8;
                long acc = 0;
                int bits = 0, mask = width == 32 ? -1 : (1 << width) - 1;
                for (int i = 0; i < total; i++) {
                    while (bits < width) {
                        if (p >= end) throw new IOException("parquet: bloco de bits truncado");
                        acc |= (long) (b[p++] & 0xff) << bits;
                        bits += 8;
                    }
                    int v = (int) (acc & mask);
                    acc >>>= width;
                    bits -= width;
                    if (n < count) out[n++] = v;
                }
            }
        }
        return out;
    }

    private static long num(Map<Short, Object> m, int k) { Object o = m.get((short) k); return o instanceof Number ? ((Number) o).longValue() : 0; }
    private static String str(Map<Short, Object> m, int k) { Object o = m.get((short) k); return o instanceof byte[] ? new String((byte[]) o, StandardCharsets.UTF_8) : ""; }
    @SuppressWarnings("unchecked") private static List<Object> list(Map<Short, Object> m, int k) { Object o = m.get((short) k); return o instanceof List ? (List<Object>) o : Collections.emptyList(); }

    @Override public void close() throws IOException { file.close(); }

    /** Thrift compact protocol decoder into maps (field id → value), lists, longs, doubles, booleans and byte[]. */
    static final class Thrift {
        final byte[] b; int pos;
        Thrift(byte[] b, int pos) { this.b = b; this.pos = pos; }

        Map<Short, Object> struct() throws IOException {
            Map<Short, Object> m = new HashMap<>();
            short last = 0;
            while (true) {
                int h = u8();
                if (h == 0) return m;
                int type = h & 0x0f, delta = h >>> 4;
                short id = delta == 0 ? (short) zigzag(varint()) : (short) (last + delta);
                last = id;
                m.put(id, value(type));
            }
        }

        private Object value(int type) throws IOException {
            switch (type) {
                case 1: return Boolean.TRUE;
                case 2: return Boolean.FALSE;
                case 3: return (long) (byte) u8();
                case 4: case 5: case 6: return zigzag(varint());
                case 7: { long v = 0; for (int i = 0; i < 8; i++) v |= (long) u8() << (8 * i); return Double.longBitsToDouble(v); }
                case 8: { int l = (int) varint(); if (l < 0 || pos + l > b.length) throw new IOException("thrift: texto truncado"); byte[] s = Arrays.copyOfRange(b, pos, pos + l); pos += l; return s; }
                case 9: case 10: {
                    int h = u8(), size = h >>> 4, et = h & 0x0f;
                    if (size == 15) size = (int) varint();
                    if (size < 0 || size > 10_000_000) throw new IOException("thrift: lista inválida");
                    List<Object> l = new ArrayList<>(Math.min(size, 1024));
                    for (int i = 0; i < size; i++) l.add(et == 1 || et == 2 ? (Object) (u8() == 1) : value(et));
                    return l;
                }
                case 11: {
                    int size = (int) varint();
                    Map<Object, Object> m = new HashMap<>();
                    if (size > 0) { int kv = u8(); for (int i = 0; i < size; i++) m.put(key(value(kv >>> 4)), value(kv & 0x0f)); }
                    return m;
                }
                case 12: return struct();
                default: throw new IOException("thrift: tipo " + type + " desconhecido");
            }
        }

        private static Object key(Object k) { return k instanceof byte[] ? new String((byte[]) k, StandardCharsets.UTF_8) : k; }

        private int u8() throws IOException { if (pos >= b.length) throw new IOException("thrift: fim inesperado"); return b[pos++] & 0xff; }

        private long varint() throws IOException {
            long v = 0;
            for (int shift = 0; shift < 64; shift += 7) { int x = u8(); v |= (long) (x & 0x7f) << shift; if (x < 0x80) return v; }
            throw new IOException("thrift: varint inválido");
        }

        private static long zigzag(long n) { return (n >>> 1) ^ -(n & 1); }
    }
}
