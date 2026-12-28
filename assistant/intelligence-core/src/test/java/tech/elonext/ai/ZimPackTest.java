package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.packs.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Wikipédia 2026-05 from an official Kiwix ZIM (decided by the owner on 2026-12-21): zstd decompression against
 * vectors made by the reference library (python-zstandard 0.26, levels -5 to 19, raw, RLE, multi-frame), the ZIM
 * reader on a small file made by libzim 3.13 (zstd clusters, front-article list, redirect, CSS, non-article page),
 * the HTML-to-text conversion and the pack build from it.
 */
class ZimPackTest {
    private static Path z(String n) { return Bench.fixtures().resolve("zstd").resolve(n); }
    private static byte[] bytes(Path p) throws IOException { return Files.readAllBytes(p); }
    private static byte[] unz(String n) throws IOException { byte[] c = bytes(z(n)); return Zstd.decompress(c, 0, c.length); }

    @Test void zstdMatchesTheReferenceLibrary() throws Exception {
        byte[] text = concat(bytes(Bench.fixtures().resolve("rag-bench.tsv")), bytes(Bench.fixtures().resolve("reasoning-bench.tsv")));
        for (String n : new String[] {"text-l1.zst", "text-l3.zst", "text-l19.zst", "text-neg5.zst", "two-frames.zst"}) assertArrayEquals(text, unz(n), n);
        assertArrayEquals(bytes(z("random-l3.raw")), unz("random-l3.zst"));
        assertArrayEquals(bytes(z("mixed-l9.raw")), unz("mixed-l9.zst"));
        byte[] rle = new byte[70000];
        Arrays.fill(rle, (byte) 'a');
        assertArrayEquals(rle, unz("rle-l3.zst"));
        assertEquals(0, unz("empty-l3.zst").length);
        java.io.ByteArrayOutputStream big = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < 20; i++) { big.write(("copia " + i + "\n").getBytes("UTF-8")); big.write(text); }
        assertArrayEquals(big.toByteArray(), unz("big-l3.zst"));
        assertArrayEquals(big.toByteArray(), unz("big-l19.zst"));
        // Damaged input fails with an error, never a silent wrong result or a hang.
        byte[] c = bytes(z("text-l19.zst"));
        for (int cut : new int[] {5, c.length / 2, c.length - 6}) {
            byte[] t = Arrays.copyOf(c, cut);
            assertThrows(IOException.class, () -> Zstd.decompress(t, 0, t.length), "cortado em " + cut);
        }
        byte[] bad = c.clone();
        bad[0] ^= 1;
        assertThrows(IOException.class, () -> Zstd.decompress(bad, 0, bad.length));
    }

    @Test void readsTheZimFile() throws Exception {
        try (ZimReader r = new ZimReader(Bench.fixtures().resolve("wiki-test.zim").toFile())) {
            assertEquals(6, r.major);
            ZimReader.Entry e = r.find('C', "Dispersão_de_Rayleigh");
            assertNotNull(e);
            assertEquals("Dispersão de Rayleigh", e.title);
            String html = new String(r.blob(e), "UTF-8");
            assertTrue(html.contains("Lord Rayleigh"));
            ZimReader.Entry redirect = r.find('C', "Rayleigh");
            assertTrue(redirect.isRedirect());
            int[] arts = r.articles();
            assertEquals(63, arts.length, "artigos marcados; sem redirecionamento, CSS ou página especial");
            Set<String> titles = new HashSet<>();
            for (int i : arts) titles.add(r.entry(i).title);
            assertTrue(titles.contains("Santos Dumont") && !titles.contains("Sobre este arquivo") && !titles.contains("estilo"));
            assertEquals(1, r.groups());
        }
    }

    @Test void articleHtmlBecomesSectionedText() throws Exception {
        String html = "<html><head><title>X</title><style>p{}</style></head><body><h1>Dispersão de Rayleigh</h1>"
            + "<p>A <b>dispersão</b> é&nbsp;o espalhamento.<sup class=\"reference\"><a>[1]</a></sup> Fim &amp; ponto.</p>"
            + "<table class=\"infobox\"><tr><td>Campo</td></tr></table><div class=\"navbox\">Navegação</div>"
            + "<h2>História <span class=\"mw-editsection\">editar</span></h2><p>Publicado em 1871.</p><ul><li>Um</li><li>Dois</li></ul>"
            + "<script>var a = '<p>não</p>';</script><!-- comentário --><p>&#233;&#x00e9; &laquo;aspas&raquo;</p></body></html>";
        String t = HtmlText.of(html);
        assertEquals("A dispersão é o espalhamento. Fim & ponto.\n\nHistória\n\nPublicado em 1871.\n\nUm\nDois\n\néé «aspas»", t);
    }

    @Test void buildsASearchablePackFromTheZim() throws Exception {
        File f = File.createTempFile("zimpack", ".db");
        f.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + f.getPath());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("id", "wikipedia-pt-teste#1"); meta.put("title", "Wikipédia de teste"); meta.put("source", "fixture"); meta.put("license", "CC BY-SA 4.0");
        meta.put("snapshot", "2026-05-09"); meta.put("language", "pt");
        File zim = Bench.fixtures().resolve("wiki-test.zim").toFile();
        assertTrue(PackBuilder.build(db, Collections.singletonList(zim), meta, null, () -> false));
        assertEquals(63, db.count("SELECT COUNT(*) FROM articles"));
        assertEquals(0, db.count("SELECT COUNT(*) FROM chunks WHERE heading = 'Referências'"));
        KnowledgePacks packs = new KnowledgePacks();
        packs.add(db);
        List<KnowledgeBase.Evidence> ev = packs.search("Dispersão de Rayleigh", 3);
        assertFalse(ev.isEmpty());
        assertEquals("Dispersão de Rayleigh", ev.get(0).title);
        assertEquals("2026-05-09", ev.get(0).asOf);
        assertFalse(ev.get(0).text.contains("[1]"));
        assertFalse(ev.get(0).text.contains("Óptica"), "infobox fora");
        List<KnowledgeBase.Evidence> why = packs.search("por que o céu é azul?", 3);
        assertFalse(why.isEmpty());
        assertEquals("Dispersão de Rayleigh", why.get(0).title);
        assertEquals("https://pt.wikipedia.org/wiki/Dispersão_de_Rayleigh", db.first("SELECT url FROM articles WHERE title = ?", "Dispersão de Rayleigh").str("url"));
        assertTrue(packs.search("quando Santos Dumont voou com o 14-bis?", 3).stream().anyMatch(e -> e.text.contains("23 de outubro de 1906")));
        f.delete();
    }

    /** Official sources: size and SHA-256 come from the publisher's files, are pinned, and a different later answer is refused. */
    @Test void officialSourceIsPinnedThenVerifiedAndBuilt() throws Exception {
        File zim = Bench.fixtures().resolve("wiki-test.zim").toFile();
        String sha = tech.elonext.ai.models.ModelInstaller.sha256(zim);
        String url = "https://exemplo.invalid/zim/wiki-test.zim";
        String meta4 = "<?xml version=\"1.0\"?><metalink xmlns=\"urn:ietf:params:xml:ns:metalink\"><file name=\"wiki-test.zim\"><size>" + zim.length()
            + "</size><hash type=\"md5\">00</hash><hash type=\"sha-256\">" + sha + "</hash><url>https://outro.invalid/wiki-test.zim</url></file></metalink>";
        int[] calls = {0};
        Official.Fetcher f = new Official.Fetcher() {
            @Override public String text(String u) throws IOException { calls[0]++; if (u.equals(url + ".meta4")) return meta4; throw new IOException("404"); }
            @Override public long length(String u) { return -1; }
        };
        Official.Pin p = Official.resolve(url, f);
        assertEquals(sha, p.sha256);
        assertEquals(zim.length(), p.sizeBytes);
        // Fallback: checksum file + declared size, name must match.
        Official.Fetcher g = new Official.Fetcher() {
            @Override public String text(String u) throws IOException { if (u.endsWith(".sha256")) return sha + "  wiki-test.zim\n"; throw new IOException("404"); }
            @Override public long length(String u) { return zim.length(); }
        };
        assertEquals(sha, Official.resolve(url, g).sha256);
        Official.Fetcher wrongName = new Official.Fetcher() {
            @Override public String text(String u) throws IOException { if (u.endsWith(".sha256")) return sha + "  outro.zim\n"; throw new IOException("404"); }
            @Override public long length(String u) { return zim.length(); }
        };
        assertThrows(IOException.class, () -> Official.resolve(url, wrongName));

        // Manager end to end: pin, install from a verified local copy, build, search; the 2023 entry it replaces is untouched.
        File root = Files.createTempDirectory("zimpacks").toFile();
        String catalog = "{\"schema\":1,\"packs\":[{\"id\":\"wiki26\",\"title\":\"Wikipédia de teste\",\"source\":\"fixture\",\"license\":\"CC BY-SA 4.0\","
            + "\"attribution\":\"autores\",\"snapshot\":\"2026-05-01\",\"replaces\":\"velha\",\"estimatedBytes\":100000,\"sources\":[{\"url\":\"" + url + "\",\"checksum\":\"official\"}]}]}";
        KnowledgePackSpec spec = KnowledgePackSpec.parse(catalog).get(0);
        JdbcDb main = JdbcDb.memory();
        tech.elonext.ai.storage.Schema.migrate(main);
        tech.elonext.ai.models.ModelInstaller installer = new tech.elonext.ai.models.ModelInstaller(main, new File(root, "models"), System::currentTimeMillis);
        KnowledgePacks packs = new KnowledgePacks();
        KnowledgePackManager m = new KnowledgePackManager(installer, new File(root, "packs"), x -> new JdbcDb("jdbc:sqlite:" + x.getPath()), packs);
        assertThrows(IOException.class, () -> m.install(spec, null, () -> false), "sem rede: não instala");
        m.setFetcher(f);
        KnowledgePackSpec pinned = m.effective(spec);
        assertTrue(pinned.unresolved());
        // Pin without downloading: the installer has no network here, so the source is imported from the fixture.
        pinned = m.pin(spec, null);
        assertFalse(pinned.unresolved());
        assertEquals(sha, pinned.sources.get(0).sha256);
        try (java.io.InputStream in = new java.io.FileInputStream(zim)) { installer.importLocal(pinned.sources.get(0), in); }
        int before = calls[0];
        assertTrue(m.install(spec, null, () -> false));
        assertEquals(before, calls[0], "fixado: não consulta de novo");
        assertEquals(1, m.builtParts(spec));
        List<KnowledgeBase.Evidence> ev = packs.search("Dispersão de Rayleigh", 3);
        assertEquals("Dispersão de Rayleigh", ev.get(0).title);
        assertEquals("2026-05-09", ev.get(0).asOf, "data do próprio arquivo (metadado Date), não a do catálogo");
        assertEquals(tech.elonext.ai.models.ModelInstaller.State.AVAILABLE, installer.state(pinned.sources.get(0).id), "ZIM apagado depois da conversão");
        m.remove(spec);
        assertTrue(packs.isEmpty());
    }

    @Test void updateCheckReadsOnlyListedNames() {
        String html = "<a href=\"wikipedia_pt_all_maxi_2026-05.zim\">x</a> <a href=\"wikipedia_pt_all_nopic_2026-02.zim\">x</a>"
            + "<a href=\"wikipedia_pt_all_nopic_2026-05.zim\">x</a><a href=\"wikipedia_pt_all_nopic_2026-05.zim.torrent\">t</a><a href=\"wikipedia_pt_top_nopic_2026-10.zim\">t</a>";
        assertEquals("wikipedia_pt_all_nopic_2026-05.zim", Official.newestListed(html, "wikipedia_pt_all_nopic_"));
        assertNull(Official.newestListed("<a href=\"outra.zim\">", "wikipedia_pt_all_nopic_"));
    }

    private static byte[] concat(byte[] a, byte[] b) { byte[] c = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, c, a.length, b.length); return c; }
}
