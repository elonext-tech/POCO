package tech.elonext.ai.engine;

import tech.elonext.ai.rag.Embedder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Embeddings from a GGUF embedding model through elxengine --embedding. Query/document prefixes
 * follow each model card: EmbeddingGemma uses "task: search result | query:" and "title: none | text:",
 * Qwen3-Embedding uses an instruction for queries only.
 */
public final class NativeEmbedder implements Embedder, Closeable {
    private final String modelId, queryPrefix, documentPrefix;
    private final EngineProcess process;
    private int dim;

    public NativeEmbedder(String modelId, EngineProcess p, String queryPrefix, String documentPrefix) {
        this.modelId = modelId; this.process = p; this.queryPrefix = queryPrefix; this.documentPrefix = documentPrefix;
    }

    public static NativeEmbedder start(String modelId, String family, String engineBinary, String modelPath, int threads, long timeoutMs) throws IOException {
        List<String> cmd = Arrays.asList(engineBinary, "-m", modelPath, "--embedding", "-c", "2048", "-t", Integer.toString(threads), "-b", "2048");
        String q, d;
        if ("qwen3-embedding".equals(family)) { q = "Instruct: Given a question, retrieve passages that answer it\nQuery:"; d = ""; }
        else if ("e5".equals(family)) { q = "query: "; d = "passage: "; }
        else { q = "task: search result | query: "; d = "title: none | text: "; }
        return new NativeEmbedder(modelId, EngineProcess.start(cmd, timeoutMs), q, d);
    }

    @Override public String modelId() { return modelId; }
    @Override public int dimension() { return dim; }
    @Override public float[] embedQuery(String text) throws IOException { return embed(queryPrefix + text); }
    @Override public float[] embedDocument(String text) throws IOException { return embed(documentPrefix + text); }

    public synchronized float[] embed(String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        process.send("EMBED " + b.length, b);
        String l = process.readLine();
        if (l == null) throw new IOException("motor de embeddings encerrou");
        if (!l.startsWith("E ")) throw new IOException("motor: " + l);
        String[] f = l.split(" ");
        int n = Integer.parseInt(f[1]);
        float[] v = new float[n];
        for (int i = 0; i < n; i++) v[i] = Float.parseFloat(f[i + 2]);
        dim = n;
        return v;
    }

    public boolean healthy() { return process.alive(); }
    @Override public void close() { process.close(); }
}
