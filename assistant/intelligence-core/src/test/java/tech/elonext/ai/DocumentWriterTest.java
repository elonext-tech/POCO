package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.DocumentWriter;
import tech.elonext.ai.reasoning.Spreadsheet;
import org.w3c.dom.Document;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class DocumentWriterTest {
    static List<List<String>> rows(String... lines) {
        List<List<String>> out = new ArrayList<>();
        for (String l : lines) out.add(Arrays.asList(l.split("\\|", -1)));
        return out;
    }

    @Test void formulasReferencesAndRanges() {
        Spreadsheet s = Spreadsheet.of(rows(
            "Item|Qtd|Preço|Total",
            "Café|2|10,50|=B2*C2",
            "Pão|5|0,80|=B3*C3",
            "Soma|=SOMA(B2:B3)|=MÉDIA(C2:C3)|=SUM(D2:D3)",
            "Arred|=ARRED(D4/3;2)|=MAX(B2:C3)|=CONT(A1:D3)"));
        assertEquals("21", s.display("D2"));
        assertEquals("4", s.display("D3"));
        assertEquals("7", s.display("B4"));
        assertEquals("5.65", s.display("C4"));
        assertEquals("25", s.display("D4"));
        assertEquals("8.33", s.display("B5"));
        assertEquals("10.5", s.display("C5"));
        assertEquals("6", s.display("D5"), "COUNT conta só células numéricas (texto e fórmulas de texto ficam de fora)");
        assertEquals("ROUND(D4/3,2)", s.englishFormula(4, 1));
        assertEquals("AVERAGE(C2:C3)", s.englishFormula(3, 2));
    }

    @Test void errorsAreCellValuesNotExceptions() {
        Spreadsheet s = Spreadsheet.of(rows("=A2|=1/0|=ZZZ9999+1|=FOO(1)|texto|=E1*2", "=A1|=(1+2|=B1+1|1|||"));
        assertEquals("#CICLO!", s.display("A1"));
        assertEquals("#CICLO!", s.display("A2"));
        assertEquals("#DIV/0!", s.display("B1"));
        assertEquals("#DIV/0!", s.display("C2"), "o erro se propaga para quem depende da célula");
        assertEquals("#ERRO!", s.display("D1"));
        assertEquals("#ERRO!", s.display("F1"), "texto não entra em conta");
        assertEquals("#ERRO!", s.display("B2"));
        assertEquals("0", Spreadsheet.of(rows("=A2+0", "")).display("A1"), "célula vazia vale zero");
    }

    @Test void csvRoundTripWithDelimiterDetection() {
        Spreadsheet s = Spreadsheet.parse("mês;valor\njan;1,5\nfev;2,25\ntotal;=SOMA(B2:B3)\n");
        assertEquals("3.75", s.display("B4"));
        assertEquals("mês,valor\njan,1.5\nfev,2.25\ntotal,3.75\n", s.toCsv());
        Spreadsheet q = Spreadsheet.parse("a,b\n\"x, y\",\"=SUM(1,2)\"\n");
        assertEquals("x, y", q.display("A2"));
        assertEquals("3", q.display("B2"));
        assertThrows(IllegalArgumentException.class, () -> Spreadsheet.of(Collections.nCopies(20_001, Collections.singletonList("1"))));
    }

    static DocumentWriter.Doc sample() {
        return new DocumentWriter.Doc("Relatório de Gastos (março)")
            .section("Resumo", "Gastos do mês com café e pão.\nValores em reais.")
            .table(rows("Item|Total", "Café|=2*10.5", "Pão|4"))
            .source("notas.pdf, p. 2")
            .source("extrato.csv");
    }

    @Test void markdownAndTextKeepTableAndSources() {
        String md = DocumentWriter.markdown(sample());
        assertTrue(md.startsWith("# Relatório de Gastos (março)\n"));
        assertTrue(md.contains("| Item | Total |\n|---|---|\n| Café | 21 |"), md);
        assertTrue(md.contains("## Fontes\n\n1. notas.pdf, p. 2\n2. extrato.csv"));
        String txt = DocumentWriter.text(sample());
        assertTrue(txt.contains("RELATÓRIO DE GASTOS (MARÇO)"));
        assertTrue(txt.contains("Pão   4"), txt);
    }

    @Test void pdfIsWellFormedWithCorrectXrefAndAccents() {
        DocumentWriter.Doc d = sample();
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 120; i++) longText.append("Linha ").append(i).append(" com acentuação e (parênteses).\n");
        d.section("Detalhes", longText.toString());
        byte[] pdf = DocumentWriter.pdf(d);
        String s = new String(pdf, Charset.forName("ISO-8859-1"));
        assertTrue(s.startsWith("%PDF-1.4\n"));
        assertTrue(s.endsWith("%%EOF\n"));
        Matcher count = Pattern.compile("/Count (\\d+)").matcher(s);
        assertTrue(count.find());
        assertTrue(Integer.parseInt(count.group(1)) >= 3, "texto longo ocupa várias páginas");
        int xref = Integer.parseInt(s.substring(s.lastIndexOf("startxref\n") + 10, s.lastIndexOf("\n%%EOF")).trim());
        assertTrue(s.startsWith("xref\n", xref));
        Matcher entry = Pattern.compile("(\\d{10}) 00000 n ").matcher(s.substring(xref));
        int obj = 1;
        while (entry.find()) {
            int off = Integer.parseInt(entry.group(1));
            assertTrue(s.startsWith(obj + " 0 obj\n", off), "objeto " + obj + " no deslocamento declarado");
            obj++;
        }
        assertTrue(obj > 5);
        Matcher len = Pattern.compile("<< /Length (\\d+) >>\nstream\n").matcher(s);
        while (len.find()) assertTrue(s.startsWith("\nendstream", len.end() + Integer.parseInt(len.group(1))), "Length confere com o conteúdo");
        assertTrue(s.contains("(Linha 7 com acentuação e \\(parênteses\\).) '"), "WinAnsi preserva acentos e escapa parênteses");
    }

    static Map<String, byte[]> unzip(byte[] z) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(z))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                out.put(e.getName(), b.toByteArray());
            }
        }
        return out;
    }

    static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    @Test void xlsxKeepsFormulasWithCachedValues() throws Exception {
        Spreadsheet s = Spreadsheet.of(rows("Item|Valor", "A & B|1,5", "C|2", "Total|=SOMA(B2:B3)"));
        Map<String, byte[]> parts = unzip(DocumentWriter.xlsx(s));
        assertEquals(new HashSet<>(Arrays.asList("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml")), parts.keySet());
        for (byte[] p : parts.values()) parse(p);
        String sheet = new String(parts.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8);
        assertTrue(sheet.contains("<c r=\"B4\"><f>SUM(B2:B3)</f><v>3.5</v></c>"), sheet);
        assertTrue(sheet.contains("<c r=\"B2\"><v>1.5</v></c>"));
        assertTrue(sheet.contains("A &amp; B"));
        assertArrayEquals(DocumentWriter.xlsx(s), DocumentWriter.xlsx(s), "mesma entrada, mesmos bytes");
    }

    @Test void docxIsValidXmlWithTableAndSources() throws Exception {
        Map<String, byte[]> parts = unzip(DocumentWriter.docx(sample()));
        assertTrue(parts.containsKey("word/document.xml"));
        Document doc = parse(parts.get("word/document.xml"));
        String ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
        assertEquals(1, doc.getElementsByTagNameNS(ns, "tbl").getLength());
        assertEquals(3, doc.getElementsByTagNameNS(ns, "tr").getLength());
        String all = doc.getDocumentElement().getTextContent();
        assertTrue(all.contains("Relatório de Gastos (março)") && all.contains("1. notas.pdf, p. 2"));
    }
}
