package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.engine.NativeEmbedder;
import tech.elonext.ai.onnx.OnnxPairModel;
import tech.elonext.ai.rag.CrossEncoder;
import tech.elonext.ai.rag.Embedder;
import tech.elonext.ai.rag.Reranker;
import java.io.File;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Library retrieval (test-fixtures/rag-bench.tsv) with the real models: EmbeddingGemma-300M on elxengine and the
 * mMiniLMv2 cross-encoder on ONNX Runtime through libelxort. Host x86-64 measurements, not phone measurements.
 * Run: -Delx.ort=<libonnxruntime.so> -Delx.rerank=<dir with model_qint8_arm64.onnx + tokenizer.json>
 *      [-Delx.engine=<elxengine> -Delx.models=<dir with embgemma-300m-q8.gguf>]
 */
class RagIT {
    static final List<File> dirs = new ArrayList<>();

    /** -Delx.rerank: one or more directories (comma-separated), each with tokenizer.json and one int8 ONNX model. */
    @BeforeAll
    static void setUp() {
        String ort = System.getProperty("elx.ort", ""), rr = System.getProperty("elx.rerank", "");
        Assumptions.assumeTrue(!ort.isEmpty() && !rr.isEmpty(), "reranker ausente");
        for (String d : rr.split(",")) if (new File(d, "tokenizer.json").isFile()) dirs.add(new File(d));
        Assumptions.assumeTrue(!dirs.isEmpty(), "reranker ausente");
    }

    static File modelFile(File dir) {
        for (String n : new String[] {"model_qint8_arm64.onnx", "model_int8.onnx"}) if (new File(dir, n).isFile()) return new File(dir, n);
        throw new IllegalStateException("sem modelo ONNX em " + dir);
    }

    static CrossEncoder reranker(File dir) {
        return new CrossEncoder(dir.getName(), new File(dir, "tokenizer.json"), OnnxPairModel.opener(modelFile(dir), 4), 0.0); // threshold 0: raw logits, for the sweep
    }

    /** Wrapper that keeps every candidate (margin shifted to +∞), so one run gives the whole threshold sweep. */
    static Reranker keepAll(CrossEncoder ce, long[] calls, long[] ms) {
        return new Reranker() {
            @Override public String modelId() { return ce.modelId(); }
            @Override public float[] score(String q, List<String> p) throws Exception {
                long t0 = System.nanoTime();
                try {
                    float[] raw = ce.score(q, p), shifted = raw.clone();
                    for (int i = 0; i < shifted.length; i++) shifted[i] += 1000f;
                    return shifted;
                } finally { calls[0]++; ms[0] += (System.nanoTime() - t0) / 1_000_000; }
            }
        };
    }

    @Test
    void logitsMatchTheReferenceRuntime() throws Exception {
        CrossEncoder ce = reranker(dirs.get(0));
        Assumptions.assumeTrue(modelFile(dirs.get(0)).getName().equals("model_qint8_arm64.onnx"), "valores de referência são do mMiniLM");
        for (String[] row : Bench.tsv("rerank-logits.tsv")) {
            // Same token ids as the reference library, exactly; the logit may differ slightly between ONNX Runtime
            // builds (1.28.2 here, 1.32.0 in the reference), whose int8 matrix kernels round differently.
            int[] want = Arrays.stream(row[3].split(" ")).mapToInt(Integer::parseInt).toArray();
            assertArrayEquals(want, tech.elonext.ai.rag.SentencePieceTokenizer.load(new File(dirs.get(0), "tokenizer.json")).pair(row[0], row[1], CrossEncoder.MAX_TOKENS));
            float got = ce.score(row[0], Collections.singletonList(row[1]))[0];
            assertEquals(Double.parseDouble(row[2]), got, 0.5, row[0] + " / " + row[1]);
        }
    }

