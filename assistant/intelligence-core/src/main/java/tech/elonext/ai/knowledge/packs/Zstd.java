package tech.elonext.ai.knowledge.packs;

import java.io.IOException;
import java.util.Arrays;

/**
 * Zstandard decompressor (RFC 8878) in plain Java, for the clusters of Kiwix ZIM files: raw, RLE and compressed
 * blocks, Huffman literals (1 or 4 streams, tree reuse), FSE sequences (predefined, RLE, compressed and repeat
 * tables) and repeat offsets. Dictionaries are not supported (ZIM files use none); the optional content checksum is
 * skipped, since the ZIM file has its own. Decompresses one whole buffer: clusters are a few MB.
 */
public final class Zstd {
    private Zstd() {}

    private static final int MAGIC = 0xFD2FB528;
    private static final int MAX_OUTPUT = 128 << 20; // refuses absurd sizes (corruption) before allocating

    public static byte[] decompress(byte[] src, int off, int len) throws IOException {
        try { return run(src, off, len); }
        catch (IndexOutOfBoundsException | IllegalStateException | NegativeArraySizeException e) {
            throw new IOException("zstd: dados truncados ou corrompidos", e); // a damaged cluster never yields a wrong result
        }
    }

    private static byte[] run(byte[] src, int off, int len) throws IOException {
        Out out = new Out(len * 4 + 1024);
        int p = off, end = off + len;
        while (p < end) {
            if (end - p < 4) throw new IOException("zstd: fim inesperado");
            int magic = le32(src, p);
            if ((magic & 0xFFFFFFF0) == 0x184D2A50) { // skippable frame
                int size = le32(src, p + 4);
                p += 8 + size;
                continue;
            }
            if (magic != MAGIC) {
                if (out.size > 0) break; // trailing padding after a frame
                throw new IOException("zstd: assinatura inválida");
            }
            p = frame(src, p + 4, end, out);
        }
        return Arrays.copyOf(out.buf, out.size);
    }

    // ---- frame ----------------------------------------------------------------------------------

    private static int frame(byte[] s, int p, int end, Out out) throws IOException {
        int fhd = s[p++] & 0xFF;
        int fcsFlag = fhd >>> 6, single = (fhd >>> 5) & 1, checksum = (fhd >>> 2) & 1, dictFlag = fhd & 3;
        if ((fhd & 0x08) != 0) throw new IOException("zstd: bit reservado");
        if (single == 0) p++; // window descriptor: the whole output is kept, so the window needs no limit here
        int dictBytes = dictFlag == 0 ? 0 : dictFlag == 1 ? 1 : dictFlag == 2 ? 2 : 4;
        long dictId = 0;
        for (int i = 0; i < dictBytes; i++) dictId |= (long) (s[p + i] & 0xFF) << (8 * i);
        if (dictId != 0) throw new IOException("zstd: dicionário não suportado");
        p += dictBytes;
        int fcsBytes = fcsFlag == 0 ? single : fcsFlag == 1 ? 2 : fcsFlag == 2 ? 4 : 8;
        long fcs = 0;
        for (int i = 0; i < fcsBytes; i++) fcs |= (long) (s[p + i] & 0xFF) << (8 * i);
        if (fcsFlag == 1) fcs += 256;
        p += fcsBytes;
        if (fcsBytes > 0) {
            if (fcs < 0 || fcs > MAX_OUTPUT) throw new IOException("zstd: tamanho declarado inválido");
            out.ensure((int) fcs);
        }
        State st = new State();
        for (;;) {
            if (p + 3 > end) throw new IOException("zstd: bloco truncado");
            int h = (s[p] & 0xFF) | (s[p + 1] & 0xFF) << 8 | (s[p + 2] & 0xFF) << 16;
            p += 3;
            boolean last = (h & 1) != 0;
            int type = (h >>> 1) & 3, size = h >>> 3;
            switch (type) {
                case 0:
                    if (p + size > end) throw new IOException("zstd: bloco bruto truncado");
                    out.write(s, p, size);
                    p += size;
                    break;
                case 1:
                    if (p >= end) throw new IOException("zstd: bloco RLE truncado");
                    out.fill(s[p], size);
                    p += 1;
                    break;
                case 2:
                    if (p + size > end) throw new IOException("zstd: bloco comprimido truncado");
                    block(s, p, p + size, out, st);
                    p += size;
                    break;
                default:
                    throw new IOException("zstd: tipo de bloco reservado");
            }
            if (out.size > MAX_OUTPUT) throw new IOException("zstd: saída grande demais");
            if (last) break;
        }
        if (checksum == 1) p += 4;
        return p;
    }

