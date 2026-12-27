package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.storage.Schema;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

/** Packs the owner brings in a file: read, checked, versioned, turned off, undone and removed. Host only, small files made here. */
class PackImportTest {
    @TempDir File root;
    private KnowledgePacks packs;
    private ModelInstaller installer;
    private int port;
    private static final BooleanSupplier GO = () -> false;
    private static final List<KnowledgePackSpec> NONE = Collections.emptyList();

    private KnowledgePackManager open() {
        packs = new KnowledgePacks();
        JdbcDb main = JdbcDb.memory();
        Schema.migrate(main);
        installer = new ModelInstaller(main, new File(root, "models"), System::currentTimeMillis) {
            @Override protected java.net.URL source(tech.elonext.ai.models.ModelSpec s) throws IOException { return new java.net.URL("http://127.0.0.1:" + port + s.url.substring(s.url.lastIndexOf('/'))); }
        };
        return new KnowledgePackManager(installer, new File(root, "packs"), f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), packs);
    }

    private static Map<String, String> map(List<String[]> l) { Map<String, String> m = new HashMap<>(); for (String[] x : l) m.put(x[0], x[1]); return m; }

    @Test void aZimOfAnotherProjectTellsItsOwnOriginLicenseAndDate() throws Exception {
        KnowledgePackManager m = open();
        File z = ZimMaker.voyage(new File(root, "guia.zim"), "2026-09-01", "wikivoyage_pt_all");
        PackManifest p = m.importPack(PackSource.of(z), null, GO);
        assertEquals("meu-wikivoyage-pt-all", p.id);
        assertEquals("2026-09-01", p.date);
        assertEquals("pt.wikivoyage.org, arquivo de openZIM", p.source);
        assertTrue(p.license.startsWith("CC BY-SA 4.0 / GFDL"), p.license);
        assertEquals(ModelInstaller.sha256(z), p.sha256);
        assertEquals(z.length(), p.sourceBytes);
        assertEquals(2, p.articles);
        Evidence e = packs.search("Elevador Lacerda", 1).get(0);
        assertEquals("Salvador", e.title);
        assertEquals("2026-09-01", e.asOf);
        assertEquals("https://pt.wikivoyage.org/wiki/Salvador", new JdbcDb("jdbc:sqlite:" + m.usedFiles().get(0).getPath()).first("SELECT url FROM articles WHERE title = 'Salvador'").str("url"));
        PackView v = m.views(NONE).get(0);
        assertEquals(PackView.State.INSTALLED, v.state);
        assertTrue(v.imported && v.action.isEmpty() && v.bytes > 0, v.toString());
        assertEquals(p.sha256, map(m.details(p.id, NONE)).get("SHA-256 do arquivo de origem"));
        assertEquals(0, new File(root, "packs/import").list().length, "a cópia do arquivo sai depois da conversão");
        // The same file again changes nothing.
        assertEquals(p.sha256, m.importPack(PackSource.of(z), null, GO).sha256);
        assertEquals(1, m.views(NONE).size());
        // And a fresh start finds it.
        KnowledgePackManager again = open();
        assertEquals(1, again.loadInstalled(NONE));
        assertFalse(packs.search("Elevador Lacerda", 1).isEmpty());
    }

    @Test void newVersionReplacesRollsBackTurnsOffAndLeavesNothingBehind() throws Exception {
        KnowledgePackManager m = open();
        String id = m.importPack(PackSource.of(ZimMaker.voyage(new File(root, "a.zim"), "2026-03-01", "wikivoyage_pt_all")), null, GO).id;
        m.importPack(PackSource.of(ZimMaker.voyage(new File(root, "b.zim"), "2026-09-01", "wikivoyage_pt_all")), null, GO);
        assertEquals("2026-09-01", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        assertTrue(m.views(NONE).get(0).canRollBack);
        m.importPack(PackSource.of(ZimMaker.voyage(new File(root, "c.zim"), "2026-12-01", "wikivoyage_pt_all")), null, GO);
        assertEquals(2, m.usedFiles().size(), "só a versão atual e a anterior ficam no aparelho");
        assertTrue(m.rollback(id));
        assertEquals("2026-09-01", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        m.setEnabled(id, false, NONE);
        assertTrue(packs.search("muralhas de Cartagena", 1).isEmpty());
        assertEquals("Ativar", m.views(NONE).get(0).action);
        KnowledgePackManager again = open();
        assertEquals(0, again.loadInstalled(NONE), "desativado continua desativado depois de reabrir");
        again.setEnabled(id, true, NONE);
        assertEquals("2026-09-01", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        assertTrue(again.repair(id, null, GO));
        again.remove(id, NONE);
        assertTrue(packs.isEmpty() && again.views(NONE).isEmpty() && again.usedFiles().isEmpty());
    }

    @Test void aPausedCopyAndAPausedBuildGoOnFromWhereTheyStopped() throws Exception {
        KnowledgePackManager m = open();
        ZimMaker big = new ZimMaker().meta("Title", "Grande").meta("Name", "grande").meta("Date", "2026-01-01");
        Random r = new Random(7);
        for (int i = 0; i < 1500; i++) { StringBuilder b = new StringBuilder("<p>Texto do tema número " + i + " com palavras "); for (int k = 0; k < 60; k++) b.append(Long.toString(Math.abs(r.nextLong()), 36)).append(' '); big.page("t" + i, "Tema " + i, b + "fim.</p>"); }
        File z = big.write(new File(root, "grande.zim"));
        List<Long> opened = new ArrayList<>();
        PackSource src = new PackSource() {
            final PackSource f = PackSource.of(z);
            @Override public String name() { return f.name(); }
            @Override public long size() { return f.size(); }
            @Override public InputStream open(long o) throws IOException { opened.add(o); return f.open(o); }
        };
        int[] calls = {0};
        assertNull(m.importPack(src, null, () -> ++calls[0] > 2), "pausado durante a cópia");
        calls[0] = 0;
        int blocks = (int) ((z.length() - 2 * (1 << 18) + (1 << 18) - 1) / (1 << 18)) + 1;   // what is left to copy, and the first group
        assertNull(m.importPack(src, null, () -> ++calls[0] > blocks), "pausado durante a construção");
        assertEquals(2 * (1 << 18), opened.get(3).longValue(), "a cópia continua de onde parou");
        PackView v = m.views(NONE).get(0);
        assertEquals("Continuar", v.action);
        PackManifest p = open().resumeImport(v.id, null, GO);
        assertEquals(1500, p.articles);
        assertEquals("Tema 1499", packs.search("Tema 1499", 1).get(0).title);
        assertEquals(PackManifest.UNSTATED, p.license, "o que o arquivo não diz não é inventado");
        assertEquals(PackManifest.UNSTATED, p.source);
    }

    @Test void damagedForeignAndOversizedFilesAreRefusedAndNothingStays() throws Exception {
        KnowledgePackManager m = open();
        File ok = ZimMaker.voyage(new File(root, "ok.zim"), "2026-09-01", "x_pt_all");
        byte[] b = Files.readAllBytes(ok.toPath());
        byte[] flipped = b.clone(), cut = Arrays.copyOf(b, b.length - 100), header = b.clone();
        flipped[b.length - 200] ^= 1;
        for (int i = 24; i < 80; i++) header[i] = (byte) 0x7f;
        Object[][] bad = {{"flip.zim", flipped, "soma de verificação"}, {"cut.zim", cut, "incompleto"}, {"head.zim", header, "danificado|incompleto"},
            {"foto.zip", new byte[] {'P', 'K', 3, 4, 0, 0, 0, 0}, "formato não aceito"}, {"vazio.zim", new byte[0], "formato não aceito"}, {"nada.txt", "sem temas".getBytes("UTF-8"), "nenhum tema"}};
        for (Object[] x : bad) {
            File f = new File(root, (String) x[0]);
            Files.write(f.toPath(), (byte[]) x[1]);
            IOException e = assertThrows(IOException.class, () -> m.importPack(PackSource.of(f), null, GO), (String) x[0]);
            assertTrue(e.getMessage().matches("(?s).*(" + x[2] + ").*"), x[0] + ": " + e.getMessage());
        }
        assertTrue(m.views(NONE).isEmpty() && m.usedFiles().isEmpty());
        m.setLimitBytes(4L << 30);
        assertEquals(4L << 30, open().limitBytes(), "o limite escolhido fica guardado");
        PackSource huge = new PackSource() {   // declares 5 GB in its own header; nothing is copied
            @Override public String name() { return "enorme.zim"; }
            @Override public long size() { return 5L << 30; }
            @Override public InputStream open(long o) { byte[] h = Arrays.copyOf(b, 80); java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(72, (5L << 30) - 16); return new ByteArrayInputStream(h); }
        };
        assertTrue(assertThrows(IOException.class, () -> m.importPack(huge, null, GO)).getMessage().contains("limite de 4,0 GB"));
    }

    @Test void ownTextPackKeepsItsLicenseAndAnswersByTopic() throws Exception {
        KnowledgePackManager m = open();
        String t = "@id: apicultura\n@titulo: Apicultura básica\n@licenca: CC BY 4.0\n@origem: Associação Fictícia\n@data: 2026-11-02\n@versao: 1\n# apicultura | Apicultura\n## Colheita do mel\n? quando colher mel; hora de tirar o mel\n"
            + "O mel deve ser colhido quando a maior parte dos alvéolos está fechada com cera, sinal de que a umidade já está baixa.\n";
        File f = new File(root, "apicultura.txt");
        Files.write(f.toPath(), t.getBytes(StandardCharsets.UTF_8));
        PackManifest p = m.importPack(PackSource.of(f), null, GO);
        assertEquals("CC BY 4.0", p.license);
        assertEquals("Associação Fictícia", p.source);
        assertEquals("1", p.version);
        assertEquals("Colheita do mel", packs.topics("quando devo colher o mel?", 1).get(0).title);
        Files.write(f.toPath(), t.replace("@versao: 1", "@versao: 2").replace("umidade já está baixa", "umidade já está abaixo de vinte por cento").getBytes(StandardCharsets.UTF_8));
        assertEquals("2", m.importPack(PackSource.of(f), null, GO).version);
        assertTrue(packs.topics("quando devo colher o mel?", 1).get(0).text.contains("vinte por cento"));
        assertTrue(m.rollback(p.id));
        assertFalse(packs.topics("quando devo colher o mel?", 1).get(0).text.contains("vinte por cento"));
    }

    @Test void catalogPackUpdatesToTheNewerOfficialFileAndGoesBack() throws Exception {
        String dir = "https://exemplo.invalid/zim/guia/";
        File a = ZimMaker.voyage(new File(root, "guia_pt_all_nopic_2026-09.zim"), "2026-09-18", "wikivoyage_pt_all"), b = ZimMaker.voyage(new File(root, "guia_pt_all_nopic_2026-12.zim"), "2026-12-16", "wikivoyage_pt_all");
        String shaA = ModelInstaller.sha256(a), shaB = ModelInstaller.sha256(b);
        KnowledgePackSpec spec = KnowledgePackSpec.parse("{\"schema\":1,\"packs\":[{\"id\":\"guia-pt\",\"title\":\"Guia\",\"source\":\"Kiwix guia_pt_all_nopic_2026-09.zim\",\"license\":\"CC BY-SA 4.0\",\"attribution\":\"x\",\"snapshot\":\"2026-09-18\","
            + "\"estimatedBytes\":100000,\"listedBytes\":5000,\"profiles\":[\"geral\"],\"sources\":[{\"url\":\"" + dir + a.getName() + "\",\"checksum\":\"official\"}]}]}").get(0);
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> { byte[] d = Files.readAllBytes((x.getRequestURI().getPath().contains("2026-12") ? b : a).toPath()); x.sendResponseHeaders(200, d.length); x.getResponseBody().write(d); x.close(); });
        server.start();
        port = server.getAddress().getPort();
        KnowledgePackManager m = open();
        m.setFetcher(new Official.Fetcher() {
            @Override public String text(String u) throws IOException {
                if (u.equals(dir)) return "<a href=\"" + a.getName() + "\">a</a><a href=\"" + b.getName() + "\">b</a>";
                if (u.endsWith(".sha256")) return (u.contains("2026-12") ? shaB : shaA) + "  " + u.substring(dir.length(), u.length() - 7);
                throw new IOException("404");
            }
            @Override public long length(String u) { return (u.contains("2026-12") ? b : a).length(); }
        });
        List<KnowledgePackSpec> cat = Collections.singletonList(spec);
        assertEquals("Instalar", m.views(cat).get(0).action);
        assertEquals(5000, m.views(cat).get(0).bytes);
        assertTrue(m.install(spec, null, GO));
        assertEquals(KnowledgePackManager.Update.DONE, m.update(spec, null, GO));
        assertEquals("2026-12-16", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        assertEquals("2026-12-16", map(m.details("guia-pt", cat)).get("Versão"));
        assertEquals(KnowledgePackManager.Update.CURRENT, m.update(spec, null, GO));
        assertTrue(m.rollback("guia-pt"));
        assertEquals("2026-09-18", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        assertEquals(1, m.builtParts(spec));
        KnowledgePackManager again = open();
        assertEquals(1, again.loadInstalled(cat));
        assertEquals("2026-09-18", packs.search("muralhas de Cartagena", 1).get(0).asOf);
        again.remove("guia-pt", cat);
        assertTrue(packs.isEmpty() && again.usedFiles().isEmpty());
        assertEquals("Instalar", again.views(cat).get(0).action);
        server.stop(0);
    }
}
