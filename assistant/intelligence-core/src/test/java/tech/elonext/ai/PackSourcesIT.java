package tech.elonext.ai;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.packs.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * -Delx.packsrc=<dir> with the real source files of the shipped catalog (legislacao.jsonl.gz, wikisource/train-00000-of-00001.parquet):
 * checks the SHA-256 pinned in the catalog, builds each pack on the host exactly as the phone does (same catalog entry,
 * column map and builder) and reports size, build time and real searches. Host numbers, not device numbers.
 */
class PackSourcesIT {
    /**
     * Wikisource pt: verified (revision, SHA-256, size, format) but held out of the shipped catalog because its lexical
     * results for questions are noisy (report below); kept here so the numbers stay reproducible.
     */
    static final String WIKISOURCE_CANDIDATE = "{\"schema\": 1, \"packs\": [{\"id\": \"wikisource-pt-20231201\", \"title\": \"Wikisource em português\", \"language\": \"pt\", \"areas\": [\"Literatura\", \"História\", \"Cultura\", \"Direito (textos históricos)\"], \"source\": \"wikimedia/wikisource@f31a033f5f3d2107b3e864e578710df104a00baa (20231201.pt)\", \"license\": \"CC BY-SA 3.0 / GFDL (obras em domínio público ou sob licença livre)\", \"licenseUrl\": \"https://huggingface.co/datasets/wikimedia/wikisource\", \"attribution\": \"Textos do Wikisource em português (colaboradores do Wikisource), instantâneo de 01/12/2023, distribuído pela Wikimedia Foundation sob CC BY-SA 3.0 e GFDL; as obras são de domínio público ou sob licença livre. Cada trecho citado leva o título da obra.\", \"snapshot\": \"2023-12-01\", \"estimatedBytes\": 0, \"notes\": \"\", \"match\": \"all\", \"columns\": {\"id\": \"id\", \"url\": \"{url}\", \"title\": \"{title}\", \"text\": \"{text}\", \"tags\": true}, \"sources\": [{\"url\": \"https://huggingface.co/datasets/wikimedia/wikisource/resolve/f31a033f5f3d2107b3e864e578710df104a00baa/20231201.pt/train-00000-of-00001.parquet\", \"sha256\": \"35a811769d65bccd90e79668d3fc3d06b97972ae4ecfa4f711e3ba6e04379b12\", \"sizeBytes\": 62791422}]}]}";