    /** Decoder state carried from block to block within a frame. */
    private static final class State {
        int[] rep = {1, 4, 8};
        Huffman huffman;
        Fse ll, of, ml;
    }

    // ---- compressed block ------------------------------------------------------------------------

    private static void block(byte[] s, int p, int end, Out out, State st) throws IOException {
        // Literals section.
        int b0 = s[p] & 0xFF;
        int ltype = b0 & 3, sf = (b0 >>> 2) & 3;
        byte[] lit;
        int litLen;
        if (ltype == 0 || ltype == 1) {
            int regen;
            if ((sf & 1) == 0) { regen = b0 >>> 3; p += 1; }
            else if (sf == 1) { regen = (b0 >>> 4) | (s[p + 1] & 0xFF) << 4; p += 2; }
            else { regen = (b0 >>> 4) | (s[p + 1] & 0xFF) << 4 | (s[p + 2] & 0xFF) << 12; p += 3; }
            lit = new byte[regen];
            if (ltype == 0) {
                if (p + regen > end) throw new IOException("zstd: literais truncados");
                System.arraycopy(s, p, lit, 0, regen);
                p += regen;
            } else {
                Arrays.fill(lit, s[p]);
                p += 1;
            }
            litLen = regen;
        } else {
            int regen, comp, streams = sf == 0 ? 1 : 4, hl;
            if (sf <= 1) {
                int v = b0 | (s[p + 1] & 0xFF) << 8 | (s[p + 2] & 0xFF) << 16;
                regen = (v >>> 4) & 0x3FF; comp = (v >>> 14) & 0x3FF; hl = 3;
            } else if (sf == 2) {
                int v = b0 | (s[p + 1] & 0xFF) << 8 | (s[p + 2] & 0xFF) << 16 | (s[p + 3] & 0xFF) << 24;
                regen = (v >>> 4) & 0x3FFF; comp = (v >>> 18) & 0x3FFF; hl = 4;
            } else {
                long v = b0 | (long) (s[p + 1] & 0xFF) << 8 | (long) (s[p + 2] & 0xFF) << 16 | (long) (s[p + 3] & 0xFF) << 24 | (long) (s[p + 4] & 0xFF) << 32;
                regen = (int) ((v >>> 4) & 0x3FFFF); comp = (int) ((v >>> 22) & 0x3FFFF); hl = 5;
            }
            p += hl;
            if (p + comp > end) throw new IOException("zstd: literais Huffman truncados");
            int q = p;
            if (ltype == 2) { st.huffman = new Huffman(); q = st.huffman.readTable(s, q, p + comp); }
            else if (st.huffman == null) throw new IOException("zstd: literais sem tabela anterior");
            lit = new byte[regen];
            if (streams == 1) st.huffman.decode(s, q, p + comp, lit, 0, regen);
            else {
                int s1 = le16(s, q), s2 = le16(s, q + 2), s3 = le16(s, q + 4);
                int a = q + 6, b = a + s1, c = b + s2, d = c + s3, e = p + comp;
                if (d > e) throw new IOException("zstd: tabela de saltos inválida");
                int seg = (regen + 3) / 4;
                st.huffman.decode(s, a, b, lit, 0, seg);
                st.huffman.decode(s, b, c, lit, seg, seg);
                st.huffman.decode(s, c, d, lit, 2 * seg, seg);
                st.huffman.decode(s, d, e, lit, 3 * seg, regen - 3 * seg);
            }
            p += comp;
            litLen = regen;
        }

        // Sequences section.
        if (p >= end) { out.write(lit, 0, litLen); return; }
        int n = s[p++] & 0xFF;
        if (n >= 128) {
            if (n < 255) { n = ((n - 128) << 8) + (s[p++] & 0xFF); }
            else { n = (s[p] & 0xFF) + ((s[p + 1] & 0xFF) << 8) + 0x7F00; p += 2; }
        }
        if (n == 0) { out.write(lit, 0, litLen); return; }
        int modes = s[p++] & 0xFF;
        if ((modes & 3) != 0) throw new IOException("zstd: modos reservados");
        int[] pos = {p};
        st.ll = table(s, pos, end, modes >>> 6, st.ll, LL_DEFAULT, 6, 35, 9);
        st.of = table(s, pos, end, (modes >>> 4) & 3, st.of, OF_DEFAULT, 5, 31, 8);
        st.ml = table(s, pos, end, (modes >>> 2) & 3, st.ml, ML_DEFAULT, 6, 52, 9);
        p = pos[0];

        Back br = new Back(s, p, end);
        Fse ll = st.ll, of = st.of, ml = st.ml;
        int sll = br.read(ll.log), sof = br.read(of.log), sml = br.read(ml.log);
        int litPos = 0;
        int[] rep = st.rep;
        for (int i = 0; i < n; i++) {
            int ofCode = of.sym[sof], mlCode = ml.sym[sml], llCode = ll.sym[sll];
            if (ofCode > 31) throw new IOException("zstd: código de deslocamento inválido");
            long offValue = (1L << ofCode) + br.readLong(ofCode);
            int mlen = ML_BASE[mlCode] + br.read(ML_BITS[mlCode]);
            int llen = LL_BASE[llCode] + br.read(LL_BITS[llCode]);
            long offset;
            if (offValue > 3) {
                offset = offValue - 3;
                rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = (int) offset;
            } else {
                int idx = (int) offValue + (llen == 0 ? 1 : 0);
                if (idx == 1) offset = rep[0];
                else if (idx == 2) { offset = rep[1]; rep[1] = rep[0]; rep[0] = (int) offset; }
                else if (idx == 3) { offset = rep[2]; rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = (int) offset; }
                else { offset = rep[0] - 1; if (offset == 0) offset = 1; rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = (int) offset; }
            }
            if (litPos + llen > litLen) throw new IOException("zstd: literais insuficientes");
            out.write(lit, litPos, llen);
            litPos += llen;
            if (offset <= 0 || offset > out.size) throw new IOException("zstd: deslocamento fora da janela");
            out.copyBack((int) offset, mlen);
            if (i + 1 < n) {
                sll = ll.next[sll] + br.read(ll.bits[sll]);
                sml = ml.next[sml] + br.read(ml.bits[sml]);
                sof = of.next[sof] + br.read(of.bits[sof]);
            }
            if (out.size > MAX_OUTPUT) throw new IOException("zstd: saída grande demais");
        }
        if (br.overflow()) throw new IOException("zstd: sequências corrompidas");
        out.write(lit, litPos, litLen - litPos);
    }

