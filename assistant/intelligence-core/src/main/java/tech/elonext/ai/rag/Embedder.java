package tech.elonext.ai.rag;

/** Turns text into an L2-normalized vector. Implementations: native llama.cpp embedding model (EmbeddingGemma, Qwen3-Embedding). */
public interface Embedder {
    /** Identifier stored with every vector, so changing the model forces a reindex instead of mixing spaces. */
    String modelId();
    int dimension();
    /** Text of a query (retrieval side) — models like EmbeddingGemma use different prefixes for queries and documents. */
    float[] embedQuery(String text) throws Exception;
    float[] embedDocument(String text) throws Exception;
}