    @Test
    void rerankingOnTheLibraryBenchmark() throws Exception {
        String engine = System.getProperty("elx.engine", "");
        File emb = new File(System.getProperty("elx.models", ""), "embgemma-300m-q8.gguf");
        boolean vectors = new File(engine).canExecute() && emb.isFile();
        StringBuilder rep = new StringBuilder("Benchmark RAG (test-fixtures/rag-bench.tsv: 44 trechos, 75 perguntas com resposta, 20 sem resposta). Host x86-64, 4 threads.\n\n");
        try (NativeEmbedder e = vectors ? NativeEmbedder.start("embeddinggemma-300m-q8", "embeddinggemma", engine, emb.getPath(), 4, 60_000) : null) {
            List<Embedder> embedders = new ArrayList<>();
            embedders.add(null);
            if (e != null) embedders.add(e);
            Bench.RagResult best = null;
            for (Embedder em : embedders) {
                String name = em == null ? "léxico" : "híbrido (BM25 + EmbeddingGemma, RRF)";
                long[] ms = new long[1];
                StringBuilder log = new StringBuilder();
                Bench.RagResult base = Bench.ragScore(Bench.ragRun(em, null, ms), Double.NEGATIVE_INFINITY, log);
                rep.append(name).append(", sem reranker: ").append(base).append(" — ").append(ms[0]).append(" ms\n").append(log).append('\n');
                for (File dir : dirs) {
                    CrossEncoder ce = reranker(dir);
                    long[] calls = {0}, rms = {0};
                    List<Bench.RagCase> cases = Bench.ragRun(em, keepAll(ce, calls, rms), ms);
                    for (Bench.RagCase c : cases) c.scores.replaceAll(v -> v - 1000.0); // back to raw logits
                    rep.append(String.format(Locale.ROOT, "%s + reranker %s: %.0f ms por consulta (abre a rede, pontua até 16 candidatos, fecha)%n",
                            name, dir.getName(), rms[0] / (double) Math.max(1, calls[0])));
                    rep.append("  sem limiar: ").append(Bench.ragScore(cases, Double.NEGATIVE_INFINITY, null)).append('\n');
                    double t = Bench.ragThreshold(cases, 0.95);
                    StringBuilder flog = new StringBuilder();
                    Bench.RagResult r = Bench.ragScore(cases, t, flog);
                    rep.append(String.format(Locale.ROOT, "  limiar %+.2f (menor com precisão ≥ 0,95 neste conjunto — otimista): %s%n", t, r));
                    rep.append("  ").append(Bench.ragTwoFold(cases, 0.95)).append('\n').append(flog).append('\n');
                    if (em == null) { // lexical first stage (no embedder installed): does query expansion recover recall?
                        List<Bench.RagCase> xc = Bench.ragRun(null, keepAll(ce, calls, rms), ms, true);
                        for (Bench.RagCase c : xc) c.scores.replaceAll(v -> v - 1000.0);
                        rep.append("  com expansão PRF, sem limiar: ").append(Bench.ragScore(xc, Double.NEGATIVE_INFINITY, null)).append('\n');
                        double xt = Bench.ragThreshold(xc, 0.95);
                        rep.append(String.format(Locale.ROOT, "  com expansão PRF, limiar %+.2f: %s%n", xt, Bench.ragScore(xc, xt, null)));
                        rep.append("  com expansão PRF, ").append(Bench.ragTwoFold(xc, 0.95)).append("\n\n");
                    }
                    if (em != null && (best == null || r.recall5() > best.recall5())) best = r;
                    StringBuilder dump = new StringBuilder();
                    for (Bench.RagCase c : cases) dump.append(c.want).append('\t').append(c.question).append('\t').append(c.got).append('\t').append(c.scores).append('\n');
                    Bench.report("rag-cases-" + dir.getName() + "-" + (em == null ? "lex" : "hybrid") + ".tsv", dump.toString());
                }
            }
            Bench.report("rag-rerank.txt", rep.toString());
            if (best != null) assertTrue(best.recall5() > 0.8, best.toString());
        }
    }
}
