package tech.elonext.ai.rag;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

/**
 * SentencePiece Unigram tokenizer read from a Hugging Face {@code tokenizer.json} (XLM-RoBERTa family: the
 * multilingual cross-encoder reranker). Pipeline, as the file declares it: normalization (the file's precompiled
 * nmt_nfkc map, approximated here by NFKC plus removal of control characters), whitespace split, Metaspace with a
 * "▁" prefix per word, then Viterbi over the piece log-probabilities. Pair template {@code <s> A </s></s> B </s>}.
 *
 * <p>Memory: the 250k-piece vocabulary is held in one char pool plus an open-addressing table (about 7 MB for
 * XLM-R) instead of 250k String/HashMap entries (about 25 MB). Read once, it can be dropped with the reranker.
 */
public final class SentencePieceTokenizer {
    public static final int BOS = 0, PAD = 1, EOS = 2, UNK = 3;
    private static final char META = '\u2581';

    private final char[] pool;
    private final int[] start, length;
    private final float[] scores;
    private final int[] table;
    private final int mask, maxPiece;
    private final float unkScore;

    private SentencePieceTokenizer(char[] pool, int[] start, int[] length, float[] scores, int n) {
        this.pool = pool; this.start = start; this.length = length; this.scores = scores;
        int cap = Integer.highestOneBit(Math.max(4, n * 2 - 1)) << 1;
        table = new int[cap];
        Arrays.fill(table, -1);
        mask = cap - 1;
        int longest = 1;
        float min = 0;
        for (int id = 0; id < n; id++) {
            longest = Math.max(longest, length[id]);
            min = Math.min(min, scores[id]);
            if (id <= UNK) continue; // special tokens are never produced from text
            int h = hash(pool, start[id], length[id]) & mask;
            while (table[h] >= 0) h = (h + 1) & mask;
            table[h] = id;
        }
        maxPiece = longest;
        unkScore = min - 10f; // same penalty as the reference implementation
    }

    public int size() { return scores.length; }

    /** Reads the vocabulary from a tokenizer.json (model type Unigram). */
    public static SentencePieceTokenizer load(File tokenizerJson) throws IOException {
        try (Reader r = new BufferedReader(new InputStreamReader(new FileInputStream(tokenizerJson), StandardCharsets.UTF_8), 1 << 16)) {
            return read(r);
        }
    }

    public static SentencePieceTokenizer read(Reader in) throws IOException {
        Scanner s = new Scanner(in);
        // Find "model": {... "type": "Unigram" ... "vocab": [ ... ] }; the vocab is the only array of [string, number] pairs.
        if (!s.seekKey("model")) throw new IOException("tokenizer.json sem \"model\"");
        if (!s.seekKey("vocab")) throw new IOException("tokenizer.json sem vocabulário");
        s.expect('[');
        StringBuilder pool = new StringBuilder(1 << 21);
        int[] start = new int[1 << 18], length = new int[1 << 18];
        float[] scores = new float[1 << 18];
        int n = 0;
        for (int c = s.skipWs(); c != ']'; c = s.skipWs()) {
            if (c == ',') { s.next(); continue; }
            s.expect('[');
            s.skipWs();
            String piece = s.string();
            s.skipWs();
            s.expect(',');
            s.skipWs();
            double score = s.number();
            s.skipWs();
            s.expect(']');
            if (n == start.length) {
                start = Arrays.copyOf(start, n * 2); length = Arrays.copyOf(length, n * 2); scores = Arrays.copyOf(scores, n * 2);
            }
            start[n] = pool.length(); length[n] = piece.length(); scores[n] = (float) score;
            pool.append(piece);
            n++;
        }
        if (n <= UNK) throw new IOException("vocabulário vazio");
        char[] chars = new char[pool.length()];
        pool.getChars(0, chars.length, chars, 0);
        return new SentencePieceTokenizer(chars, Arrays.copyOf(start, n), Arrays.copyOf(length, n), Arrays.copyOf(scores, n), n);
    }

    /** Builds a tokenizer from explicit pieces (ids follow the list order; the first four are the special tokens). */
    public static SentencePieceTokenizer of(List<String> pieces, float[] scores) {
        StringBuilder pool = new StringBuilder();
        int n = pieces.size();
        int[] start = new int[n], length = new int[n];
        for (int i = 0; i < n; i++) { start[i] = pool.length(); length[i] = pieces.get(i).length(); pool.append(pieces.get(i)); }
        char[] chars = new char[pool.length()];
        pool.getChars(0, chars.length, chars, 0);
        return new SentencePieceTokenizer(chars, start, length, scores.clone(), n);
    }

