package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.memory.MemoryTaxonomy.Category;
import tech.elonext.ai.storage.Schema;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Homologação 2026-12-21: the owner's name was stored as a preference and preferences as episodes. The taxonomy is
 * measured on a development set (rules tuned there) and on a verification set written before the rules ran. That set
 * was run once (0.860) and seen before the dev-driven fixes, so it is no longer independent (TEST_REPORT).
 */
class MemoryTaxonomyTest {
    static Category of(String said) {
        FactExtractor.Extraction e = new FactExtractor().extract(said);
        assertNotNull(e.fact, "recusado: " + said);
        return e.fact.category;
    }

    static double accuracy(String file, List<String> errors) throws Exception {
        int ok = 0, n = 0;
        for (String[] row : Bench.tsv(file)) {
            Category want = Category.valueOf(row[0]), got = of(row[1]);
            n++;
            if (want == got) ok++; else errors.add(row[1] + " → " + got + " (esperado " + want + ")");
        }
        return (double) ok / n;
    }

    @Test void developmentSetIsClassifiedCorrectly() throws Exception {
        List<String> errors = new ArrayList<>();
        double acc = accuracy("memory-taxonomy-dev.tsv", errors);
        assertEquals(1.0, acc, String.join("\n", errors));
    }

    /** Regression floor ≥ 0.90 on the consumed verification set (first run 0.860; not an independent measure). */
    @Test void holdoutSetMeetsTheDeclaredGoal() throws Exception {
        List<String> errors = new ArrayList<>();
        double acc = accuracy("memory-taxonomy-holdout.tsv", errors);
        Bench.report("memory-taxonomy-holdout", String.format(Locale.ROOT, "acurácia %.3f (%d erros)%n%s", acc, errors.size(), String.join("\n", errors)));
        assertTrue(acc >= 0.90, String.format(Locale.ROOT, "%.3f%n%s", acc, String.join("\n", errors)));
    }

    // ---- the phone cases, end to end ----

    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 0, 30, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    Intelligence ai;
    JdbcDb db;

    @BeforeEach void setUp() {
        db = JdbcDb.memory();
        ai = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(new FakeLlm());
    }

    Response ask(String t) { clock.addAndGet(1000); return ai.handle(Request.text(t), null); }

    /**
     * Reconstruction of the five memories of the phone session: the exact sentences were not sent, so these follow
     * the reported failure (name as preference, preferences as episodes); the owner's literal ones replace them when sent.
     */
    @Test void theFivePhoneMemoriesGetTheRightCategory() {
        ask("lembre que meu nome é Jinho Dorval");
        ask("lembre que gosto de café sem açúcar");
        ask("lembre que adoro música gospel");
        ask("lembre que não gosto de barulho");
        ask("lembre que eu moro em Salvador");
        Map<Category, Integer> counts = ai.memory.categoryCounts();
        assertEquals(Integer.valueOf(1), counts.get(Category.IDENTITY), counts.toString());
        assertEquals(Integer.valueOf(3), counts.get(Category.PREFERENCE), counts.toString());
        assertEquals(Integer.valueOf(1), counts.get(Category.FACT), counts.toString());
        for (Memory m : ai.memory.list(null, 10)) {
            assertEquals(MemoryTaxonomy.layerOf(m.category), m.layer, m.toString());
            assertEquals(2.0 / 3, m.confidence, 1e-9, "uma afirmação do dono: regra de sucessão 2/3");
        }
        assertTrue(ask("lembre que gosto de café sem açúcar").text.length() > 0);
        assertEquals(0.75, ai.memory.listCategory(Category.PREFERENCE, 5).stream().filter(m -> m.text.contains("café")).findFirst().get().confidence, 1e-9, "confirmação sobe para 3/4");
    }

    @Test void oldRowsAreReclassifiedWithoutLosingAnything() {
        // A 0.3.0 database: name stored as PREFERENCE, a preference stored as EPISODIC, no category column filled.
        db.update("INSERT INTO memories(layer, entity, attribute, value, context, source, created, updated, confidence, importance, version, sensitivity, confirmed, key) VALUES (?,?,?,?,?,?,?,?,?,?,1,0,0,?)",
            Layer.PREFERENCE.ordinal(), "usuário", "nome", "Jinho Dorval", "Meu nome é Jinho Dorval.", "usuário", 1L, 1L, 0.95, 0.5, "usuario|nome");
        db.update("INSERT INTO memories(layer, entity, attribute, value, context, source, created, updated, confidence, importance, version, sensitivity, confirmed, key) VALUES (?,?,?,?,?,?,?,?,?,?,1,0,0,NULL)",
            Layer.EPISODIC.ordinal(), null, null, "adoro música gospel", "Adoro música gospel.", "usuário", 1L, 1L, 0.8, 0.5);
        long before = ai.memory.size();
        int changed = ai.memory.reclassify();
        assertEquals(2, changed);
        assertEquals(before, ai.memory.size(), "nenhuma memória apagada");
        assertEquals(0, ai.memory.reclassify(), "idempotente");
        Memory name = ai.memory.lookup("usuário", "nome");
        assertEquals(Category.IDENTITY, name.category);
        assertEquals(Layer.SEMANTIC, name.layer);
        assertEquals("Jinho Dorval", name.value);
        assertTrue(ai.memory.history(name.id).toString().contains("reclassificada: PREFERENCE → IDENTITY/SEMANTIC"), ai.memory.history(name.id).toString());
        Memory gospel = ai.memory.listCategory(Category.PREFERENCE, 5).get(0);
        assertEquals(Layer.PREFERENCE, gospel.layer);
        assertEquals("Adoro música gospel.", gospel.text, "texto original preservado, acentos incluídos");
        // The owner's correction is kept and recorded.
        assertTrue(ai.memory.setCategory(gospel.id, Category.FACT));
        assertEquals(0, ai.memory.reclassify(), "categoria escolhida pelo dono não é sobrescrita");
        assertEquals(Category.FACT, ai.memory.get(gospel.id).category);
        assertTrue(ai.memory.history(gospel.id).toString().contains("corrigida pelo proprietário"));
        assertTrue(Schema.latest() >= 6);
        // Editing keeps the old wording in the history and counts as a correction.
        assertTrue(ai.memory.edit(gospel.id, "Adoro música gospel e louvor."));
        assertEquals("Adoro música gospel e louvor.", ai.memory.get(gospel.id).text);
        assertTrue(ai.memory.history(gospel.id).toString().contains("Adoro música gospel."));
        assertEquals(2, ai.memory.corrections(), "categoria corrigida + edição");
        assertFalse(ai.memory.edit(gospel.id, "  "), "texto vazio não substitui");
    }
}
