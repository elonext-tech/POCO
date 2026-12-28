package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.*;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * T53 measurement with real models: how often the checks of numbers, names (T35) and sentences (T53) flag the answers a
 * real model writes over the RAG development set (not blind; same author as the code). Prints the counts and the flagged
 * sentences for a person to read; asserts only that every question was answered. Skipped without the engine and models.
 *   ./gradlew :intelligence-core:test --tests '*GroundingIT*' -Delx.engine=… -Delx.models=… -Delx.grounding=qwen35-08b.gguf
 */
class GroundingIT {
    @Test void flagsOnRealAnswers() throws Exception {
        String engine = System.getProperty("elx.engine", ""), list = System.getProperty("elx.grounding", "");
        assumeTrue(new File(engine).canExecute() && !list.isEmpty(), "motor/modelos ausentes");
        List<String[]> rows = Bench.tsv("rag-bench.tsv");
        StringBuilder doc = new StringBuilder();
        List<String> questions = new ArrayList<>();
        for (String[] r : rows) {
            if ("P".equals(r[0])) doc.append("\n# ").append(r[2]).append("\n").append(r[3]).append("\n");
            else if ("Q".equals(r[0])) questions.add(r[2]);
        }
        StringBuilder out = new StringBuilder("Verificação com fontes (T35 + T53), " + questions.size() + " perguntas do conjunto de desenvolvimento, host x86-64:\n");
        for (String file : list.split(",")) {
            File model = new File(System.getProperty("elx.models", ""), file.trim());
            assumeTrue(model.isFile(), "modelo ausente: " + model);
            try (NativeLlm llm = NativeLlm.start(file.replace(".gguf", ""), engine, model.getPath(), 4096, 4, 0.6f, 300_000)) {
                Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
                ai.setLlmProvider(new LlmProvider() {
                    @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                    @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                    @Override public String template(String id) { return "chatml"; }
                });
                ai.knowledge.importDocument("bench.md", doc.toString().getBytes(StandardCharsets.UTF_8), "teste", "bench", "própria");
                int answered = 0, checkedClaims = 0, badClaims = 0, replaced = 0, checkedSentences = 0, badSentences = 0;
                StringBuilder flagged = new StringBuilder();
                for (String q : questions) {
                    ai.lastGrounding = null; ai.lastSentences = null;
                    Response r = ai.handle(Request.text(q), null);
                    if (!r.text.isEmpty()) answered++;
                    if (ai.lastGrounding != null) { checkedClaims += ai.lastGrounding.checked; badClaims += ai.lastGrounding.unsupported.size(); }
                    if (r.tools.contains("grounding:corrigido")) replaced++;
                    if (ai.lastSentences != null) {
                        checkedSentences += ai.lastSentences.checked; badSentences += ai.lastSentences.unsupported.size();
                        for (String s : ai.lastSentences.unsupported) flagged.append("  [").append(q).append("] ").append(s).append('\n');
                    }
                }
                out.append(llm.modelId()).append(": respondidas ").append(answered).append('/').append(questions.size())
                    .append("; números e nomes sem apoio ").append(badClaims).append('/').append(checkedClaims)
                    .append("; respostas trocadas pelo trecho ").append(replaced)
                    .append("; frases sem apoio ").append(badSentences).append('/').append(checkedSentences).append('\n').append(flagged);
                assertEquals(questions.size(), answered);
            }
        }
        System.out.println(out);
    }
}
