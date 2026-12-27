package tech.elonext.ai.rag;

import java.io.File;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.util.List;

/**
 * Compact multilingual cross-encoder (mMiniLMv2-L12-H384 trained on mMARCO, int8 ONNX, ~119 MB). The network is
 * opened for each query and closed right after: it is never resident between questions (the resource governor
 * decides whether it may be opened at all). Only the tokenizer vocabulary (~7 MB) is kept, behind a soft reference
 * the garbage collector may reclaim under memory pressure.
 */
public final class CrossEncoder implements Reranker {
    /** Batch scorer over padded token ids: rows × cols ids and mask, one logit per row. */
    public interface PairModel extends AutoCloseable {
        float[] logits(long[] ids, long[] mask, int rows, int cols) throws IOException;
        @Override void close();
    }

    /** Opens the network (ONNX Runtime on Android and on the host). */
    public interface Opener { PairModel open() throws IOException; }

    public static final int MAX_TOKENS = 256;
    /** Pairs per network call: bounds the activation memory (peak RAM grows with batch × length²). */
    public static final int BATCH = 8;

    private final String id;
    private final File tokenizerFile;
    private final Opener opener;
    private final int maxTokens;
    private final double threshold;
    private SoftReference<SentencePieceTokenizer> tokenizer = new SoftReference<>(null);
    private SentencePieceTokenizer pinned;

    /** @param threshold calibrated abstention logit of this model (catalog field "threshold"); scores are logit − threshold. */
    public CrossEncoder(String id, File tokenizerFile, Opener opener, double threshold) {
        this.id = id; this.tokenizerFile = tokenizerFile; this.opener = opener; this.threshold = threshold; this.maxTokens = MAX_TOKENS;
    }

    /** For tests: a tokenizer given directly. */
    public CrossEncoder(String id, SentencePieceTokenizer tok, Opener opener, double threshold) {
        this(id, (File) null, opener, threshold);
        this.pinned = tok;
    }

    public double threshold() { return threshold; }
    @Override public String modelId() { return id; }

    synchronized SentencePieceTokenizer tokenizer() throws IOException {
        if (pinned != null) return pinned;
        SentencePieceTokenizer t = tokenizer.get();
        if (t == null) { t = SentencePieceTokenizer.load(tokenizerFile); tokenizer = new SoftReference<>(t); }
        return t;
    }

    @Override
    public float[] score(String query, List<String> passages) throws IOException {
        float[] out = new float[passages.size()];
        if (out.length == 0) return out;
        SentencePieceTokenizer tok = tokenizer();
        try (PairModel m = opener.open()) {
            for (int from = 0; from < out.length; from += BATCH) {
                int n = Math.min(BATCH, out.length - from);
                int[][] rows = new int[n][];
                int cols = 0;
                for (int i = 0; i < n; i++) { rows[i] = tok.pair(query, passages.get(from + i), maxTokens); cols = Math.max(cols, rows[i].length); }
                long[] ids = new long[n * cols], mask = new long[n * cols];
                for (int i = 0; i < n; i++)
                    for (int j = 0; j < cols; j++) {
                        boolean real = j < rows[i].length;
                        ids[i * cols + j] = real ? rows[i][j] : SentencePieceTokenizer.PAD;
                        mask[i * cols + j] = real ? 1 : 0;
                    }
                float[] logits = m.logits(ids, mask, n, cols);
                if (logits.length != n) throw new IOException("reranker devolveu " + logits.length + " notas para " + n + " trechos");
                for (int i = 0; i < n; i++) out[from + i] = (float) (logits[i] - threshold);
            }
        }
        return out;
    }
}
