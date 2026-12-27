package tech.elonext.ai.onnx;

import tech.elonext.ai.rag.CrossEncoder;
import java.io.File;
import java.io.IOException;

/** Cross-encoder network on ONNX Runtime: inputs input_ids and attention_mask (int64), output logits [rows, 1]. */
public final class OnnxPairModel implements CrossEncoder.PairModel {
    private final OnnxSession session;

    private OnnxPairModel(OnnxSession s) { session = s; }

    /** Opener for {@link CrossEncoder}: each call opens a session without the memory arena, closed after the query. */
    public static CrossEncoder.Opener opener(File model, int threads) {
        return () -> new OnnxPairModel(OnnxSession.open(model, threads, false));
    }

    @Override
    public float[] logits(long[] ids, long[] mask, int rows, int cols) throws IOException {
        long[] shape = {rows, cols};
        OnnxSession.Output[] out = session.run(new String[] {"input_ids", "attention_mask"}, new Object[] {ids, mask},
                new long[][] {shape, shape}, new String[] {"logits"});
        return out[0].floats();
    }

    @Override
    public void close() { session.close(); }
}
