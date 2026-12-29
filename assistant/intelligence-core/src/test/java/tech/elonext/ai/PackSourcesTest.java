package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.storage.Schema;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import static org.junit.jupiter.api.Assertions.*;

/** Knowledge sources beyond Wikipédia: column maps, JSON Lines (plain and gzip) and the storage ceiling. */
class PackSourcesTest {
    static final String LAW_MAP = "{\"id\":\"id\",\"url\":\"{fonte}\",\"title\":\"{titulo}\",\"text\":[\"Ementa: {ementa}\",\"Situação informada pela fonte: {situacao}\",\"{texto}\"],"
        + "\"skip\":{\"situacao\":[\"\\\"NotInForce\\\"\",\"NotInForce\"]},\"markdown\":true}";

    static String law(String id, String titulo, String ementa, String situacao, String texto) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("tipo", "leis-ordinarias"); m.put("ano", 1990L); m.put("titulo", titulo); m.put("ementa", ementa);
        m.put("situacao", situacao); m.put("fonte", "https://normas.leg.br/?urn=" + id); m.put("texto", texto);
        return tech.elonext.ai.util.Json.write(m);
    }

    static File jsonl(boolean gzip, List<String> lines) throws IOException {
        File f = File.createTempFile("fonte", ".bin");   // the installer stores sources without their extension
        try (OutputStream o = gzip ? new GZIPOutputStream(new FileOutputStream(f)) : new FileOutputStream(f)) {
            for (String l : lines) o.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    static List<String> laws() {
        List<String> l = new ArrayList<>();
        l.add(law("abad31d2", "Lei nº 8.078, de 11 de setembro de 1990", "Dispõe sobre a proteção do consumidor e dá outras providências.", null,
            "\n# Lei nº 8.078, de 11 de setembro de 1990\n\nTÍTULO I\n\nDOS DIREITOS DO CONSUMIDOR\n\n"
            + "Art. 2º **Consumidor** é toda pessoa física ou jurídica que adquire ou utiliza produto ou serviço como destinatário final.\n\n"
            + "Art. 49. O consumidor pode desistir do contrato, no prazo de 7 dias a contar de sua assinatura ou do ato de recebimento do produto, "
            + "sempre que a contratação ocorrer fora do estabelecimento comercial (redação dada pela [Lei nº 9.008](http://www2.camara.leg.br/legin/fed/lei/1995/lei-9008.html)).\n"));
        // The real source writes this status with the quotes inside the value.
        l.add(law("ffee0011", "Decreto-Lei nº 3.199, de 14 de abril de 1941", "Estabelece as bases de organização dos desportos em todo o país.", "\"NotInForce\"",
            "Art. 1º Fica instituído o Conselho Nacional de Desportos, destinado a orientar, fiscalizar e incentivar a prática dos desportos em todo o país."));
        l.add("isto não é json");
        l.add(law("c0ffee00", "Lei nº 9.795, de 27 de abril de 1999", "Dispõe sobre a educação ambiental e institui a Política Nacional de Educação Ambiental.", "Não consta revogação expressa",
            "Art. 1º Entendem-se por educação ambiental os processos por meio dos quais o indivíduo e a coletividade constroem valores sociais voltados para a conservação do meio ambiente."));
        return l;
    }

    static Map<String, String> meta(String columns) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", "leis#1"); m.put("title", "Legislação de teste"); m.put("source", "fixture"); m.put("license", "ODbL 1.0");
        m.put("snapshot", "2026-11-20"); m.put("language", "pt");
        if (columns != null) m.put(PackBuilder.COLUMNS, columns);
        return m;
    }

    @Test
    void columnMapFillsTemplatesDropsEmptyParagraphsAndSkipsByValue() {
        ColumnMap c = ColumnMap.parse(LAW_MAP);
        assertEquals(Arrays.asList("id", "ementa", "situacao", "texto", "fonte", "titulo"), c.fields());
        Map<String, Object> rec = new HashMap<>();
        rec.put("id", "abc123"); rec.put("titulo", "Lei nº 1"); rec.put("ementa", "Trata de X."); rec.put("situacao", null);
        rec.put("texto", "## CAPÍTULO I\n\nArt. 1º Texto com **ênfase** e [link](https://exemplo.invalid/a)."); rec.put("fonte", "https://normas.leg.br/1");
        String[] row = c.row(rec, 7);
        assertEquals("7", row[0], "id não numérico vira o ordinal do registro");
        assertEquals("https://normas.leg.br/1", row[1]);
        assertEquals("Lei nº 1", row[2]);
        assertEquals("Ementa: Trata de X.\n\nCAPÍTULO I\n\nArt. 1º Texto com ênfase e link.", row[3]);
        assertFalse(row[3].contains("null") || row[3].contains("Situação"), "campo vazio não vira parágrafo");
        rec.put("situacao", "NotInForce");
        assertNull(c.row(rec, 8), "registro marcado como não vigente fica de fora");
        rec.put("situacao", "Revogada parcialmente");
        rec.put("id", 42L);
        assertEquals("42", c.row(rec, 9)[0], "id numérico é mantido");
        rec.put("titulo", "");
        assertNull(c.row(rec, 10), "sem título, sem linha");
        assertSame(ColumnMap.WIKIMEDIA, ColumnMap.parse(null));
        assertThrows(IllegalArgumentException.class, () -> ColumnMap.parse("{\"title\":\"{t}\"}"), "sem text");
    }

    @Test
    void buildsAPackFromGzipJsonLinesAndSearchesIt() throws Exception {
        for (boolean gzip : new boolean[] {true, false}) {
            File src = jsonl(gzip, laws());
            File out = File.createTempFile("leis", ".db");
            out.delete();
            JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
            assertTrue(PackBuilder.build(db, Collections.singletonList(src), meta(LAW_MAP), null, () -> false));
            assertEquals(2, db.count("SELECT COUNT(*) FROM articles"), "linha inválida e lei não vigente ficam de fora (gzip=" + gzip + ")");
            assertEquals(0, db.count("SELECT COUNT(*) FROM articles WHERE title LIKE 'Decreto-Lei nº 3.199%'"));
            KnowledgePacks packs = new KnowledgePacks();
            packs.add(db);
            List<KnowledgeBase.Evidence> ev = packs.search("prazo para o consumidor desistir do contrato", 3);
            assertFalse(ev.isEmpty());
            assertEquals("Lei nº 8.078, de 11 de setembro de 1990", ev.get(0).title);
            assertTrue(ev.get(0).text.contains("7 dias") && !ev.get(0).text.contains("http"), ev.get(0).text);
            assertTrue(ev.get(0).citation().contains("Legislação de teste") && ev.get(0).citation().contains("ODbL"), ev.get(0).citation());
            assertTrue(packs.search("qual é a capital da Austrália?", 3).isEmpty(), "sem fonte: nada");
            db.close();
            out.delete();
            src.delete();
        }
    }

    @Test
    void jsonLinesBuildPausesAndResumesWithTheSameContent() throws Exception {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 1203; i++)
            lines.add(law("x" + i, "Lei nº " + (1000 + i) + ", de teste", "Ementa " + i + ".", null, "Art. 1º Esta lei de número " + (1000 + i) + " trata do assunto de teste, com texto suficiente para virar um trecho do pacote."));
        File src = jsonl(true, lines);
        File out = File.createTempFile("leis", ".db");
        out.delete();
        JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
        int[] calls = {0};
        assertFalse(PackBuilder.build(db, Collections.singletonList(src), meta(LAW_MAP), p -> calls[0]++, () -> calls[0] >= 1), "pausa depois do 1º grupo");
        assertEquals(500, db.count("SELECT COUNT(*) FROM articles"));
        assertTrue(PackBuilder.build(db, Collections.singletonList(src), meta(LAW_MAP), null, () -> false));
        assertEquals(1203, db.count("SELECT COUNT(*) FROM articles"));
        assertEquals(1203, db.count("SELECT COUNT(DISTINCT id) FROM articles"));
        assertEquals(1203, db.first("SELECT MAX(id) AS m FROM articles").num("m"), "ids são os ordinais 1..n, estáveis na retomada");
        db.close();
        out.delete();
        src.delete();
    }

    @Test
    void catalogEntryCarriesAreasAndColumnMapIntoThePack() {
        String catalog = "{\"schema\":1,\"packs\":[{\"id\":\"leis\",\"title\":\"Legislação\",\"source\":\"x@1\",\"license\":\"ODbL 1.0\",\"attribution\":\"OKF Index\","
            + "\"snapshot\":\"2026-11-20\",\"areas\":[\"Direito\",\"História\"],\"columns\":" + LAW_MAP + ","
            + "\"sources\":[{\"url\":\"https://exemplo.invalid/l.jsonl.gz\",\"sha256\":\"" + repeat('a', 64) + "\",\"sizeBytes\":10}]}]}";
        KnowledgePackSpec s = KnowledgePackSpec.parse(catalog).get(0);
        assertEquals(Arrays.asList("Direito", "História"), s.areas);
        Map<String, String> m = s.meta(1);
        assertEquals("Direito, História", m.get("areas"));
        assertEquals(ColumnMap.parse(LAW_MAP).fields(), ColumnMap.parse(m.get(PackBuilder.COLUMNS)).fields());
        String bad = catalog.replace("\"text\":[", "\"texto\":[");
        assertThrows(IllegalArgumentException.class, () -> KnowledgePackSpec.parse(bad), "mapa inválido recusado já no catálogo");
    }

    private static String repeat(char c, int n) { char[] a = new char[n]; Arrays.fill(a, c); return new String(a); }

    @Test
    void storageCeilingRefusesAPackThatWouldNotFitBeforeDownloading() throws Exception {
        File root = Files.createTempDirectory("packs").toFile();
        JdbcDb main = JdbcDb.memory();
        Schema.migrate(main);
        ModelInstaller installer = new ModelInstaller(main, new File(root, "models"), System::currentTimeMillis);
        KnowledgePackManager m = new KnowledgePackManager(installer, new File(root, "packs"), f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), new KnowledgePacks());
        assertEquals(KnowledgePackManager.DEFAULT_LIMIT, m.storageLimit());
        String catalog = "{\"schema\":1,\"packs\":[{\"id\":\"grande\",\"title\":\"Pacote grande\",\"source\":\"x@1\",\"license\":\"CC BY-SA 4.0\",\"attribution\":\"a\","
            + "\"snapshot\":\"2026-11-20\",\"estimatedBytes\":300000000,\"sources\":[{\"url\":\"https://exemplo.invalid/a.parquet\",\"sha256\":\"" + repeat('b', 64) + "\",\"sizeBytes\":100000000}]}]}";
        KnowledgePackSpec s = KnowledgePackSpec.parse(catalog).get(0);
        // 50 MB already installed, ceiling 200 MB: a pack of ≈ 300 MB is refused with the numbers and what to do.
        File other = new File(root, "packs/outro-1.db");
        try (RandomAccessFile r = new RandomAccessFile(other, "rw")) { r.setLength(50L << 20); }
        assertEquals(50L << 20, m.bytesUsed());
        m.setStorageLimit(200L << 20);
        List<String> log = new ArrayList<>();
        IOException e = assertThrows(IOException.class, () -> m.install(s, log::add, () -> false));
        assertTrue(e.getMessage().startsWith("limite de espaço do conhecimento"), e.getMessage());
        assertTrue(e.getMessage().contains("287 MB") && e.getMessage().contains("restam 150 MB") && e.getMessage().contains("Remova um pacote"), e.getMessage());
        assertTrue(log.isEmpty(), "nada foi baixado nem conferido");
        assertEquals(ModelInstaller.State.AVAILABLE, installer.state(s.sources.get(0).id));
        // Without a ceiling (or a larger one) the check passes.
        m.setStorageLimit(0);
        m.checkStorage(s);
        m.setStorageLimit(1L << 30);
        m.checkStorage(s);
    }

    @Test
    void htmlTagsLeftInTheTextAreRemovedWhenTheMapAsks() {
        ColumnMap c = ColumnMap.parse("{\"id\":\"id\",\"url\":\"{url}\",\"title\":\"{title}\",\"text\":\"{text}\",\"tags\":true}");
        Map<String, Object> rec = new HashMap<>();
        rec.put("id", "1302"); rec.put("url", "https://pt.wikisource.org/wiki/X"); rec.put("title", "Acordo");
        rec.put("text", "<div class=\"prose\" id=\"text-container\">\n\nFaz-se uso do apóstrofo, e 3 < 5 continua.<br/></div>");
        String[] row = c.row(rec, 1);
        assertEquals("1302", row[0]);
        assertEquals("Faz-se uso do apóstrofo, e 3 < 5 continua.", row[3]);
    }

    /** Catalog "match": "all" (Wikisource): a passage with only most of the question words is not evidence there. */
    @Test
    void allTermsPacksDoNotAcceptPartialMatches() throws Exception {
        List<String> lines = Arrays.asList(
            "{\"id\":1,\"url\":\"u1\",\"title\":\"Minimanual\",\"text\":\"Para assegurar a mobilidade e a velocidade que a polícia não pode alcançar, a fuga e o escape exigem planejamento e veículos rápidos em boas condições.\"}",
            "{\"id\":2,\"url\":\"u2\",\"title\":\"Os Lusíadas/I\",\"text\":\"As armas e os barões assinalados, que da ocidental praia lusitana, por mares nunca de antes navegados, passaram ainda além da Taprobana.\"}");
        for (boolean all : new boolean[] {false, true}) {
            File src = jsonl(false, lines);
            File out = File.createTempFile("wsrc", ".db");
            out.delete();
            JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
            Map<String, String> m = meta(null);
            if (all) m.put("match", "all");
            assertTrue(PackBuilder.build(db, Collections.singletonList(src), m, null, () -> false));
            KnowledgePacks packs = new KnowledgePacks();
            assertEquals(all, packs.add(db).allTerms);
            assertEquals(all, packs.search("fórmula da velocidade de escape", 3).isEmpty(), "2 de 3 palavras: " + (all ? "recusado" : "aceito, como antes"));
            assertEquals("Os Lusíadas/I", packs.search("as armas e os barões assinalados", 3).get(0).title);
            db.close();
            out.delete();
            src.delete();
        }
    }

    /** T64: the shipped law pack has a "cue"; questions of other fields never reach it, legal ones still do. */
    @Test
    void aPackOfOneFieldAnswersOnlyItsField() throws Exception {
        String json = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/test/resources/catalogo-0.20/knowledge-packs.json")), java.nio.charset.StandardCharsets.UTF_8);
        KnowledgePackSpec law = null;
        for (KnowledgePackSpec s : KnowledgePackSpec.parse(json)) if (s.id.startsWith("legislacao")) law = s;
        assertNotNull(law);
        assertFalse(law.cue.isEmpty());
        assertEquals(law.cue, law.meta(1).get("cue"));
        java.util.regex.Pattern cue = java.util.regex.Pattern.compile(law.cue);
        for (String q : Arrays.asList("lei de ohm", "lei de newton", "processo de fotossintese", "meio ambiente", "meia vida", "meiose",
                "guerra civil americana", "braco direito doi", "lado direito do cerebro", "codigo genetico", "quem descobriu o brasil",
                "vale a pena estudar", "qual a capital da australia", "formula da velocidade de escape"))
            assertFalse(cue.matcher(q).find(), "fora do direito: " + q);
        for (String q : Arrays.asList("qual o prazo para desistir de uma compra pela internet", "quantos dias de ferias o empregado tem",
                "o que diz a lei sobre aluguel", "quais os direitos do consumidor", "o que e justa causa", "assinatura do contrato fora do estabelecimento"))
            assertTrue(cue.matcher(q).find(), "pergunta jurídica: " + q);
        String offTopic = "assinatura e recebimento fora do estabelecimento comercial";
        for (boolean withCue : new boolean[] {false, true}) {
            File src = jsonl(true, laws());
            File out = File.createTempFile("leis", ".db");
            out.delete();
            JdbcDb db = new JdbcDb("jdbc:sqlite:" + out.getPath());
            Map<String, String> m = meta(LAW_MAP);
            if (withCue) m.put("cue", law.cue);
            assertTrue(PackBuilder.build(db, Collections.singletonList(src), m, null, () -> false));
            KnowledgePacks packs = new KnowledgePacks();
            packs.add(db);
            assertFalse(packs.search("prazo para o consumidor desistir do contrato", 3).isEmpty(), "pergunta jurídica (cue=" + withCue + ")");
            assertEquals(withCue, packs.search(offTopic, 3).isEmpty(), "fora do tema só some com a trava (cue=" + withCue + ")");
            db.close();
            out.delete();
            src.delete();
        }
    }
}