    private static Fse table(byte[] s, int[] pos, int end, int mode, Fse previous, short[] def, int defLog, int maxSym, int maxLog) throws IOException {
        switch (mode) {
            case 0: return Fse.build(def, defLog);
            case 1: {
                int sym = s[pos[0]++] & 0xFF;
                if (sym > maxSym) throw new IOException("zstd: símbolo RLE inválido");
                Fse f = new Fse(0);
                f.sym[0] = sym; f.bits[0] = 0; f.next[0] = 0;
                return f;
            }
            case 2: {
                short[] norm = new short[maxSym + 1];
                int[] logOut = new int[1];
                pos[0] = readCounts(s, pos[0], end, norm, maxSym, maxLog, logOut);
                return Fse.build(norm, logOut[0]);
            }
            default:
                if (previous == null) throw new IOException("zstd: tabela repetida sem anterior");
                return previous;
        }
    }

    // ---- FSE ------------------------------------------------------------------------------------

    static final class Fse {
        final int log;
        final int[] sym, bits, next;
        Fse(int log) { this.log = log; int n = 1 << log; sym = new int[n]; bits = new int[n]; next = new int[n]; }

        static Fse build(short[] norm, int log) throws IOException {
            int size = 1 << log, high = size - 1;
            Fse f = new Fse(log);
            int[] symbolNext = new int[norm.length];
            for (int s = 0; s < norm.length; s++) {
                if (norm[s] == -1) { f.sym[high--] = s; symbolNext[s] = 1; }
                else symbolNext[s] = norm[s];
            }
            int step = (size >>> 1) + (size >>> 3) + 3, mask = size - 1, pos = 0;
            for (int s = 0; s < norm.length; s++)
                for (int i = 0; i < norm[s]; i++) {
                    f.sym[pos] = s;
                    do pos = (pos + step) & mask; while (pos > high);
                }
            if (pos != 0) throw new IOException("zstd: distribuição FSE inválida");
            for (int u = 0; u < size; u++) {
                int s = f.sym[u];
                int ns = symbolNext[s]++;
                int nb = log - (31 - Integer.numberOfLeadingZeros(ns));
                f.bits[u] = nb;
                f.next[u] = (ns << nb) - size;
            }
            return f;
        }
    }

