package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import tech.elonext.ai.knowledge.*;
import tech.elonext.ai.vision.RgbImage;

/** Every format against files made here: well formed, damaged and hostile. */
public class DocumentFormatsTest {
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document", XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ODT = "application/vnd.oasis.opendocument.text", EPUB = "application/epub+zip";

    private static DocumentParser.Parsed read(String mime, String title, byte[] data) throws IOException {
        for (String e : new String[] {"docx", "xlsx", "odt", "epub", "xml", "jsonl", "json", "csv", "html", "md", "java"})
            if (DocumentParser.mimeOf("a." + e).equals(mime)) return new DocumentParser().parse(title + "." + e, data);
        throw new AssertionError(mime);
    }

    private static byte[] zip(String... nameAndText) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            for (int i = 0; i < nameAndText.length; i += 2) { z.putNextEntry(new ZipEntry(nameAndText[i])); z.write(nameAndText[i + 1].getBytes(StandardCharsets.UTF_8)); z.closeEntry(); }
        }
        return o.toByteArray();
    }

    private static DocumentParser.Parsed parse(String mime, String text) throws IOException { return read(mime, "arquivo", text.getBytes(StandardCharsets.UTF_8)); }

    private static String all(DocumentParser.Parsed p) {
        StringBuilder b = new StringBuilder();
        for (DocumentParser.Section s : p.sections) b.append(s.heading == null ? "" : "# " + s.heading + "\n").append(s.text).append('\n');
        return b.toString();
    }

    private static String refused(String mime, byte[] data) {
        try { read(mime, "arquivo", data); } catch (IOException e) { return e.getMessage(); }
        throw new AssertionError("aceitou " + mime);
    }

    private static final String ODT_BODY = "<office:document-content xmlns:office=\"urn:o\" xmlns:text=\"urn:t\"><office:body><office:text>"
            + "<text:tracked-changes><text:changed-region><text:deletion><text:p>texto apagado</text:p></text:deletion></text:changed-region></text:tracked-changes>"
            + "<text:h text:outline-level=\"1\">Contrato</text:h><text:p>O aluguel é de<text:s text:c=\"2\"/>R$ 1.500 &amp; vence dia 5.</text:p>"
            + "<text:list><text:list-item><text:p>Primeiro item</text:p></text:list-item></text:list>"
            + "<text:h>Valores</text:h><table:table><table:table-row><table:table-cell><text:p>Água</text:p></table:table-cell><table:table-cell><text:p>R$ 80</text:p></table:table-cell></table:table-row></table:table>"
            + "</office:text></office:body></office:document-content>";

    @Test public void odtHasHeadingsListsAndTables() throws Exception {
        assertEquals(ODT, DocumentParser.mimeOf("Contrato.ODT"));
        DocumentParser.Parsed p = read(ODT, "Contrato", zip("mimetype", ODT, "content.xml", ODT_BODY));
        assertEquals(2, p.sections.size());
        assertEquals("Contrato", p.sections.get(0).heading);
        assertTrue(p.sections.get(0).text.contains("O aluguel é de R$ 1.500 & vence dia 5.\nPrimeiro item"), p.sections.get(0).text);
        assertEquals("Água | R$ 80", p.sections.get(1).text);
        assertFalse(all(p).contains("apagado"));
        assertTrue(refused(ODT, zip("content.xml", "\u0001\u0002cifrado")).contains("senha"));
        assertTrue(refused(ODT, zip("outro.xml", "<a/>")).contains("content.xml"));
    }

    @Test public void jsonLinesKeepTheRecordsAndTolerateABadLine() throws Exception {
        assertEquals("application/x-ndjson", DocumentParser.mimeOf("dados.jsonl"));
        String t = all(parse("application/x-ndjson", "{\"nome\":\"Ana\",\"endereco\":{\"cidade\":\"Recife\"},\"tags\":[\"a\",\"b\"]}\n{quebrada\n\n{\"nome\":\"Beto\",\"itens\":[{\"q\":2}]}\n"));
        assertTrue(t.contains("nome: Ana | endereco.cidade: Recife | tags: a, b"), t);
        assertTrue(t.contains("nome: Beto | itens[1].q: 2"), t);
        assertTrue(t.contains("1 linha não era JSON"), t);
        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= 90; i++) many.append("{\"n\":").append(i).append("}\n");
        assertEquals(3, parse("application/x-ndjson", many.toString()).sections.size());
        assertTrue(all(parse("application/x-ndjson", "isto não é\nnada de JSON\n")).contains("nada de JSON"));
    }

    @Test public void xmlRecordsKeepTheirStructure() throws Exception {
        assertEquals("application/xml", DocumentParser.mimeOf("notas.xml"));
        String t = all(parse("application/xml", "<?xml version=\"1.0\"?><catalogo><livro id=\"7\"><titulo>Dom Casmurro</titulo><autor><nome>Machado</nome></autor></livro><livro id=\"8\"><titulo>Iracema</titulo></livro></catalogo>"));
        assertTrue(t.contains("livro"), t);
        assertTrue(t.contains("id: 7 | titulo: Dom Casmurro | autor.nome: Machado"), t);
        assertTrue(t.contains("id: 8 | titulo: Iracema"), t);
        t = all(parse("application/xml", "<a><b>um</b><c>dois<b>três</a"));   // cut in the middle
        assertTrue(t.contains("um") && t.contains("dois"), t);
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100_000; i++) deep.append("<a>");
        assertTrue(refused("application/xml", deep.toString().getBytes("UTF-8")).contains("aninhados"));
    }

    /** Nothing is fetched and nothing multiplies: a declared entity is never expanded. */
    @Test public void externalEntitiesAndEntityBombsDoNothing() throws Exception {
        File secret = File.createTempFile("segredo", ".txt");
        secret.deleteOnExit();
        try (Writer w = new FileWriter(secret)) { w.write("SENHA-DO-DONO"); }
        String dtd = "<!DOCTYPE x [<!ENTITY fora SYSTEM \"" + secret.toURI() + "\"><!ENTITY a \"kkkkkkkkkk\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\"><!ENTITY % p SYSTEM \"http://exemplo.invalid/x.dtd\"> %p; ]>";
        String[] got = {
            all(parse("application/xml", dtd + "<x><i>visível &fora; &b;</i></x>")),
            all(read(DOCX, "d", zip("word/document.xml", dtd + "<w:document><w:body><w:p><w:r><w:t>visível &fora; &b;</w:t></w:r></w:p></w:body></w:document>"))),
            all(read(ODT, "o", zip("content.xml", dtd + ODT_BODY.replace("Primeiro item", "visível &fora; &b;")))),
            all(read(XLSX, "x", zip("xl/worksheets/sheet1.xml", dtd + "<worksheet><row><c t=\"inlineStr\"><is><t>visível &fora; &b;</t></is></c><c><v>1</v></c></row><row><c><v>2</v></c></row></worksheet>"))),
            all(read(EPUB, "e", zip("a.xhtml", dtd + "<html><body><p>visível &fora; &b;</p></body></html>")))};
        for (String t : got) {
            assertTrue(t.contains("visível"), t);
            assertFalse(t.contains("SENHA") || t.contains("kkkkkkkkkk"), t);
        }
    }

    @Test @Timeout(60) public void zipBombsAreRefused() throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("word/document.xml"));
            byte[] block = new byte[1 << 20];
            Arrays.fill(block, (byte) ' ');
            for (int i = 0; i < 80; i++) z.write(block);
        }
        assertTrue(refused(DOCX, o.toByteArray()).contains("grande demais"));
        o.reset();   // hidden in a picture that is never used
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("word/media/a.png"));
            byte[] block = new byte[1 << 20];
            for (int i = 0; i < 600; i++) z.write(block);
        }
        assertTrue(refused(DOCX, o.toByteArray()).contains("grande demais"));
        String[] many = new String[42_000];
        for (int i = 0; i < many.length; i += 2) { many[i] = "x/" + i; many[i + 1] = ""; }
        assertTrue(refused(EPUB, zip(many)).contains("arquivos demais"));
        // One long shared string repeated by every cell: small file, huge text.
        StringBuilder big = new StringBuilder(), cells = new StringBuilder();
        for (int i = 0; i < 200_000; i++) big.append('x');
        for (int i = 0; i < 1000; i++) cells.append("<row><c t=\"s\"><v>0</v></c></row>");
        assertTrue(refused(XLSX, zip("xl/sharedStrings.xml", "<sst><si><t>" + big + "</t></si></sst>", "xl/worksheets/sheet1.xml", "<worksheet>" + cells + "</worksheet>")).contains("grande demais"));
    }

    @Test public void docxHeadingsAndTables() throws Exception {
        String t = all(read(DOCX, "d", zip("word/document.xml", "<w:document><w:body>"
                + "<w:p><w:pPr><w:pStyle w:val=\"Ttulo1\"/></w:pPr><w:r><w:t>Prazo</w:t></w:r></w:p><w:p><w:r><w:t xml:space=\"preserve\">São </w:t></w:r><w:r><w:t>30 dias.</w:t></w:r><w:del><w:r><w:delText>apagado</w:delText></w:r></w:del></w:p>"
                + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Luz</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>R$ 90</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>")));
        assertEquals("# Prazo\nSão 30 dias.\nLuz | R$ 90\n", t);
        assertTrue(all(read(DOCX, "d", zip("word/document.xml", "<w:document><w:p><w:r><w:t>começo</w:t></w:r></w:p><w:p><w:r><w:t>cort"))).contains("começo\ncort"));
    }

    @Test public void damagedSpreadsheetsDoNotBreak() throws Exception {
        String t = all(read(XLSX, "x", zip("xl/sharedStrings.xml", "<sst><si><t>Nome</t></si><si><r><t>Va</t></r><r><t>lor</t></r></si></sst>",
                "xl/worksheets/sheet1.xml", "<worksheet><sheetData><row><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>"
                + "<row><c r=\"A2\" t=\"s\"><v>99999999999</v></c><c r=\"B2\"><v>12</v></c><c r=\"ZZZZZZ2\"><v>7</v></c><c r=\"XFD2\"/></row><row><c r=\"A3\" t=\"inlineStr\"><is><t>Ana</t></is></c><c r=\"B3\"><f>1+1</f><v>2</v></c></row></sheetData></worksheet>")));
        assertTrue(t.contains("Valor: 12") && t.contains("Nome: Ana") && t.contains("Valor: 2"), t);
        assertTrue(refused(XLSX, zip("xl/worksheets/sheet1.xml", "")).contains("planilha"));
    }

    @Test public void epubFollowsTheReadingOrder() throws Exception {
        String t = all(read(EPUB, "e", zip("OEBPS/z1.xhtml", "<h1>Dois</h1><p>depois</p>", "OEBPS/cap%20a.xhtml".replace("%20", " "), "<h1>Um</h1><p>antes</p>",
                "OEBPS/content.opf", "<package><manifest><item id=\"a\" href=\"cap%20a.xhtml\"/><item id=\"b\" href=\"z1.xhtml\"/></manifest><spine><itemref idref=\"a\"/><itemref idref=\"b\"/><itemref idref=\"sumiu\"/></spine></package>")));
        assertTrue(t.indexOf("antes") >= 0 && t.indexOf("antes") < t.indexOf("depois"), t);
    }

    @Test public void csvSurvivesAnOpenQuoteAndOldEncoding() throws Exception {
        String t = all(read("text/csv", "c", "Nome;Preço\n\"Café; forte\";10\nMonitor 24\" LG;900\n\"aberta;5\nPão;1\n".getBytes(Charset.forName("windows-1252"))));
        assertTrue(t.contains("Preço: 10") && t.contains("Café; forte"), t);
        assertTrue(t.contains("Monitor 24\" LG") && t.contains("Preço: 900"), t);
        assertTrue(t.contains("Pão") && t.contains("Preço: 1"), t);
    }

    @Test @Timeout(20) public void brokenHtmlKeepsItsTextInLinearTime() throws Exception {
        String t = all(parse("text/html", "<html><head><title>x</title><style>p{color:red}</style><script>var a='<p>não é texto</p>';</script></head><h1>Título</h1><p>1 &lt; 2 e 3 < 4<br>fim &naoexiste; <b>negrito<p>último"));
        assertTrue(t.contains("# Título") && t.contains("1 < 2 e 3 < 4\nfim &naoexiste; negrito") && t.contains("último"), t);
        assertFalse(t.contains("color") || t.contains("não é texto"), t);
        StringBuilder hostile = new StringBuilder("<p>começo</p>");
        for (int i = 0; i < 300_000; i++) hostile.append("<!-").append("<h1").append(" a=");
        parse("text/html", hostile.toString());
        StringBuilder open = new StringBuilder("<p>começo</p>");
        for (int i = 0; i < 300_000; i++) open.append("<h1>a");
        assertTrue(all(parse("text/html", open.toString())).contains("começo"));
    }

    @Test public void truncatedOrRandomFilesFailWithAReasonOrGiveText() throws Exception {
        byte[] ok = zip("content.xml", ODT_BODY, "word/document.xml", "<w:t>oi</w:t>", "xl/worksheets/sheet1.xml", "<row><c><v>1</v></c></row>", "a.xhtml", "<p>oi</p>");
        Random r = new Random(7);
        for (String mime : new String[] {ODT, DOCX, XLSX, EPUB, "application/xml", "text/html", "text/csv", "application/json", "application/x-ndjson", "text/markdown", "text/x-code"})
            for (int k = 0; k < 120; k++) {
                byte[] d = k % 3 == 0 ? Arrays.copyOf(ok, r.nextInt(ok.length)) : ok.clone();
                if (k % 3 == 1) for (int j = 0; j < 12; j++) d[r.nextInt(d.length)] = (byte) r.nextInt();
                if (k % 3 == 2) { d = new byte[r.nextInt(3000)]; for (int j = 0; j < d.length; j++) d[j] = (byte) "<>&;\"'/=![]-{}:,\nab ".charAt(r.nextInt(20)); }
                try { read(mime, "f", d); } catch (IOException e) { assertNotNull(e.getMessage()); }
            }
    }

    @Test public void aDamagedPdfPageDoesNotCostTheOthers() throws Exception {
        PageSource pages = new PageSource() {
            public int pageCount() { return 3; }
            public String text(int i) throws IOException { if (i == 1) throw new IOException("xref"); return "Texto próprio da página número " + (i + 1) + " do contrato de aluguel."; }
            public RgbImage render(int i, long max) { throw new IllegalStateException(); }
            public void close() { }
        };
        PageReader.Result r = new PageReader(null, 1000).read("c", "application/pdf", pages, null, null);
        assertEquals(2, r.parsed.sections.size());
        assertEquals(Integer.valueOf(3), r.parsed.sections.get(1).page);
        assertEquals(1, r.stats.skipped);
        assertTrue(r.stats.warnings.get(0).contains("página 2"));
    }
}
