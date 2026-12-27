package tech.elonext.ai;

import org.junit.jupiter.api.Test;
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
 * T55 measurement with real models: offline translation by the local model through the whole path (classifier, router,
 * prompt), scored with chrF against the references of test-fixtures/translation-dev.tsv (development set, same author
 * as the code; not blind). Host x86-64, not the device. Prints per direction and per sentence; asserts only that every
 * request was answered by the model. Skipped without the engine and models.
 *   ./gradlew :intelligence-core:test --tests '*TranslationIT*' -Delx.engine=… -Delx.models=… -Delx.translation=qwen35-08b.gguf,qwen35-2b.gguf
 */
class TranslationIT {
    @Test void translatesTheDevelopmentSet() throws Exception {
        String engine = System.getProperty("elx.engine", ""), list = System.getProperty("elx.translation", "");
        assumeTrue(new File(engine).canExecute() && !list.isEmpty(), "motor/modelos ausentes");
        List<String[]> rows = Bench.tsv("translation-dev.tsv");
        StringBuilder out = new StringBuilder("Tradução offline pelo modelo local (T55), " + rows.size()
            + " pedidos do conjunto de desenvolvimento (mesmo autor do código, não cego), chrF 0–100, host x86-64:\n");
        for (String file : list.split(",")) {
            File model = new File(System.getProperty("elx.models", ""), file.trim());
            assumeTrue(model.isFile(), "modelo ausente: " + model);
            try (NativeLlm llm = NativeLlm.start(file.trim().replace(".gguf", ""), engine, model.getPath(), 2048, 4, 0.6f, 300_000)) {
                Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
                ai.setLlmProvider(new LlmProvider() {
                    @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                    @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                    @Override public String template(String id) { return "chatml"; }
                });
                Map<String, double[]> per = new TreeMap<>();   // direction → {sum, count}
                int generative = 0; long ms = 0;
                StringBuilder lines = new StringBuilder();
                for (String[] r : rows) {
                    Response a = ai.handle(Request.text(r[1]), null);
                    if (a.route == Response.Route.GENERATIVE) generative++;
                    ms += a.latencyMs;
                    double c = ChrF.score(a.text.trim(), r[2]);
                    double[] acc = per.computeIfAbsent(r[0], k -> new double[2]);
                    acc[0] += c; acc[1]++;
                    lines.append(String.format(Locale.ROOT, "  %5.1f  [%s] %s → %s%n", c, r[0], r[2], a.text.replace('\n', ' ').trim()));
                }
                double all = 0; int n = 0;
                out.append(llm.modelId()).append(": pelo modelo ").append(generative).append('/').append(rows.size());
                for (Map.Entry<String, double[]> e : per.entrySet()) {
                    out.append(String.format(Locale.ROOT, "; %s %.1f (%d)", e.getKey(), e.getValue()[0] / e.getValue()[1], (int) e.getValue()[1]));
                    all += e.getValue()[0]; n += (int) e.getValue()[1];
                }
                out.append(String.format(Locale.ROOT, "; média %.1f; latência média %d ms%n", all / n, ms / rows.size())).append(lines);
                assertEquals(rows.size(), generative, "todo pedido de tradução vai ao modelo local");
            }
        }
        Bench.report("translation.txt", out.toString());
        System.out.println(out);
    }
}
