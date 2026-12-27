package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.rag.Embedder;
import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Semantic + hybrid search over the packs: BM25 candidates (with the query plan's alternatives and, only when the strict
 * search finds little, single-term candidates), re-scored by embedding similarity of the candidates only, fused by RRF.
 * A deterministic fake embedder stands in for EmbeddingGemma: words of the same concept share a dimension, any other
 * word gets its own hashed dimension, so unrelated passages stay far apart.
 */
class HybridPackSearchTest {
    /** Concept lexicon of the fake embedder (folded words). */
    static final String[][] CONCEPTS = {
        {"enxaqueca", "cefaleia", "dor", "cabeca", "migranea"},
        {"tratamento", "tratar", "analgesicos", "analgesico", "aliviar", "alivia", "remedio"},
        {"agua", "esgoto", "saneamento", "potavel", "impurezas"},
        {"rio", "nasce", "foz", "nascente"},
    };

    static final class FakeEmbedder implements Embedder {
        final AtomicInteger documents = new AtomicInteger(), queries = new AtomicInteger();
        final long sleepMs;
        FakeEmbedder(long sleepMs) { this.sleepMs = sleepMs; }
        @Override public String modelId() { return "fake-conceitos-" + sleepMs; }
        @Override public int dimension() { return 64; }
        @Override public float[] embedQuery(String text) { queries.incrementAndGet(); return vec(text); }
        @Override public float[] embedDocument(String text) throws Exception {
            documents.incrementAndGet();
            if (sleepMs > 0) Thread.sleep(sleepMs);
            return vec(text);
        }
        static float[] vec(String text) {
            float[] v = new float[64];
            for (String w : Text.words(text)) {
                if (w.length() < 3) continue;
                int dim = -1;
                for (int c = 0; c < CONCEPTS.length && dim < 0; c++) if (Arrays.asList(CONCEPTS[c]).contains(w)) dim = c;
                if (dim >= 0) v[dim] += 1f; else v[8 + Math.floorMod(w.hashCode(), 56)] += 0.35f;
            }
            double n = 0;
            for (float x : v) n += x * x;
            n = Math.sqrt(n);
            if (n > 0) for (int i = 0; i < v.length; i++) v[i] = (float) (v[i] / n);
            return v;
        }
    }

    static String article(long id, String title, String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("url", "https://exemplo.invalid/" + id); m.put("title", title); m.put("text", text);
        return tech.elonext.ai.util.Json.write(m);
    }