    /** Reads an FSE normalized-count description (forward bit order). Returns the position after it. */
    static int readCounts(byte[] s, int p, int end, short[] norm, int maxSym, int maxLog, int[] logOut) throws IOException {
        Fwd r = new Fwd(s, p, end);
        int log = r.read(4) + 5;
        if (log > maxLog) throw new IOException("zstd: precisão FSE grande demais");
        logOut[0] = log;
        int remaining = (1 << log) + 1, threshold = 1 << log, nbBits = log + 1, sym = 0;
        while (remaining > 1 && sym <= maxSym) {
            int max = (2 * threshold - 1) - remaining;
            int low = r.peek(nbBits - 1);
            int count;
            if (low < max) { count = low; r.skip(nbBits - 1); }
            else {
                count = r.peek(nbBits);
                if (count >= threshold) count -= max;
                r.skip(nbBits);
            }
            count--;
            remaining -= count < 0 ? -count : count;
            norm[sym++] = (short) count;
            if (count == 0) {
                for (;;) {
                    int rep = r.read(2);
                    for (int i = 0; i < rep; i++) { if (sym > maxSym) throw new IOException("zstd: zeros demais"); norm[sym++] = 0; }
                    if (rep != 3) break;
                }
            }
            while (remaining < threshold && nbBits > 1) { nbBits--; threshold >>>= 1; }
        }
        if (remaining != 1) throw new IOException("zstd: distribuição FSE incompleta");
        for (int i = sym; i < norm.length; i++) norm[i] = 0;
        return r.bytePos();
    }

    // ---- Huffman --------------------------------------------------------------------------------

    static final class Huffman {
        int maxBits;
        byte[] symbol;
        byte[] nbits;

