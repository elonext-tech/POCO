package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.*;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.language.LanguageDetector;
import tech.elonext.ai.util.Text;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Module 18 with real models: a question written in another language is noticed, answered in that language and right.
 * Development questions by this team, on the computer. Prints both rates per language; asserts only that all ran.
 *   ./gradlew :intelligence-core:test --tests '*LanguagesIT*' -Delx.engine=… -Delx.models=… -Delx.gen=qwen35-2b.gguf
 */
class LanguagesIT {
    @Test void answersInTheLanguageOfTheQuestion() throws Exception {
        String engine = System.getProperty("elx.engine", ""), gen = System.getProperty("elx.gen", "");
        File model = new File(System.getProperty("elx.models", ""), gen);
        assumeTrue(new File(engine).canExecute() && model.isFile(), "motor/modelo ausentes");
        List<String[]> rows = Bench.tsv("idiomas-dev.tsv");
        Map<String, int[]> per = new LinkedHashMap<>();
        StringBuilder lines = new StringBuilder();
        LanguageDetector detector = new LanguageDetector();
        int n = 0;
        try (NativeLlm llm = NativeLlm.start(gen.replace(".gguf", ""), engine, model.getPath(), 4096, 4, 0.6f, 300_000)) {
            for (String[] r : rows) {
                Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
                ai.setLlmProvider(new LlmProvider() {
                    @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                    @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                    @Override public String template(String id) { return gen.startsWith("gemma4") ? "gemma4" : "chatml"; }
                });
                Response a = ai.handle(Request.text(r[1]), null);
                String said = a.text.split("\n\n\\(")[0], got = detector.detect(said).language;
                boolean lang = r[0].equals(got), right = false;
                for (String e : r[2].split("\\|")) right |= Text.fold(said).contains(Text.fold(e));
                int[] v = per.computeIfAbsent(r[0], k -> new int[3]);
                v[0]++; if (lang) v[1]++; if (right) v[2]++;
                n++;
                lines.append(lang ? "  " : "L ").append(right ? "  " : "C ").append(r[0]).append(' ').append(r[1]).append(" → [").append(got).append(' ').append(a.route).append("] ").append(Text.clip(said.replace('\n', '|'), 200)).append('\n');
            }
        }
        StringBuilder out = new StringBuilder("Idiomas com " + gen + ", computador (L = idioma trocado, C = conteúdo errado)\n");
        for (Map.Entry<String, int[]> e : per.entrySet()) out.append("  ").append(e.getKey()).append(": no idioma ").append(e.getValue()[1]).append('/').append(e.getValue()[0]).append(", certas ").append(e.getValue()[2]).append('/').append(e.getValue()[0]).append('\n');
        Bench.report("idiomas-" + gen + ".txt", out.toString() + lines);
        System.out.println(out);
        assertEquals(rows.size(), n);
    }
}
