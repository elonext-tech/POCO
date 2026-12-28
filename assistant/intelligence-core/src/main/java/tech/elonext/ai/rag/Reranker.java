package tech.elonext.ai.rag;

import java.util.List;

/**
 * Second-stage relevance: scores each (query, passage) pair jointly, after BM25 + vectors + RRF have narrowed the
 * candidates. Each score is a margin over the model's own calibrated abstention point (RAG_BENCHMARK.md): ≥ 0 means
 * the passage answers the query, < 0 that it does not. Margins of different models are therefore comparable.
 */
public interface Reranker {
    String modelId();

    /** Margin per passage (logit − calibrated threshold), in the order given. */
    float[] score(String query, List<String> passages) throws Exception;

    /**
     * The same, for a caller that can wait {@code maxMs} at most. An implementation that knows it would take longer throws,
     * and the caller keeps the order it had. The default ignores the limit.
     */
    default float[] score(String query, List<String> passages, long maxMs) throws Exception { return score(query, passages); }
}
