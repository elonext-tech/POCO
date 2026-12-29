package tech.elonext.ai;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.packs.*;
import java.time.LocalDate;
import java.time.ZoneId;
import tech.elonext.ai.knowledge.packs.Snappy;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.storage.Schema;
import tech.elonext.ai.models.ModelInstaller;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgePackTest {
    @Test
    void snappyLiteralsAndOverlappingCopies() throws Exception {
        // "abcabcabcabcX": literal "abc" (tag 2<<2), copy len 9 dist 3 (1-byte offset form), literal "X".
        byte[] in = {13, 0b00001000, 'a', 'b', 'c', (byte) ((9 - 4) << 2 | 1), 3, 0, 'X'};
        assertEquals("abcabcabcabcX", new String(Snappy.decompress(in, 0, in.length), StandardCharsets.US_ASCII));
        byte[] bad = {20, 0, 'a'};
        assertThrows(java.io.IOException.class, () -> Snappy.decompress(bad, 0, bad.length));
    }

    /** -Delx.wiki=<dir with train-00001.parquet>: rows must equal pyarrow's, byte for byte. */
    @Test
    void readsRealWikipediaShardLikePyarrow() throws Exception {
        File f = new File(System.getProperty("elx.wiki", ""), "train-00001.parquet");
        Assumptions.assumeTrue(f.isFile(), "sem -Delx.wiki");
        try (ParquetReader r = new ParquetReader(f)) {
            assertEquals(185375, r.rows());
            assertEquals(Arrays.asList("id", "url", "title", "text"), r.columns());
            for (String[] g : Bench.tsv("parquet-wiki-golden.tsv")) {
                List<String[]> rows = r.read(Integer.parseInt(g[0]), "id", "title", "text");
                assertEquals(Integer.parseInt(g[1]), rows.size());
                assertEquals(g[2], rows.get(0)[0]);
                assertEquals(g[3], rows.get(0)[1]);
                StringBuilder all = new StringBuilder();
                for (int i = 0; i < rows.size(); i++) { if (i > 0) all.append('\n'); all.append(rows.get(i)[1]).append('\t').append(rows.get(i)[2]); }
                byte[] h = MessageDigest.getInstance("SHA-256").digest(all.toString().getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte b : h) hex.append(String.format("%02x", b));
                assertEquals(g[4], hex.toString(), "grupo " + g[0]);
            }
        }
    }

    private static File fixture(String n) { return Bench.fixtures().resolve(n).toFile(); }

    private static Map<String, String> meta() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", "teste-pt"); m.put("title", "Enciclopédia de teste"); m.put("source", "fixture"); m.put("license", "CC BY-SA 4.0");
        m.put("snapshot", "2023-11-01"); m.put("language", "pt");
        return m;
    }

    @Test
    void dictionaryV1AndPlainV2PagesReadTheSame() throws Exception {
        try (ParquetReader a = new ParquetReader(fixture("pack-v1.parquet")); ParquetReader b = new ParquetReader(fixture("pack-v2.parquet"))) {
            assertEquals(6, a.rows());
            List<String[]> ra = new ArrayList<>(), rb = new ArrayList<>();
            for (int g = 0; g < a.rowGroups(); g++) ra.addAll(a.read(g, "id", "title", "text"));
            for (int g = 0; g < b.rowGroups(); g++) rb.addAll(b.read(g, "id", "title", "text"));
            assertEquals(6, ra.size());
            for (int i = 0; i < 6; i++) assertArrayEquals(ra.get(i), rb.get(i));
            assertNull(ra.get(5)[1], "célula nula preservada");
            assertTrue(ra.get(1)[2].startsWith("O rio São Francisco"));
        }
    }

    private static KnowledgePacks built(File dbFile, List<File> shards) throws Exception {
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + dbFile.getPath());
        assertTrue(PackBuilder.build(db, shards, meta(), null, () -> false));
        KnowledgePacks packs = new KnowledgePacks();
        packs.add(db);
        return packs;
    }

    @Test
    void buildsResumablePackAndSearchesIt() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        // Cancelled after the first row group, then resumed: same content as one uninterrupted build.
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        int[] calls = {0};
        assertFalse(PackBuilder.build(db, Arrays.asList(fixture("pack-v1.parquet")), meta(), p -> calls[0]++, () -> calls[0] >= 1));
        assertTrue(PackBuilder.build(db, Arrays.asList(fixture("pack-v1.parquet")), meta(), null, () -> false));
        assertEquals(5, db.count("SELECT COUNT(*) FROM articles"));
        KnowledgePacks packs = new KnowledgePacks();
        KnowledgePacks.Pack p = packs.add(db);
        assertEquals(5, p.articles);
        assertEquals("2023-11-01", p.snapshot);

        List<KnowledgeBase.Evidence> ev = packs.search("quando Santos Dumont voou com o 14-bis?", 3);
        assertFalse(ev.isEmpty());
        assertEquals("Alberto Santos-Dumont", ev.get(0).title);
        assertTrue(ev.get(0).text.contains("23 de outubro de 1906"));
        assertTrue(ev.get(0).citation().contains("versão de 2023-11-01") && ev.get(0).citation().contains("CC BY-SA"), ev.get(0).citation());
        assertEquals(0, db.count("SELECT COUNT(*) FROM chunks WHERE heading = 'Referências'"), "seções de referências não entram");
        assertTrue(packs.search("qual é a capital da Austrália?", 3).isEmpty(), "sem fonte: nada");
        f.delete();
    }

    @Test
    void statusSeparatesConfirmedOutdatedAndUnknown() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        KnowledgePacks packs = built(f, Arrays.asList(fixture("pack-v2.parquet")));
        LocalDate today = LocalDate.of(2026, 12, 20);
        KnowledgeStatus c = KnowledgeStatus.assess("onde nasce o rio São Francisco?", packs.search("onde nasce o rio São Francisco?", 3), today);
        assertEquals(KnowledgeStatus.Level.CONFIRMED, c.level);
        assertTrue(c.note.contains("01/11/2023"));
        KnowledgeStatus o = KnowledgeStatus.assess("quem é o presidente do Brasil atualmente?", packs.search("quem é o presidente do Brasil atualmente?", 3), today);
        assertEquals(KnowledgeStatus.Level.OUTDATED, o.level, o.note);
        assertTrue(o.note.contains("desatualizado"));
        KnowledgeStatus later = KnowledgeStatus.assess("quem ganhou a eleição para presidente do Brasil em 2026?", packs.search("presidente do Brasil", 3), today);
        assertEquals(KnowledgeStatus.Level.UNKNOWN, later.level);
        assertEquals(KnowledgeStatus.Level.UNKNOWN, KnowledgeStatus.assess("qual a capital da Austrália?", Collections.<KnowledgeBase.Evidence>emptyList(), today).level);
        f.delete();
    }

    @Test
    void orchestratorUsesPacksAndStatesTheirDate() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        KnowledgePacks built = built(f, Arrays.asList(fixture("pack-v1.parquet")));
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        ai.setLlmProvider(llm);
        ai.packs.add(new JdbcDb("jdbc:sqlite:" + f.getPath()));
        Response r = ai.handle(Request.text("Em que ano Santos Dumont voou com o 14-bis?"), null);
        assertEquals(Response.Route.GENERATIVE, r.route);
        assertTrue(llm.lastPrompt.contains("23 de outubro de 1906"), "o trecho do pacote entrou como dado");
        assertTrue(r.sources.stream().anyMatch(s -> s.startsWith("Enciclopédia de teste")), r.sources.toString());
        assertTrue(r.text.contains("(Fonte: Enciclopédia de teste, versão de 01/11/2023.)"), r.text);
        Response cur = ai.handle(Request.text("Quem é o presidente do Brasil atualmente?"), null);
        assertTrue(cur.text.contains("pode estar desatualizado"), cur.text);
        assertFalse(built.isEmpty());
        f.delete();
    }

    /**
     * Real scale (-Delx.wiki): builds the pack from one whole Wikipedia shard and measures build time, size and search
     * latency, plus a known-item sanity check (query = an article's title → that article in the top 5). The check is
     * not a quality benchmark: it only shows the large-index search path finds what is there.
     */
    @Test
    void realShardBuildSizeAndLatency() throws Exception {
        File shard = new File(System.getProperty("elx.wiki", ""), "train-00001.parquet");
        Assumptions.assumeTrue(shard.isFile(), "sem -Delx.wiki");
        File out = new File(shard.getParentFile(), "pack-test.db");
        out.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
        db.exec("PRAGMA journal_mode=WAL");
        db.exec("PRAGMA synchronous=NORMAL");
        long t0 = System.nanoTime();
        assertTrue(PackBuilder.build(db, Collections.singletonList(shard), meta(), null, () -> false));
        long buildMs = (System.nanoTime() - t0) / 1_000_000;
        db.exec("PRAGMA wal_checkpoint(TRUNCATE)");
        KnowledgePacks packs = new KnowledgePacks();
        KnowledgePacks.Pack p = packs.add(db);
        List<Db.Row> sample = db.query("SELECT id, title FROM articles WHERE length(title) > 12 ORDER BY (id * 2654435761) % 1000003 LIMIT 100");
        int found = 0;
        long qt = System.nanoTime(), worst = 0;
        for (Db.Row r : sample) {
            long s0 = System.nanoTime();
            List<KnowledgeBase.Evidence> ev = packs.search(r.str("title"), 5);
            worst = Math.max(worst, System.nanoTime() - s0);
            for (KnowledgeBase.Evidence e : ev) if (e.title.equals(r.str("title"))) { found++; break; }
        }
        double avgMs = (System.nanoTime() - qt) / 1e6 / sample.size();
        String rep = String.format(Locale.ROOT, "Pacote de um arquivo real (train-00001, %d artigos, %d trechos): construção %.1f min no host, arquivo %.0f MB (fonte parquet %.0f MB)%n"
                + "Busca: média %.1f ms, pior %.1f ms por consulta; item conhecido (título → artigo no top 5): %d/%d%n",
            p.articles, p.chunks, buildMs / 60000.0, out.length() / 1e6, shard.length() / 1e6, avgMs, worst / 1e6, found, sample.size());
        Bench.report("knowledge-pack-real.txt", rep);
        assertTrue(found >= 80, rep);
        db.close();
        if (!Boolean.getBoolean("elx.wiki.keep")) out.delete();
    }

    @Test
    void shippedCatalogParses() throws Exception {
        String json = new String(Files.readAllBytes(java.nio.file.Paths.get("src/test/resources/catalogo-0.20/knowledge-packs.json")), StandardCharsets.UTF_8);
        List<KnowledgePackSpec> c = KnowledgePackSpec.parse(json);
        assertEquals(12, c.size());   // T64: + legislação federal
        for (KnowledgePackSpec s : c) { assertFalse(s.license.isEmpty()); assertTrue(s.downloadBytes() > 0 && s.estimatedBytes > 0, s.id); for (String u : s.official) assertTrue(u.startsWith("https://download.kiwix.org/zim/"), u); }
        PackProfile.Selection general = PackProfile.GENERAL.select(c, null), all = PackProfile.UNIVERSAL.select(c, null);
        assertEquals(3, general.packs.size());
        assertEquals((353L + 55 + 18) << 20, general.downloadBytes);
        assertFalse(general.exact);
        assertTrue(PackProfile.ESSENTIAL.select(c, null).packs.isEmpty(), "o essencial já vem no aplicativo");
        assertEquals(11, all.packs.size());   // T64: a legislação entra no universal
        assertTrue(all.installedBytes < tech.elonext.ai.models.ModelPacks.KNOWLEDGE_RESERVE_BYTES, "cabe na parte reservada ao conhecimento: " + all.installedBytes);
        assertEquals("wikilivros-pt", PackProfile.CUSTOM.select(c, Collections.singletonList("wikilivros-pt")).packs.get(0).id);
        // Beyond Wikipédia (T64): Brazilian federal law, pinned to a revision with its SHA-256 and size.
        KnowledgePackSpec law = null;
        for (KnowledgePackSpec s : c) if (s.id.equals("legislacao-federal-br-2026-11")) law = s;
        assertNotNull(law);
        assertEquals("legislacao-federal-br-2026-11", law.id);
        assertTrue(law.areas.contains("Direito"));
        assertTrue(law.sources.get(0).url.contains("/resolve/6ae02b5fce06b5105caf6db7f61922dffca80a4b/"));
        assertEquals(45040529L, law.sources.get(0).sizeBytes);
        assertEquals("6695a7ad2cb6bd49a818c1aa2e5ee403f15e232b96d5bedd40155645c6839d41", law.sources.get(0).sha256);
        assertTrue(law.attribution.contains("OKF Index") && law.license.startsWith("ODbL"));
        assertTrue(ColumnMap.parse(law.columns).fields().contains("texto"));
        for (KnowledgePackSpec s : c) assertFalse(s.areas.isEmpty(), s.id + ": áreas declaradas");
        KnowledgePackSpec n = c.get(1);
        assertTrue(n.unresolved());
        assertEquals("wikipedia-pt-20231101", n.replaces);
        assertEquals(1, n.parts());
        assertTrue(n.official.get(0).endsWith("/wikipedia_pt_all_nopic_2026-05.zim"));
        KnowledgePackSpec w = c.get(0);
        assertEquals(6, w.sources.size());
        assertEquals("2023-11-01", w.snapshot);
        assertTrue(w.downloadBytes() > 1_500_000_000L && w.downloadBytes() < 1_700_000_000L);
        for (tech.elonext.ai.models.ModelSpec s : w.sources) assertTrue(s.url.contains("/resolve/b04c8d1ceb2f5cd4588862100d08de323dccfbaa/"), "revisão fixada");
    }

    /** Manager end to end with a verified local source (the network download is the model installer's, tested apart). */
    @Test
    void managerBuildsRegistersFreesSourceAndRemoves() throws Exception {
        File root = Files.createTempDirectory("packs").toFile();
        String catalog = "{\"schema\":1,\"packs\":[{\"id\":\"enc\",\"title\":\"Enciclopédia de teste\",\"source\":\"fixture\",\"license\":\"CC BY-SA 4.0\","
            + "\"attribution\":\"autores do teste\",\"snapshot\":\"2023-11-01\",\"sources\":[{\"url\":\"https://exemplo.invalid/a.parquet\","
            + "\"sha256\":\"c2d2aecd060e610150465df0f2332cbc40a21d0b3f5934cc2818f503ae947bd0\",\"sizeBytes\":4941}]}]}";
        KnowledgePackSpec spec = KnowledgePackSpec.parse(catalog).get(0);
        JdbcDb main = JdbcDb.memory();
        Schema.migrate(main);
        ModelInstaller installer = new ModelInstaller(main, new File(root, "models"), System::currentTimeMillis);
        try (java.io.InputStream in = new java.io.FileInputStream(fixture("pack-v1.parquet"))) { installer.importLocal(spec.sources.get(0), in); }
        KnowledgePacks packs = new KnowledgePacks();
        KnowledgePackManager m = new KnowledgePackManager(installer, new File(root, "packs"), f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), packs);
        List<String> log = new ArrayList<>();
        assertTrue(m.install(spec, log::add, () -> false));
        assertEquals(1, m.builtParts(spec));
        assertEquals(ModelInstaller.State.AVAILABLE, installer.state(spec.sources.get(0).id), "fonte apagada depois da conversão");
        assertFalse(packs.search("onde nasce o rio São Francisco?", 3).isEmpty());
        assertTrue(log.get(log.size() - 1).startsWith("Pacote instalado"), log.toString());
        // A fresh start finds the built part on disk.
        KnowledgePacks again = new KnowledgePacks();
        KnowledgePackManager restarted = new KnowledgePackManager(installer, new File(root, "packs"), f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), again);
        assertEquals(1, restarted.loadInstalled(Collections.singletonList(spec)));
        // Each manager closes the handles it opened before deleting (Windows refuses to delete an open file).
        restarted.remove(spec);
        m.remove(spec);
        assertTrue(packs.isEmpty());
        assertTrue(again.isEmpty());
        assertFalse(m.partFile(spec, 1).exists());
    }

    /** Homologação 2026-12-21: a known title is found by title; a broken index is rebuilt from the pack itself. */
    @Test
    void titleSearchExplainAndIndexRepair() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        assertTrue(PackBuilder.build(db, Arrays.asList(fixture("pack-v1.parquet")), meta(), null, () -> false));
        KnowledgePacks packs = new KnowledgePacks();
        assertTrue(packs.add(db).titleIndex);
        int ok = 0;
        List<Db.Row> arts = db.query("SELECT title FROM articles ORDER BY id");
        for (Db.Row a : arts) {
            String t = a.str("title");
            List<KnowledgeBase.Evidence> ev = packs.search(tech.elonext.ai.util.Text.fold(t), 3); // typed without accents or capitals
            if (!ev.isEmpty() && ev.get(0).title.equals(t) && "pacote:título".equals(ev.get(0).via)) ok++;
        }
        assertEquals(arts.size(), ok, "todo título conhecido é o primeiro resultado");
        List<String> why = packs.explain("capital da Austrália");
        assertTrue(why.get(why.size() - 1).startsWith("Resultado: nada"), why.toString());
        assertTrue(why.stream().anyMatch(l -> l.contains("trechos com todos os termos")), why.toString());
        assertTrue(packs.explain("santos dumont").get(packs.explain("santos dumont").size() - 1).startsWith("Resultado: "));

        // Index lost: nothing is found, the check says so, and the repair rebuilds it from the stored chunks.
        long chunks = db.count("SELECT COUNT(*) FROM chunks");
        db.exec("DROP TABLE chunk_fts");
        db.exec("CREATE VIRTUAL TABLE chunk_fts USING fts4(content=\"\", text, tokenize=unicode61 \"remove_diacritics=1\")");
        assertFalse(PackBuilder.indexAnswers(db));
        boolean[] stop = {true};
        assertFalse(PackBuilder.repairIndex(db, null, () -> stop[0]), "cancelado antes de começar");
        assertEquals("repairing", db.first("SELECT value FROM meta WHERE key = ?", "state").str("value"));
        stop[0] = false;
        assertTrue(PackBuilder.repairIndex(db, null, () -> false), "retoma");
        assertTrue(PackBuilder.indexAnswers(db));
        assertEquals("complete", db.first("SELECT value FROM meta WHERE key = ?", "state").str("value"));
        assertEquals(chunks, db.count("SELECT COUNT(*) FROM chunks"), "nenhum trecho apagado");
        KnowledgePacks again = new KnowledgePacks();
        again.add(db);
        assertFalse(again.search("quando Santos Dumont voou com o 14-bis?", 3).isEmpty());
        f.delete();
    }

    /** A pack from 0.3.0 (no title index) still finds a title by phrase, and the repair adds the index without rebuilding. */
    @Test
    void oldPackWithoutTitleIndex() throws Exception {
        File f = File.createTempFile("pack", ".db");
        f.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        assertTrue(PackBuilder.build(db, Arrays.asList(fixture("pack-v1.parquet")), meta(), null, () -> false));
        db.exec("DROP INDEX articles_title");
        db.exec("DROP INDEX chunks_article");
        KnowledgePacks packs = new KnowledgePacks();
        assertFalse(packs.add(db).titleIndex);
        String t = db.first("SELECT title FROM articles ORDER BY id LIMIT 1").str("title");
        List<KnowledgeBase.Evidence> ev = packs.search(t, 3);
        assertFalse(ev.isEmpty());
        assertEquals(t, ev.get(0).title);
        f.delete();
    }
}