    static KnowledgePackSpec entry(String id) throws Exception {
        String json = new String(Files.readAllBytes(java.nio.file.Paths.get("src/test/resources/catalogo-0.20/knowledge-packs.json")), StandardCharsets.UTF_8);
        for (KnowledgePackSpec s : KnowledgePackSpec.parse(json)) if (s.id.equals(id)) return s;
        for (KnowledgePackSpec s : KnowledgePackSpec.parse(WIKISOURCE_CANDIDATE)) if (s.id.equals(id)) return s;
        throw new AssertionError("catálogo sem " + id);
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream in = new java.io.FileInputStream(f)) { byte[] b = new byte[1 << 16]; for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n); }
        StringBuilder h = new StringBuilder();
        for (byte x : md.digest()) h.append(String.format("%02x", x));
        return h.toString();
    }

    /** Builds the catalog pack from the local file; returns the report line and leaves the pack open in packs. */
    static String build(String id, File src, KnowledgePacks packs, File out, List<JdbcDb> opened) throws Exception {
        KnowledgePackSpec s = entry(id);
        assertEquals(s.sources.get(0).sizeBytes, src.length(), "tamanho fixado no catálogo");
        assertEquals(s.sources.get(0).sha256, sha256(src), "SHA-256 fixado no catálogo");
        out.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
        opened.add(db);
        db.exec("PRAGMA journal_mode=WAL");
        db.exec("PRAGMA synchronous=NORMAL");
        long t0 = System.nanoTime();
        assertTrue(PackBuilder.build(db, Collections.singletonList(src), s.meta(1), null, () -> false));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        db.exec("PRAGMA wal_checkpoint(TRUNCATE)");
        KnowledgePacks.Pack p = packs.add(db);
        return String.format(Locale.ROOT, "%s: fonte %.1f MB → pacote %.1f MB, %d documentos, %d trechos, construção %.1f s no host",
            id, src.length() / 1e6, out.length() / 1e6, p.articles, p.chunks, ms / 1000.0);
    }

    static String probe(KnowledgePacks packs, String q) {
        long t0 = System.nanoTime();
        List<KnowledgeBase.Evidence> ev = packs.search(q, 3);
        double ms = (System.nanoTime() - t0) / 1e6;
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "  \"%s\" (%.0f ms): ", q, ms));
        if (ev.isEmpty()) b.append("nada (não sei)");
        for (KnowledgeBase.Evidence e : ev) b.append("\n    - ").append(e.title).append(" | ").append(e.text.substring(0, Math.min(140, e.text.length())).replace('\n', ' '));
        return b.toString();
    }

    @Test
    void realSourcesOfTheCatalogBuildAndAnswer() throws Exception {
        File dir = new File(System.getProperty("elx.packsrc", ""));
        File law = new File(dir, "legislacao.jsonl.gz"), ws = new File(dir, "wikisource/train-00000-of-00001.parquet");
        Assumptions.assumeTrue(law.isFile() || ws.isFile(), "sem -Delx.packsrc");
        StringBuilder rep = new StringBuilder();
        if (law.isFile()) {
            KnowledgePacks packs = new KnowledgePacks();
            File out = new File(dir, "pack-leis-test.db");
            List<JdbcDb> opened = new ArrayList<>();
            rep.append(build("legislacao-federal-br-2026-11", law, packs, out, opened)).append('\n');
            JdbcDb db = opened.get(0);
            assertEquals(0, db.count("SELECT COUNT(*) FROM articles WHERE title = 'Decreto-Lei nº 3.199, de 14 de abril de 1941'"), "marcado pela fonte como não vigente (\"NotInForce\"): fica de fora");
            assertEquals(1, db.count("SELECT COUNT(*) FROM articles WHERE title = 'Decreto-Lei nº 9.332, de 10 de junho de 1946'"), "sem situação informada: entra");
            for (String q : new String[] {"prazo de arrependimento do consumidor em compra fora do estabelecimento", "o que é consumidor", "Lei nº 8.078, de 11 de setembro de 1990",
                    "duração das férias do empregado", "qual é a capital da Austrália",
                    "qual o prazo para desistir de uma compra pela internet?",   // HOMOLOGACAO 12.9, word for word
                    // questions outside the pack: what a law pack answers for them (pollution check, no assertion)
                    "como funciona a fotossíntese", "sintomas da dengue", "fórmula da velocidade de escape", "quem descobriu o Brasil"})
                rep.append(probe(packs, q)).append('\n');
            // With the real embedder (EmbeddingGemma 300M q8 on the host engine), when present: the same questions plus
            // paraphrases without the law's words, through the hybrid search. Cosines and timings are host numbers.
            String eng = System.getProperty("elx.engine", "");
            File emb = new File(System.getProperty("elx.models", ""), "embgemma-300m-q8.gguf");
            if (new File(eng).canExecute() && emb.isFile()) {
                try (tech.elonext.ai.engine.NativeEmbedder e = tech.elonext.ai.engine.NativeEmbedder.start("embeddinggemma-300m-q8", "embeddinggemma", eng, emb.getPath(), 4, 60_000)) {
                    // The host embeds one text in 0.4 to 3.5 s (4 shared cores), far slower than the phone's budget allows,
                    // so the budget is raised here to see what the gates decide; the latency printed is the host's, not the phone's.
                    packs.setEmbedder(e, Long.getLong("elx.semantic.budget", 40_000L));
                    rep.append("Com EmbeddingGemma (busca híbrida, orçamento ampliado no host):\n");
                    for (String q : new String[] {"prazo de arrependimento do consumidor em compra fora do estabelecimento",
                            "posso devolver em quantos dias um produto comprado pela internet", "fórmula da velocidade de escape", "quem descobriu o Brasil"})
                        rep.append(probe(packs, q)).append("\n    [").append(packs.lastSearch).append("]\n");
                    packs.setEmbedder(null);
                }
            }
            List<KnowledgeBase.Evidence> cdc = packs.search("o consumidor pode desistir do contrato no prazo de 7 dias", 3);
            assertFalse(cdc.isEmpty());
            boolean art49 = false;
            for (KnowledgeBase.Evidence e : cdc) art49 |= e.title.startsWith("Lei nº 8.078") && e.text.contains("desistir do contrato");
            assertTrue(art49, rep.toString());
            db.close();
            if (!Boolean.getBoolean("elx.wiki.keep")) out.delete();
        }
        if (ws.isFile()) {
            KnowledgePacks packs = new KnowledgePacks();
            File out = new File(dir, "pack-wikisource-test.db");
            List<JdbcDb> opened = new ArrayList<>();
            rep.append(build("wikisource-pt-20231201", ws, packs, out, opened)).append('\n');
            for (String q : new String[] {"Os Lusíadas", "as armas e os barões assinalados", "Carta de Pero Vaz de Caminha", "Lei Áurea", "fórmula da velocidade de escape"})
                rep.append(probe(packs, q)).append('\n');
            assertFalse(packs.search("as armas e os barões assinalados", 3).isEmpty(), rep.toString());
            opened.get(0).close();
            if (!Boolean.getBoolean("elx.wiki.keep")) out.delete();
        }
        Bench.report("knowledge-pack-sources.txt", rep.toString());
    }
}
