package tech.elonext.ai;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.rag.CrossEncoder;
import tech.elonext.ai.rag.Reranker;
import tech.elonext.ai.storage.Schema;
import java.nio.charset.StandardCharsets;
import tech.elonext.ai.rag.SentencePieceTokenizer;
import java.io.File;
import java.io.StringReader;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RerankerTest {
    private static SentencePieceTokenizer tiny() {
        List<String> p = Arrays.asList("<s>", "<pad>", "</s>", "<unk>", "▁", "▁ca", "sa", "▁casa", "c", "a", "s", "▁o", "o", "▁casas");
        float[] s = {0, 0, 0, 0, -3, -4, -4, -2, -6, -5, -5, -3, -5, -2.5f};
        return SentencePieceTokenizer.of(p, s);
    }

    @Test
    void viterbiPicksMostProbableSegmentation() {
        SentencePieceTokenizer t = tiny();
        assertEquals(Arrays.asList("▁casa"), t.pieces("casa"));         // -2 beats ▁ca+sa (-8)
        assertEquals(Arrays.asList("▁o", "▁casas"), t.pieces("  o   casas "));
        assertEquals(Arrays.asList("▁casa", "<unk>"), t.pieces("casaxyz")); // unknown run fused into one <unk>
    }

    @Test
    void readsTokenizerJsonAndBuildsPairTemplate() throws Exception {
        String json = "{\"version\":\"1.0\",\"normalizer\":{\"type\":\"Precompiled\",\"precompiled_charsmap\":\"AB\\\"C\"},"
            + "\"model\":{\"type\":\"Unigram\",\"unk_id\":3,\"vocab\":[[\"<s>\",0.0],[\"<pad>\",0.0],[\"</s>\",0.0],[\"<unk>\",0.0],"
            + "[\"\\u2581qual\",-2.5],[\"\\u2581casa\",-3e0],[\"?\",-4.1]]}}";
        SentencePieceTokenizer t = SentencePieceTokenizer.read(new StringReader(json));
        assertEquals(7, t.size());
        assertArrayEquals(new int[] {0, 4, 6, 2, 2, 5, 2}, t.pair("qual?", "casa", 64));
    }

    @Test
    void crossEncoderPadsBatchAndClosesTheNetwork() throws Exception {
        boolean[] closed = {false};
        CrossEncoder ce = new CrossEncoder("t", tiny(), () -> new CrossEncoder.PairModel() {
            @Override public float[] logits(long[] ids, long[] mask, int rows, int cols) {
                float[] out = new float[rows];
                for (int r = 0; r < rows; r++) { long n = 0; for (int c = 0; c < cols; c++) n += mask[r * cols + c]; out[r] = n; }
                assertEquals(SentencePieceTokenizer.PAD, ids[cols - 1]); // shorter row padded
                return out;
            }
            @Override public void close() { closed[0] = true; }
        }, 5.0);
        float[] s = ce.score("casa", Arrays.asList("o", "o casas casa"));
        assertEquals(1f, s[0]); // margins: logit − calibrated threshold
        assertEquals(3f, s[1]);
        assertTrue(closed[0], "rede deve ser fechada após cada consulta");
    }

    /** Real XLM-R vocabulary (-Delx.rerank=<dir with tokenizer.json>): ids must equal the reference library's. */
    @Test
    void matchesReferenceTokenizer() throws Exception {
        String dir = System.getProperty("elx.rerank", "");
        Assumptions.assumeTrue(!dir.isEmpty() && new File(dir, "tokenizer.json").isFile(), "sem -Delx.rerank");
        long t0 = System.nanoTime();
        SentencePieceTokenizer t = SentencePieceTokenizer.load(new File(dir, "tokenizer.json"));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        int ok = 0, n = 0;
        StringBuilder log = new StringBuilder();
        for (String[] row : Bench.tsv("rerank-tokens.tsv")) {
            n++;
            int[] want = Arrays.stream(row[1].split(" ")).mapToInt(Integer::parseInt).toArray();
            int[] got = t.encode(row[0]);
            if (Arrays.equals(want, got)) ok++;
            else log.append("  diverge: ").append(row[0]).append("\n    ref ").append(row[1]).append("\n    nós ").append(Arrays.toString(got)).append('\n');
        }
        Bench.report("rerank-tokenizer.txt", String.format(Locale.ROOT, "Tokenizador XLM-R: %d/%d textos idênticos à referência; vocabulário %d peças lido em %d ms\n%s", ok, n, t.size(), ms, log));
        assertTrue(ok >= n - 1, "tokenização divergente em mais de um texto");
    }

    private static KnowledgeBase library() throws Exception {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, System::currentTimeMillis);
        kb.importDocument("Lavadora.md", "# Lavadora\n\nPara limpar o filtro da lavadora, gire a tampa inferior.\n".getBytes(StandardCharsets.UTF_8), "t", "casa", null);
        kb.importDocument("Ar.md", "# Ar\n\nO filtro do ar-condicionado é lavado a cada quinze dias.\n".getBytes(StandardCharsets.UTF_8), "t", "casa", null);
        kb.importDocument("Viagem.md", "# Viagem\n\nO filtro solar deve ir na bagagem de mão.\n".getBytes(StandardCharsets.UTF_8), "t", "viagem", null);
        return kb;
    }

    /** Fake reranker: margin +2 for passages containing the marker word, −2 otherwise. */
    private static Reranker marker(String word) {
        return new Reranker() {
            @Override public String modelId() { return "fake"; }
            @Override public float[] score(String q, List<String> p) {
                float[] s = new float[p.size()];
                for (int i = 0; i < s.length; i++) s[i] = p.get(i).contains(word) ? 2f : -2f;
                return s;
            }
        };
    }

    @Test
    void rerankerReordersAndAbstains() throws Exception {
        KnowledgeBase kb = library();
        kb.setReranker(marker("quinze"));
        List<KnowledgeBase.Evidence> ev = kb.search("filtro da lavadora", 5);
        assertEquals(1, ev.size(), "só o trecho aprovado pelo reranker fica");
        assertTrue(ev.get(0).text.contains("quinze"));
        assertTrue(ev.get(0).via.endsWith("+reranker"));
        kb.setReranker(marker("inexistente"));
        assertTrue(kb.search("filtro da lavadora", 5).isEmpty(), "nenhum aprovado: abstenção");
    }

    @Test
    void failingRerankerFallsBackToFusionOrder() throws Exception {
        KnowledgeBase kb = library();
        kb.setReranker(new Reranker() {
            @Override public String modelId() { return "quebrado"; }
            @Override public float[] score(String q, List<String> p) throws Exception { throw new java.io.IOException("sem memória"); }
        });
        List<KnowledgeBase.Evidence> ev = kb.search("filtro da lavadora", 5);
        assertFalse(ev.isEmpty());
        assertTrue(ev.get(0).text.contains("lavadora"));
        assertTrue(kb.lastSearch.contains("indisponível"), kb.lastSearch);
    }

    @Test
    void metadataFilterRestrictsTopic() throws Exception {
        KnowledgeBase kb = library();
        List<KnowledgeBase.Evidence> all = kb.search("filtro", 5);
        assertTrue(all.size() >= 2);
        List<KnowledgeBase.Evidence> trip = kb.search("filtro", 5, new KnowledgeBase.Filter().topic("viagem"));
        assertEquals(1, trip.size());
        assertTrue(trip.get(0).text.contains("solar"));
        assertTrue(kb.search("filtro", 5, new KnowledgeBase.Filter().title("ar")).stream().allMatch(e -> e.title.equals("Ar")));
    }

    @Test
    void parentWindowWidensTheChildChunk() throws Exception {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, System::currentTimeMillis);
        StringBuilder md = new StringBuilder("# Manual\n\n");
        for (int i = 1; i <= 12; i++) md.append("Parágrafo ").append(i).append(": instrução de número ").append(i).append(" sobre o aparelho, com detalhes suficientes para ocupar espaço no trecho.\n\n");
        md.append("O código secreto do cofre é girar três vezes à direita.\n\n");
        for (int i = 13; i <= 24; i++) md.append("Parágrafo ").append(i).append(": instrução de número ").append(i).append(" sobre o aparelho, com detalhes suficientes para ocupar espaço no trecho.\n\n");
        KnowledgeBase.Imported im = kb.importDocument("Manual.md", md.toString().getBytes(StandardCharsets.UTF_8), "t", null, null);
        assertTrue(im.chunks >= 3, "documento deve gerar vários trechos filhos: " + im.chunks);
        KnowledgeBase.Evidence hit = kb.search("código secreto do cofre", 1).get(0);
        String parent = kb.parent(hit, 2000);
        assertTrue(parent.contains("O código secreto do cofre é girar três vezes à direita."));
        assertTrue(parent.length() > hit.text.length() && parent.length() <= 2000, "janela pai maior que o filho e dentro do limite");
        assertEquals(parent.indexOf("Parágrafo 12:"), parent.lastIndexOf("Parágrafo 12:"), "sobreposição entre vizinhos removida");
    }
}
