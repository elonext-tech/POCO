package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.packs.PackBuilder;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.6.0, etapa 41: the six questions of the mission against a pack built from a ZIM (the 2026 path), with short
 * articles written for the test (scripts/fixtures/make-wiki-ciencia-zim.py, libzim 3.8.0). Without the model, and with
 * a model that fails, the answer is the cited passage; nothing is made up.
 */
class WikipediaQueriesTest {
    static final String[][] CASES = {
        {"Por que o céu é azul?", "Dispersão de Rayleigh", "azul"},
        {"Dispersão de Rayleigh", "Dispersão de Rayleigh", "comprimento de onda"},
        {"Fotossíntese", "Fotossíntese", "luz"},
        {"Quem foi Santos Dumont?", "Santos Dumont", "inventor"},
        {"Como funciona a gravidade?", "Gravidade", "massa"},
        {"Qual é a diferença entre bactéria e vírus?", null, "célula"},
        {"o que é fotossintese?", "Fotossíntese", "luz"},
        {"Espalhamento Rayleigh", "Dispersão de Rayleigh", "azul"},
    };

    static JdbcDb pack() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        f.deleteOnExit();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("id", "wikipedia-pt-teste#2026"); meta.put("title", "Wikipédia de teste"); meta.put("source", "fixture"); meta.put("license", "CC BY-SA 4.0");
        meta.put("snapshot", "2026-05-01"); meta.put("language", "pt");
        assertTrue(PackBuilder.build(db, Collections.singletonList(Bench.fixtures().resolve("wiki-ciencia.zim").toFile()), meta, null, () -> false));
        return db;
    }

    static void check(Intelligence ai, String why) {
        for (String[] c : CASES) {
            Response r = ai.handle(Request.text(c[0]), null);
            assertEquals(Response.Route.KNOWLEDGE, r.route, why + ": " + c[0] + " → " + r.text);
            assertTrue(r.text.toLowerCase(Locale.ROOT).contains(c[2]), c[0] + " → " + r.text);
            if (c[1] != null) assertTrue(r.sources.stream().anyMatch(s -> s.contains(c[1])), c[0] + " → " + r.sources);
            assertTrue(r.text.contains("Wikipédia de teste") && r.text.contains("2026"), "cita a fonte e a data: " + r.text);
        }
    }

    @Test void answeredWithoutAnyModel() throws Exception {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        ai.packs.add(pack());
        check(ai, "sem modelo");
        assertEquals(0, llm.loads);
    }

    @Test void aFailingModelDoesNotBlockTheExtractiveAnswer() throws Exception {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        llm.fail = new IllegalStateException("falha simulada do motor");
        ai.setLlmProvider(llm);
        ai.packs.add(pack());
        check(ai, "modelo falhando");
    }
}
