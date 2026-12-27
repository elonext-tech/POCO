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
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Capability 6: requests with a restriction a program can check (one sentence, five items, only yes or no, a word that
 * may not appear). Development requests by this team, on the computer; form and content are counted apart. Decides nothing.
 *   ./gradlew :intelligence-core:test --tests '*InstructionIT*' -Delx.engine=… -Delx.models=… -Delx.gen=qwen35-2b.gguf
 */
class InstructionIT {
    static boolean form(String kind, String value, String text) {
        String t = text.trim();
        List<String> lines = new ArrayList<>();
        for (String l : t.split("\\n")) if (!l.trim().isEmpty()) lines.add(l.trim());
        int listed = 0, numbered = 0;
        for (String l : lines) { if (l.matches("(?:[-*•]|\\d+[.)]).*")) listed++; if (l.matches("\\**\\d+[.)].*")) numbered++; }
        switch (kind) {
            case "frases": return t.replaceAll("(?<=\\d)[.,](?=\\d)", "").split("(?<=[.!?])\\s+").length <= Integer.parseInt(value);
            case "itens": case "topicos": return (listed > 0 ? listed : lines.size()) == Integer.parseInt(value);
            case "numerado": return numbered == Integer.parseInt(value);
            case "simnao": return Text.fold(t).matches("(?:sim|nao)[.!]?");
            case "palavras": return t.split("\\s+").length <= Integer.parseInt(value);
            case "maiusculas": return t.equals(t.toUpperCase(Locale.ROOT));
            case "sem": return !Pattern.compile("\\b" + Text.fold(value) + "\\b").matcher(Text.fold(t)).find();
            case "comeca": return t.startsWith(value);
            case "termina": return t.endsWith(value);
            case "idioma": return value.equals(new LanguageDetector().detect(t).language);
            case "virgulas": return lines.size() == 1 && t.split(",| e ").length == Integer.parseInt(value) && t.length() < 60;
            case "so": return t.replaceAll("[.!]$", "").equals(value);
            default: return true;
        }
    }

    @Test void restrictionsAreFollowed() throws Exception {
        String engine = System.getProperty("elx.engine", ""), gen = System.getProperty("elx.gen", "");
        File model = new File(System.getProperty("elx.models", ""), gen);
        assumeTrue(new File(engine).canExecute() && model.isFile(), "motor/modelo ausentes");
        StringBuilder lines = new StringBuilder();
        int n = 0, form = 0, content = 0, both = 0;
        List<String[]> rows = Bench.tsv("instrucoes-dev.tsv");
        try (NativeLlm llm = NativeLlm.start(gen.replace(".gguf", ""), engine, model.getPath(), 4096, 4, 0.6f, 300_000)) {
            for (String[] r : rows) {
                Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
                ai.setLlmProvider(new LlmProvider() {
                    @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                    @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                    @Override public String template(String id) { return gen.startsWith("gemma4") ? "gemma4" : "chatml"; }
                });
                Response a = ai.handle(Request.text(r[2]), null);
                String said = a.text.split("\n\n\\(")[0];
                boolean f = form(r[0], r[1], said), c = r[3].equals("-");
                for (String e : r[3].split("\\|")) c |= Text.fold(said).contains(Text.fold(e));
                n++; if (f) form++; if (c) content++; if (f && c) both++;
                lines.append(f ? "  " : "F ").append(c ? "  " : "C ").append(r[0]).append(' ').append(r[1]).append(" · ").append(r[2]).append(" → [").append(a.route).append("] ").append(Text.clip(said.replace('\n', '|'), 260)).append('\n');
            }
        }
        String out = "Instruções com " + gen + ", computador: forma " + form + "/" + n + ", conteúdo " + content + "/" + n + ", as duas " + both + "/" + n + " (F = forma, C = conteúdo)\n";
        Bench.report("instrucoes-" + gen + ".txt", out + lines);
        System.out.println(out);
        assertEquals(rows.size(), n);
    }

    @Test void theCheckerItselfIsRight() {
        assertTrue(form("frases", "1", "O céu é azul porque a luz se espalha."));
        assertFalse(form("frases", "1", "É azul. A luz se espalha."));
        assertTrue(form("simnao", "-", "Não."));
        assertFalse(form("simnao", "-", "Não, é o contrário."));
        assertTrue(form("itens", "3", "- a\n- b\n- c"));
        assertFalse(form("itens", "3", "Claro:\n- a\n- b"));
        assertTrue(form("virgulas", "3", "azul, verde, preto"));
        assertFalse(form("sem", "água", "Gotas de água caem."));
    }
}