        int readTable(byte[] s, int p, int end) throws IOException {
            int header = s[p++] & 0xFF;
            int[] w = new int[256];
            int count;
            if (header < 128) {
                int csize = header;
                if (p + csize > end) throw new IOException("zstd: pesos Huffman truncados");
                short[] norm = new short[256];
                int[] log = new int[1];
                int q = readCounts(s, p, p + csize, norm, 255, 6, log);
                Fse f = Fse.build(norm, log[0]);
                Back br = new Back(s, q, p + csize);
                int s1 = br.read(f.log), s2 = br.read(f.log);
                count = 0;
                for (;;) {
                    if (count > 254) throw new IOException("zstd: pesos demais");
                    w[count++] = f.sym[s1];
                    s1 = f.next[s1] + br.read(f.bits[s1]);
                    if (br.overflow()) { w[count++] = f.sym[s2]; break; }
                    if (count > 254) throw new IOException("zstd: pesos demais");
                    w[count++] = f.sym[s2];
                    s2 = f.next[s2] + br.read(f.bits[s2]);
                    if (br.overflow()) { w[count++] = f.sym[s1]; break; }
                }
                p += csize;
            } else {
                count = header - 127;
                int bytes = (count + 1) / 2;
                if (p + bytes > end) throw new IOException("zstd: pesos Huffman truncados");
                for (int i = 0; i < count; i++) {
                    int b = s[p + i / 2] & 0xFF;
                    w[i] = (i & 1) == 0 ? b >>> 4 : b & 15;
                }
                p += bytes;
            }
            long sum = 0;
            for (int i = 0; i < count; i++) {
                if (w[i] > 11) throw new IOException("zstd: peso Huffman inválido");
                if (w[i] > 0) sum += 1L << (w[i] - 1);
            }
            if (sum == 0) throw new IOException("zstd: tabela Huffman vazia");
            maxBits = 64 - Long.numberOfLeadingZeros(sum); // highest bit + 1
            long total = 1L << maxBits, rest = total - sum;
            if (Long.bitCount(rest) != 1) throw new IOException("zstd: pesos Huffman inválidos");
            w[count++] = 63 - Long.numberOfLeadingZeros(rest) + 1;
            if (maxBits > 11) throw new IOException("zstd: código Huffman longo demais");
            int size = 1 << maxBits;
            symbol = new byte[size];
            nbits = new byte[size];
            int pos = 0;
            for (int weight = 1; weight <= maxBits; weight++)
                for (int sym = 0; sym < count; sym++)
                    if (w[sym] == weight) {
                        int span = 1 << (weight - 1);
                        byte nb = (byte) (maxBits + 1 - weight);
                        for (int j = 0; j < span; j++) { symbol[pos] = (byte) sym; nbits[pos] = nb; pos++; }
                    }
            if (pos != size) throw new IOException("zstd: tabela Huffman incompleta");
            return p;
        }

        void decode(byte[] s, int start, int end, byte[] out, int o, int n) throws IOException {
            if (n == 0) return;
            Back br = new Back(s, start, end);
            for (int i = 0; i < n; i++) {
                int idx = br.peek(maxBits);
                out[o + i] = symbol[idx];
                br.skip(nbits[idx]);
            }
            if (br.bit != 0) throw new IOException("zstd: fluxo Huffman com sobra ou falta de bits");
        }
    }

    // ---- bit readers ----------------------------------------------------------------------------

    /** Backward bit stream: starts after the marker bit of the last byte, reads toward the first byte. */
    static final class Back {
        final byte[] s; final int start, end;
        int bit; // bits left (position of the next bit above, counted from the first bit of the range)

        Back(byte[] s, int start, int end) throws IOException {
            this.s = s; this.start = start; this.end = end;
            if (end <= start) throw new IOException("zstd: fluxo vazio");
            int last = s[end - 1] & 0xFF;
            if (last == 0) throw new IOException("zstd: fluxo sem marcador");
            bit = (end - start - 1) * 8 + (31 - Integer.numberOfLeadingZeros(last));
        }

        /** The n bits below the current position (zeros below the start), most significant first. */
        int peek(int n) {
            if (n == 0) return 0;
            int from = bit - n;
            return (int) bits(from, n);
        }

        void skip(int n) { bit -= n; }
        int read(int n) { int v = peek(n); bit -= n; return v; }
        long readLong(int n) { if (n == 0) return 0; long v = bits(bit - n, n); bit -= n; return v; }
        boolean overflow() { return bit < 0; }

        private long bits(int from, int n) {
            if (from < 0) {
                if (from + n <= 0) return 0;
                return bits(0, n + from) << (-from);
            }
            int byteIdx = from >>> 3, shift = from & 7;
            long v = 0;
            int need = (shift + n + 7) >>> 3;
            for (int i = 0; i < need && i < 8; i++) {
                int at = start + byteIdx + i;
                if (at < end) v |= (long) (s[at] & 0xFF) << (8 * i);
            }
            long r = v >>> shift;
            if (shift + n > 64) { // n up to 31 + shift 7 never exceeds 38; kept for safety
                int at = start + byteIdx + 8;
                if (at < end) r |= (long) (s[at] & 0xFF) << (64 - shift);
            }
            return n == 64 ? r : r & ((1L << n) - 1);
        }
    }