    static KnowledgePacks pack() throws Exception {
        File src = File.createTempFile("enc", ".bin");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(src), StandardCharsets.UTF_8)) {
            w.write(article(1, "Cefaleia", "A cefaleia é o nome médico da dor de cabeça, uma das queixas mais comuns nos consultórios.\n\n"
                + "Tratamento\n\nO tratamento da cefaleia usa analgésicos simples e repouso; a dor de cabeça costuma aliviar em poucas horas.") + "\n");
            w.write(article(2, "Tratamento de água", "O tratamento de água remove impurezas da água bruta antes do consumo. O esgoto passa por saneamento "
                + "em estações próprias e a água potável chega às casas pela rede de distribuição.") + "\n");
            w.write(article(3, "Rio São Francisco", "O rio São Francisco nasce na serra da Canastra, em Minas Gerais, e tem a sua foz entre Alagoas e Sergipe, "
                + "depois de atravessar o sertão nordestino.") + "\n");
        }
        File out = File.createTempFile("enc", ".db");
        out.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("id", "enc#1"); meta.put("title", "Enciclopédia de teste"); meta.put("source", "fixture"); meta.put("license", "CC BY-SA 4.0");
        meta.put("snapshot", "2023-11-01"); meta.put("language", "pt");
        assertTrue(PackBuilder.build(db, Collections.singletonList(src), meta, null, () -> false));
        KnowledgePacks packs = new KnowledgePacks();
        packs.add(db);
        return packs;
    }

    static List<String> titles(List<KnowledgeBase.Evidence> ev) { List<String> t = new ArrayList<>(); for (KnowledgeBase.Evidence e : ev) t.add(e.title); return t; }

    @Test
    void synonymWithoutSharedWordsIsFoundOnlyByTheSemanticRoute() throws Exception {
        KnowledgePacks packs = pack();
        // "enxaqueca" is in no passage and the query plan has no synonym for it: lexical search finds nothing.
        assertTrue(packs.search("tratamento da enxaqueca", 3).isEmpty(), "sem embedder: comportamento atual (nada)");
        FakeEmbedder e = new FakeEmbedder(0);
        packs.setEmbedder(e);
        List<KnowledgeBase.Evidence> ev = packs.search("tratamento da enxaqueca", 3);
        assertFalse(ev.isEmpty(), packs.lastSearch);
        assertEquals("Cefaleia", ev.get(0).title, packs.lastSearch);
        assertFalse(titles(ev).contains("Tratamento de água"), "candidato só lexical e semanticamente distante não passa: " + titles(ev));
        assertTrue(ev.get(0).via.contains("semântica"), ev.get(0).via);
        assertTrue(packs.lastSearch.contains("semântica"), packs.lastSearch);
        assertTrue(e.documents.get() <= 24, "só os candidatos são embutidos, nunca o pacote inteiro");
    }

    @Test
    void neverInventsWhenNothingIsSemanticallyClose() throws Exception {
        KnowledgePacks packs = pack();
        packs.setEmbedder(new FakeEmbedder(0));
        // Shares "tratamento" with two passages, but neither is about it: nothing, so the answer is "não sei".
        assertTrue(packs.search("tratamento do câncer de pele", 3).isEmpty(), packs.lastSearch);
        assertTrue(packs.search("qual é a capital da Austrália?", 3).isEmpty(), packs.lastSearch);
    }

    @Test
    void lexicalHitsStayAndEmbedderFailureFallsBackToLexical() throws Exception {
        KnowledgePacks packs = pack();
        List<String> before = titles(packs.search("onde nasce o rio São Francisco?", 3));
        assertEquals("Rio São Francisco", before.get(0));
        packs.setEmbedder(new FakeEmbedder(0));
        assertEquals("Rio São Francisco", titles(packs.search("onde nasce o rio São Francisco?", 3)).get(0));
        packs.setEmbedder(new Embedder() {
            @Override public String modelId() { return "quebrado"; }
            @Override public int dimension() { return 8; }
            @Override public float[] embedQuery(String text) throws Exception { throw new IOException("modelo não carregou"); }
            @Override public float[] embedDocument(String text) throws Exception { throw new IOException("modelo não carregou"); }
        });
        assertEquals(before, titles(packs.search("onde nasce o rio São Francisco?", 3)), "embedder com falha: resultado lexical igual");
        assertTrue(packs.search("tratamento da enxaqueca", 3).isEmpty());
        assertTrue(packs.lastSearch.contains("semântica indisponível"), packs.lastSearch);
        packs.setEmbedder(null);
        assertEquals(before, titles(packs.search("onde nasce o rio São Francisco?", 3)));
    }

    @Test
    void semanticStageRespectsItsTimeBudgetAndCachesPassages() throws Exception {
        KnowledgePacks packs = pack();
        FakeEmbedder slow = new FakeEmbedder(40);
        packs.setEmbedder(slow, 60);
        packs.search("tratamento da enxaqueca", 3);
        assertTrue(slow.documents.get() <= 2, "orçamento de 60 ms com 40 ms por trecho: no máximo 2 trechos, foram " + slow.documents.get());
        FakeEmbedder fast = new FakeEmbedder(0);
        packs.setEmbedder(fast, 2000);
        packs.search("tratamento da enxaqueca", 3);
        int first = fast.documents.get();
        assertTrue(first > 0);
        packs.search("tratamento da enxaqueca", 3);
        assertEquals(first, fast.documents.get(), "trechos já embutidos vêm do cache");
    }
}