    /** Text normalization: NFKC, control characters removed, whitespace runs collapsed (nmt_nfkc approximation). */
    static String normalize(String text) {
        String t = Normalizer.normalize(text, Normalizer.Form.NFKC);
        StringBuilder b = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) b.append(' ');
            else if (Character.getType(c) == Character.CONTROL || Character.getType(c) == Character.FORMAT) continue;
            else b.append(c);
        }
        return b.toString();
    }

    /** Token ids of a text, without special tokens. */
    public int[] encode(String text) {
        String t = normalize(text);
        IntList out = new IntList();
        int i = 0;
        while (i < t.length()) {
            while (i < t.length() && t.charAt(i) == ' ') i++;
            int j = i;
            while (j < t.length() && t.charAt(j) != ' ') j++;
            if (j > i) viterbi(META + t.substring(i, j), out);
            i = j;
        }
        return out.toArray();
    }

    /** Pieces of a text (for tests and diagnostics). */
    public List<String> pieces(String text) {
        List<String> p = new ArrayList<>();
        for (int id : encode(text)) p.add(id == UNK ? "<unk>" : new String(pool, start[id], length[id]));
        return p;
    }

    private void viterbi(String w, IntList out) {
        int n = w.length();
        float[] best = new float[n + 1];
        int[] from = new int[n + 1], piece = new int[n + 1];
        Arrays.fill(best, Float.NEGATIVE_INFINITY);
        best[0] = 0;
        for (int i = 0; i < n; i++) {
            if (best[i] == Float.NEGATIVE_INFINITY) continue;
            boolean single = false;
            for (int len = 1; len <= maxPiece && i + len <= n; len++) {
                int id = lookup(w, i, len);
                if (id < 0) continue;
                if (len == 1 || (len == 2 && Character.isHighSurrogate(w.charAt(i)))) single = true;
                float s = best[i] + scores[id];
                if (s > best[i + len]) { best[i + len] = s; from[i + len] = i; piece[i + len] = id; }
            }
            if (!single) { // no piece for this character: one <unk> covering it (a surrogate pair counts as one character)
                int len = Character.isHighSurrogate(w.charAt(i)) && i + 1 < n ? 2 : 1;
                float s = best[i] + unkScore;
                if (s > best[i + len]) { best[i + len] = s; from[i + len] = i; piece[i + len] = UNK; }
            }
        }
        IntList rev = new IntList();
        for (int e = n; e > 0; e = from[e]) rev.add(piece[e]);
        int last = -1;
        for (int k = rev.size - 1; k >= 0; k--) {
            int id = rev.data[k];
            if (id == UNK && last == UNK) continue; // consecutive unknowns are fused into one
            out.add(id);
            last = id;
        }
    }

    private int lookup(String w, int off, int len) {
        int h = 0;
        for (int k = 0; k < len; k++) h = 31 * h + w.charAt(off + k);
        h = mix(h) & mask;
        for (int id = table[h]; id >= 0; h = (h + 1) & mask, id = table[h]) {
            if (length[id] != len) continue;
            int s = start[id], k = 0;
            while (k < len && pool[s + k] == w.charAt(off + k)) k++;
            if (k == len) return id;
        }
        return -1;
    }

    private static int hash(char[] a, int off, int len) {
        int h = 0;
        for (int k = 0; k < len; k++) h = 31 * h + a[off + k];
        return mix(h);
    }

    private static int mix(int h) { h ^= h >>> 16; h *= 0x85ebca6b; h ^= h >>> 13; return h; }

    /** One encoded (query, passage) pair: {@code <s> q </s></s> p </s>}, the passage truncated to fit maxTokens. */
    public int[] pair(String query, String passage, int maxTokens) {
        int[] q = encode(query), p = encode(passage);
        int qn = Math.min(q.length, Math.max(8, maxTokens / 4));
        int pn = Math.max(0, Math.min(p.length, maxTokens - qn - 4));
        int[] ids = new int[qn + pn + 4];
        int k = 0;
        ids[k++] = BOS;
        System.arraycopy(q, 0, ids, k, qn); k += qn;
        ids[k++] = EOS; ids[k++] = EOS;
        System.arraycopy(p, 0, ids, k, pn); k += pn;
        ids[k] = EOS;
        return ids;
    }

    private static final class IntList {
        int[] data = new int[32]; int size;
        void add(int v) { if (size == data.length) data = Arrays.copyOf(data, size * 2); data[size++] = v; }
        int[] toArray() { return Arrays.copyOf(data, size); }
    }

    /** Minimal streaming JSON reader: just enough to reach and read the vocab without building a tree. */
    private static final class Scanner {
        private final Reader in;
        private int peeked = -2;
        Scanner(Reader in) { this.in = in; }

        int peek() throws IOException { if (peeked == -2) peeked = in.read(); return peeked; }
        int next() throws IOException { int c = peek(); peeked = -2; return c; }
        int skipWs() throws IOException { int c; while ((c = peek()) == ' ' || c == '\n' || c == '\r' || c == '\t') next(); return c; }
        void expect(char want) throws IOException { int c = next(); if (c != want) throw new IOException("JSON inválido: esperado '" + want + "', lido " + (c < 0 ? "fim" : "'" + (char) c + "'")); }

        /** Advances past the next object key equal to name (any depth), leaving the reader at its value. */
        boolean seekKey(String name) throws IOException {
            for (int c = next(); c >= 0; c = next()) {
                if (c != '"') continue;
                String s = rest();
                skipWs();
                if (peek() == ':') { next(); skipWs(); if (s.equals(name)) return true; }
            }
            return false;
        }

        String string() throws IOException { expect('"'); return rest(); }

        private String rest() throws IOException {
            StringBuilder b = new StringBuilder();
            for (int c = next(); ; c = next()) {
                if (c < 0) throw new IOException("JSON inválido: texto sem fim");
                if (c == '"') return b.toString();
                if (c != '\\') { b.append((char) c); continue; }
                int e = next();
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': {
                        int v = 0;
                        for (int k = 0; k < 4; k++) v = v * 16 + Character.digit(next(), 16);
                        b.append((char) v);
                        break;
                    }
                    default: b.append((char) e);
                }
            }
        }

        double number() throws IOException {
            StringBuilder b = new StringBuilder();
            for (int c = peek(); c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E' || (c >= '0' && c <= '9'); c = peek()) b.append((char) next());
            return Double.parseDouble(b.toString());
        }
    }
}