    /** Forward bit stream (least significant bit first), for table descriptions. */
    static final class Fwd {
        final byte[] s; final int start, end; long bit;
        Fwd(byte[] s, int start, int end) { this.s = s; this.start = start; this.end = end; }
        int peek(int n) {
            long v = 0;
            int byteIdx = (int) (bit >>> 3), shift = (int) (bit & 7);
            for (int i = 0; i < 5; i++) { int at = start + byteIdx + i; if (at < end) v |= (long) (s[at] & 0xFF) << (8 * i); }
            return (int) ((v >>> shift) & ((1L << n) - 1));
        }
        void skip(int n) throws IOException { bit += n; if (start + ((bit + 7) >>> 3) > end) throw new IOException("zstd: descrição de tabela truncada"); }
        int read(int n) throws IOException { int v = peek(n); skip(n); return v; }
        int bytePos() { return start + (int) ((bit + 7) >>> 3); }
    }

    // ---- output ---------------------------------------------------------------------------------

    private static final class Out {
        byte[] buf; int size;
        Out(int cap) { buf = new byte[Math.max(1024, Math.min(cap, 64 << 20))]; }
        void ensure(int extra) {
            if (size + extra <= buf.length) return;
            long n = Math.max((long) buf.length * 2, (long) size + extra);
            if (n > MAX_OUTPUT + (1 << 20)) n = MAX_OUTPUT + (1 << 20);
            if (size + extra > n) throw new IllegalStateException("zstd: saída grande demais");
            buf = Arrays.copyOf(buf, (int) n);
        }
        void write(byte[] b, int o, int n) { ensure(n); System.arraycopy(b, o, buf, size, n); size += n; }
        void fill(byte b, int n) { ensure(n); Arrays.fill(buf, size, size + n, b); size += n; }
        void copyBack(int offset, int n) {
            ensure(n);
            int from = size - offset;
            if (offset >= n) System.arraycopy(buf, from, buf, size, n);
            else for (int i = 0; i < n; i++) buf[size + i] = buf[from + i];
            size += n;
        }
    }

    private static int le32(byte[] b, int p) { return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8 | (b[p + 2] & 0xFF) << 16 | (b[p + 3] & 0xFF) << 24; }
    private static int le16(byte[] b, int p) { return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8; }

    // ---- predefined tables (RFC 8878 §3.1.1.3.2.2) ----------------------------------------------

    private static final short[] LL_DEFAULT = {4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1};
    private static final short[] ML_DEFAULT = {1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1};
    private static final short[] OF_DEFAULT = {1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1};

    private static final int[] LL_BASE = new int[36], LL_BITS = new int[36], ML_BASE = new int[53], ML_BITS = new int[53];
    static {
        int[][] ll = {{16, 1}, {18, 1}, {20, 1}, {22, 1}, {24, 2}, {28, 2}, {32, 3}, {40, 3}, {48, 4}, {64, 6}, {128, 7}, {256, 8}, {512, 9},
            {1024, 10}, {2048, 11}, {4096, 12}, {8192, 13}, {16384, 14}, {32768, 15}, {65536, 16}};
        for (int i = 0; i < 16; i++) LL_BASE[i] = i;
        for (int i = 0; i < ll.length; i++) { LL_BASE[16 + i] = ll[i][0]; LL_BITS[16 + i] = ll[i][1]; }
        int[][] ml = {{35, 1}, {37, 1}, {39, 1}, {41, 1}, {43, 2}, {47, 2}, {51, 3}, {59, 3}, {67, 4}, {83, 4}, {99, 5}, {131, 7}, {259, 8}, {515, 9},
            {1027, 10}, {2051, 11}, {4099, 12}, {8195, 13}, {16387, 14}, {32771, 15}, {65539, 16}};
        for (int i = 0; i < 32; i++) ML_BASE[i] = i + 3;
        for (int i = 0; i < ml.length; i++) { ML_BASE[32 + i] = ml[i][0]; ML_BITS[32 + i] = ml[i][1]; }
    }
}
