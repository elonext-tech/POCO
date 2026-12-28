package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.*;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Integration with the real elxengine and real GGUF models (x86_64 host build). Runs only when
 * -Delx.engine=<binary> and -Delx.models=<dir with qwen35-08b.gguf and embgemma-300m-q8.gguf> are given:
 *   ./gradlew :intelligence-core:test --tests '*NativeEngineIT*' -Delx.engine=… -Delx.models=…
 * Results are host measurements, not phone measurements.
 */
class NativeEngineIT {
    static String engine() { return System.getProperty("elx.engine", ""); }
    static File model(String name) { return new File(System.getProperty("elx.models", ""), name); }

    @Test void hybridMemoryWithRealEmbeddings() throws Exception {
        assumeTrue(new File(engine()).canExecute() && model("embgemma-300m-q8.gguf").isFile(), "motor/modelo ausente");
        try (NativeEmbedder e = NativeEmbedder.start("embeddinggemma-300m-q8", "embeddinggemma", engine(), model("embgemma-300m-q8.gguf").getPath(), 4, 60_000)) {
            StringBuilder sweep = new StringBuilder("Varredura do limiar de cosseno (conjunto de desenvolvimento):\n");
            for (double c : new double[] {0.40, 0.45, 0.50, 0.55, 0.60}) sweep.append(String.format(java.util.Locale.ROOT, "  %.2f → %s%n", c, Bench.memory(e, new StringBuilder(), c)));
            Bench.report("memory-cosine-sweep.txt", sweep.toString());
            StringBuilder log = new StringBuilder();
            long t0 = System.nanoTime();
            Bench.MemoryResult m = Bench.memory(e, log);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Bench.report("memory-hybrid.txt", "Memória híbrida (FTS4/BM25 + EmbeddingGemma-300M Q8_0, RRF, cosseno ≥ 0,50 (limiar escolhido neste mesmo conjunto: resultado otimista, ver MEMORY_BENCHMARK.md)): " + m + " — " + ms + " ms no total (host x86_64)\n" + log);
            assertTrue(m.recall5() > 0.8, "híbrido deveria superar o léxico: " + m);
        }
    }

    @Test void realGenerationThroughTheOrchestrator() throws Exception {
        String file = System.getProperty("elx.gen", "qwen35-08b.gguf");
        assumeTrue(new File(engine()).canExecute() && model(file).isFile(), "motor/modelo ausente");
        try (NativeLlm llm = NativeLlm.start(file.replace(".gguf", ""), engine(), model(file).getPath(), 4096, 4, 0.6f, 300_000)) {
            Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
            ai.setLlmProvider(new LlmProvider() {
                @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                @Override public String template(String id) { return "chatml"; }
            });
            ai.handle(Request.text("lembre que meu cachorro se chama Thor"), null);
            StringBuilder streamed = new StringBuilder();
            Response r = ai.handle(Request.text("Sugira duas brincadeiras para fazer com o meu cachorro Thor."), new Intelligence.Sink() {
                @Override public void piece(String t) { streamed.append(t); }
            });
            Response r2 = ai.handle(Request.text("E qual delas gasta mais energia?"), null);
            Bench.report("generation-" + file.replace(".gguf", "") + ".txt", "Pergunta 1 → " + r.route + " [" + r.engineStats + "]\n" + r.text + "\n\nPergunta 2 (continuação) → " + r2.route + " [" + r2.engineStats + "]\n" + r2.text + "\n");
            assertEquals(Response.Route.GENERATIVE, r.route);
            assertFalse(r.text.isEmpty());
            assertTrue(streamed.length() > 0, "streaming");
            assertTrue(r.sources.stream().anyMatch(s -> s.startsWith("memória")), "a memória entrou como contexto");
            java.util.regex.Matcher reuse = java.util.regex.Pattern.compile("reuso=(\\d+)").matcher(r2.engineStats);
            assertTrue(reuse.find() && Integer.parseInt(reuse.group(1)) > 100, "o segundo turno deve reaproveitar o prefixo: " + r2.engineStats);
        }
    }
}
