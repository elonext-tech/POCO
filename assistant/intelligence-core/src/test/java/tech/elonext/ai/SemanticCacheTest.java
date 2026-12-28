package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.SemanticCache;
import tech.elonext.ai.rag.Embedder;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SemanticCacheTest {
    /** Embedder de teste: vetores fixos por frase (unitários), o resto ortogonal. */
    static final class FakeEmbedder implements Embedder {
        final Map<String, float[]> v = new HashMap<>();
        int calls;
        FakeEmbedder put(String s, float... x) { v.put(s, x); return this; }
        public String modelId() { return "fake"; }
        public int dimension() { return 3; }
        public float[] embedQuery(String t) { calls++; float[] x = v.get(t); return x != null ? x : new float[]{0, 0, 1}; }
        public float[] embedDocument(String t) { return embedQuery(t); }
    }

    final AtomicLong now = new AtomicLong(1_000);
    SemanticCache cache() { return new SemanticCache(3, 60_000, 0.92, now::get); }

    @Test void exactCanonicalHitNeedsNoEmbedder() {
        SemanticCache c = cache();
        c.put(c.probe("qual é a capital da frança", "m1", null), "Paris.");
        SemanticCache.Probe p = c.probe("me diga qual a capital da frança", "m1", null);
        assertNotNull(p.hit);
        assertEquals("Paris.", p.hit.answer);
        assertTrue(p.hit.exact);
        assertNull(c.probe("qual é a capital da frança", "m2", null).hit, "outro modelo ou outras fontes: outra resposta");
    }

    @Test void interrogativesAndNumbersAreNeverDropped() {
        assertNotEquals(SemanticCache.canonical("quando nasceu pelé"), SemanticCache.canonical("onde nasceu pelé"));
        SemanticCache c = cache();
        FakeEmbedder e = new FakeEmbedder().put("quanto é 15 por cento de 200", 1, 0, 0).put("quanto é 15 por cento de 300", 1, 0, 0);
        c.put(c.probe("quanto é 15 por cento de 200", "m", e), "30");
        assertNull(c.probe("quanto é 15 por cento de 300", "m", e).hit, "números diferentes nunca reaproveitam, mesmo com cosseno 1");
    }

    @Test void semanticHitAboveThresholdOnly() {
        FakeEmbedder e = new FakeEmbedder()
            .put("quem escreveu dom casmurro", 1, 0, 0)
            .put("quem é o autor de dom casmurro", 0.96f, 0.28f, 0)
            .put("quem escreveu memórias póstumas", 0.6f, 0.8f, 0);
        SemanticCache c = cache();
        c.put(c.probe("quem escreveu dom casmurro", "m", e), "Machado de Assis.");
        SemanticCache.Probe p = c.probe("quem é o autor de dom casmurro", "m", e);
        assertNotNull(p.hit);
        assertFalse(p.hit.exact);
        assertEquals(0.96, p.hit.similarity, 1e-3);
        assertNull(c.probe("quem escreveu memórias póstumas", "m", e).hit);
    }

    @Test void expiresAndEvictsLeastRecentlyUsed() {
        SemanticCache c = cache();
        c.put(c.probe("o que é dna", "m", null), "a");
        c.put(c.probe("o que é rna", "m", null), "b");
        c.put(c.probe("o que é atp", "m", null), "c");
        assertNotNull(c.probe("o que é dna", "m", null).hit); // dna fica como o mais recente
        c.put(c.probe("o que é gene", "m", null), "d");     // capacidade 3: sai o rna
        assertNull(c.probe("o que é rna", "m", null).hit);
        assertEquals(3, c.size());
        now.addAndGet(60_001);
        assertNull(c.probe("o que é dna", "m", null).hit, "vencido");
    }

    @Test void onlySelfContainedTimelessQuestions() {
        assertTrue(SemanticCache.eligible("qual é a capital da frança"));
        assertTrue(SemanticCache.eligible("me diga qual a capital da frança"), "pedido educado de pergunta");
        assertTrue(SemanticCache.eligible("você sabe quem pintou a mona lisa"));
        assertFalse(SemanticCache.eligible("qual a previsão do tempo hoje"));
        assertFalse(SemanticCache.eligible("quanto está o dólar agora"));
        assertFalse(SemanticCache.eligible("e da alemanha"), "elipse depende da conversa");
        assertFalse(SemanticCache.eligible("quem é ele"));
        assertFalse(SemanticCache.eligible("qual o meu aniversário"), "pessoal");
        assertFalse(SemanticCache.eligible("abra o spotify"), "não é pergunta");
    }

    @Test void putWithoutAProbeOfThisCacheIsIgnoredAndClearEmpties() {
        SemanticCache c = cache();
        c.put(c.probe("qual é a capital da frança", "m", null), "Paris.");
        c.clear();
        assertEquals(0, c.size());
    }
}
