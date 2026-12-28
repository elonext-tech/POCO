package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.DocumentCheck;
import tech.elonext.ai.knowledge.DocumentMaker;
import tech.elonext.ai.knowledge.DocumentParser;
import tech.elonext.ai.knowledge.DocumentWriter;
import tech.elonext.ai.knowledge.DocumentWriter.Format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** IA PRO: planilhas, listas, cronogramas e documentos por pedido, reabertos e conferidos antes do "pronto". */
class DocumentMakerTest {
    static final LocalDate TUESDAY = LocalDate.of(2026, 12, 22);

    static final class Disk implements Intelligence.DocumentSink {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        boolean corrupt;
        @Override public String[] save(String name, String mime, byte[] b) { files.put(name, b); return new String[]{"em Downloads/ELONEXT", name}; }
        @Override public byte[] read(String ref) { return corrupt ? new byte[]{1} : files.get(ref); }
    }

    static List<List<String>> table(String ask) {
        DocumentMaker.Ask a = DocumentMaker.parse(ask, TUESDAY);
        assertNotNull(a, ask);
        assertNotNull(a.doc, ask + " → " + a.question);
        return a.doc.table;
    }

    @Test void spreadsheetFromItemsWithValuesHasATotal() throws IOException {
        List<List<String>> t = table("Faz uma planilha de gastos com mercado 350, luz 120,50 e água 80");
        assertEquals(Arrays.asList(Arrays.asList("Item", "Valor (R$)"), Arrays.asList("Mercado", "350"), Arrays.asList("Luz", "120,50"),
            Arrays.asList("Água", "80"), Arrays.asList("Total", "=SOMA(B2:B4)")), t);
        DocumentMaker.Made m = DocumentMaker.make(DocumentMaker.parse("Faz uma planilha de gastos com mercado 350, luz 120,50 e água 80", TUESDAY).doc, Format.XLSX);
        assertEquals("gastos.xlsx", m.name);
        assertEquals(4, m.check.rows);
        String text = new DocumentParser().parse(m.name, m.bytes).sections.get(0).text;
        assertTrue(text.contains("Item: Água | Valor (R$): 80") && text.contains("Item: Total | Valor (R$): 550.5"), text);
    }

    @Test void recordsColumnsQuantitiesAndPlainLists() {
        assertEquals(Arrays.asList(Arrays.asList("Nome", "Idade", "Cidade"), Arrays.asList("Ana", "20", "Salvador"), Arrays.asList("João", "30", "Recife")),
            table("cria uma tabela com nome, idade e cidade: Ana, 20, Salvador; João, 30, Recife"));
        assertEquals(Arrays.asList(Arrays.asList("Produto", "Preço"), Arrays.asList("Café", "10,50"), Arrays.asList("Pão", "0,80")),
            table("faz uma planilha com\nproduto, preço\nCafé, 10,50\nPão, 0,80"));
        assertEquals(Arrays.asList("Arroz", "2 kg", ""), table("faz uma planilha de compras com 2 kg de arroz, 3 leites e 1 café").get(1));
        List<List<String>> list = table("cria uma lista de convidados em pdf com Ana, Bia e Caio");
        assertEquals(Arrays.asList("3", "Caio", ""), list.get(3));
        assertNull(DocumentMaker.parse("cria uma lista de compras com arroz e feijão", TUESDAY), "lista sem arquivo é da conversa");
        assertTrue(DocumentMaker.parse("faz uma planilha com as colunas data, cliente e valor", TUESDAY).note.contains("não me disse as linhas"));
        assertNotNull(DocumentMaker.parse("faz uma planilha", TUESDAY).question);
    }

    @Test void theFormatIsReadAnywhereInTheRequest() {
        String[][] c = {{"faz uma tabela em pdf com luz 10, água 20", "PDF"}, {"faz uma tabela com luz 10, água 20 em csv", "CSV"}, {"cria um cronograma de estudos de 2 semanas em word", "DOCX"},
            {"cria um cronograma de estudos de 2 semanas", "PDF"}, {"me faz uma planilha em csv com luz 10 e água 20", "CSV"}, {"gera um documento em markdown: Olá mundo", "MARKDOWN"},
            {"transforma isso em PDF", "PDF"}, {"passa essa tabela para o excel", "XLSX"}, {"converte isso pra word", "DOCX"}, {"exporta a resposta em csv", "CSV"}};
        for (String[] x : c) assertEquals(x[1], DocumentMaker.parse(x[0], TUESDAY).format.name(), x[0]);
        for (String no : new String[]{"o que é um pdf?", "como faço uma planilha no excel?", "transforma 10 km em metros", "cria um alarme para 7h", "faz um resumo do livro", "transforma isso em poesia"})
            assertNull(DocumentMaker.parse(no, TUESDAY), no);
    }

    @Test void studyScheduleSpreadsSubjectsWithReviews() throws IOException {
        DocumentMaker.Ask a = DocumentMaker.parse("cria um cronograma de estudos de 4 semanas para matemática, português e história, 2 horas por dia", TUESDAY);
        assertEquals("Cronograma de estudos (4 semanas)", a.doc.title);
        assertNull(a.note);
        List<List<String>> t = a.doc.table;
        assertEquals(21, t.size(), "20 dias de segunda a sexta e o cabeçalho");
        assertEquals(Arrays.asList("1", "28/12/2026", "segunda", "Matemática", "Conteúdo novo e anotações", "2 horas", ""), t.get(1));
        assertEquals("História", t.get(3).get(3));
        assertEquals("Exercícios", t.get(4).get(4));
        assertEquals("Revisão da semana", t.get(5).get(4));
        assertEquals("Revisão geral e simulado", t.get(20).get(4));
        assertEquals("4", t.get(20).get(0));
        DocumentMaker.Made m = DocumentMaker.make(a.doc, Format.PDF);
        assertEquals(20, m.check.rows);
        assertTrue(m.check.pages >= 1);
        assertEquals("cronograma-de-estudos-4-semanas.pdf", m.name);
    }

    @Test void scheduleOptionsAndWhatWasNotSaidStaysBlank() {
        DocumentMaker.Ask a = DocumentMaker.parse("monta um cronograma de treino de 10 dias começando amanhã todo dia", TUESDAY);
        assertEquals(11, a.doc.table.size());
        assertEquals("23/12/2026", a.doc.table.get(1).get(1));
        assertEquals("", a.doc.table.get(1).get(3));
        assertTrue(a.note.contains("Atividade em branco"), a.note);
        assertTrue(DocumentMaker.parse("cria um cronograma de estudos", TUESDAY).note.contains("fiz de 4 semanas"));
        assertNotNull(DocumentMaker.parse("cria um cronograma de estudos de 99 semanas", TUESDAY).question);
    }

    @Test void cellsThatLookLikeFormulasAreNeutralizedInCsvAndXlsx() throws IOException {
        DocumentWriter.Doc d = DocumentMaker.parse("faz uma planilha com nome, obs: =HYPERLINK(\"http://x\"), +cmd|calc; @SUM(A1), -2+3; normal, -5", TUESDAY).doc;
        String csv = new String(DocumentWriter.write(d, Format.CSV), StandardCharsets.UTF_8);
        for (String line : csv.replace("\uFEFF", "").split("\r\n")) for (String cell : line.split(";"))
            assertFalse(cell.replaceAll("^\"", "").matches("[=+@].*|-.*[^0-9].*"), csv);
        assertTrue(csv.contains(";-5"), "número negativo continua número: " + csv);
        assertEquals(3, DocumentCheck.verify(d, Format.CSV, DocumentWriter.write(d, Format.CSV)).rows);
        byte[] x = DocumentWriter.write(d, Format.XLSX);
        DocumentCheck.verify(d, Format.XLSX, x);
        String text = new DocumentParser().parse("a.xlsx", x).sections.get(0).text;
        assertTrue(text.contains("=HYPERLINK"), "o texto aparece como texto: " + text);
        assertFalse(new String(unzip(x, "xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8).contains("<f>"), "nenhuma fórmula veio do texto");
    }

    static byte[] unzip(byte[] z, String name) throws IOException {
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(z))) {
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null; ) if (e.getName().equals(name)) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[4096];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                return o.toByteArray();
            }
        }
        throw new IOException(name);
    }

    @Test void codesKeepTheirZeros() throws IOException {
        DocumentWriter.Doc d = new DocumentWriter.Doc("Códigos").table(Arrays.asList(Arrays.asList("Código", "Qtd"), Arrays.asList("007", "3")));
        assertTrue(new DocumentParser().parse("a.xlsx", DocumentWriter.write(d, Format.XLSX)).sections.get(0).text.contains("Código: 007"));
        assertTrue(new String(DocumentWriter.write(d, Format.CSV), StandardCharsets.UTF_8).contains("007;3"));
    }

    @Test void everyFormatReadsBackWithAccentsAndDamageIsNoticed() throws IOException {
        StringBuilder body = new StringBuilder();
        for (int i = 1; i <= 90; i++) body.append("Parágrafo ").append(i).append(": ação, coração, útil (a|b) \\ fim, com palavras o bastante para passar da largura de uma linha do papel.\n");
        List<List<String>> rows = new ArrayList<>();
        rows.add(Arrays.asList("Nome", "Descrição"));
        for (int i = 1; i <= 70; i++) rows.add(Arrays.asList("Item " + i, i % 7 == 0 ? "Uma descrição comprida que precisa quebrar em mais de uma linha dentro da célula da tabela, com acentuação" : "ok & <certo>"));
        DocumentWriter.Doc d = new DocumentWriter.Doc("Relatório de março").section("Introdução", body.toString()).table(rows).source("notas.pdf, p. 2");
        for (Format f : Format.values()) {
            byte[] b = DocumentWriter.write(d, f);
            assertEquals(70, DocumentCheck.verify(d, f, b).rows, f.name());
            byte[] cut = Arrays.copyOf(b, b.length * 2 / 3);
            assertThrows(IOException.class, () -> DocumentCheck.verify(d, f, cut), f + " cortado");
        }
        DocumentCheck.Report pdf = DocumentCheck.verify(d, Format.PDF, DocumentWriter.write(d, Format.PDF));
        assertTrue(pdf.pages >= 5, "páginas: " + pdf.pages);
        assertEquals(0, pdf.lost);
        DocumentWriter.Doc emoji = new DocumentWriter.Doc("Festa").section("", "Bolo → sim ✓");
        assertEquals(2, DocumentCheck.verify(emoji, Format.PDF, DocumentWriter.write(emoji, Format.PDF)).lost);
    }

    @Test void askedInConversationSavedAndConfirmedOnlyAfterReadingBack() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        Disk disk = new Disk();
        e.ai.setDocumentSink(disk);
        Response r = e.say("faz uma planilha de gastos com mercado 350, luz 120 e internet 99,90");
        assertEquals(Response.Route.TOOL, r.route, r.toString());
        assertTrue(r.text.contains("uma planilha com 4 linhas") && r.text.contains("em Downloads/ELONEXT") && r.text.contains("gastos.xlsx"), r.text);
        assertEquals("document", r.action.get("type"));
        assertTrue(e.say("transforma isso em PDF").text.contains("um PDF de 1 página e uma tabela de 4 linhas"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("gastos.xlsx", "gastos.pdf")), disk.files.keySet());

        disk.corrupt = true;
        Response bad = e.say("faz uma planilha com luz 120 e água 80");
        assertEquals(Response.Route.ERROR, bad.route);
        assertFalse(bad.text.toLowerCase().startsWith("pronto"), bad.text);
    }

    @Test void theLastAnswerBecomesADocument() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        Disk disk = new Disk();
        e.ai.setDocumentSink(disk);
        assertEquals(Response.Route.CLARIFY, e.say("transforma isso em pdf").route, "nada para transformar ainda");
        e.say("todo dia às 7h abre o spotify");
        e.say("quando eu conectar o carregador silencia o som");
        e.say("quais são minhas rotinas");
        Response r = e.say("transforma isso em Word");
        assertEquals(Response.Route.TOOL, r.route, r.toString());
        assertTrue(r.text.contains("documento do Word"), r.text);
        assertEquals(Response.Route.TOOL, e.say("cria um documento chamado Aviso: A reunião mudou para sexta.").route);
        assertTrue(disk.files.containsKey("aviso.pdf"), disk.files.keySet().toString());
    }

    @Test void reportWithoutContentIsNotInvented() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.ai.setDocumentSink(new Disk());
        Response r = e.say("faz um relatório sobre a guilda dos dragões de Zorblax");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.contains("Não encontrei conteúdo"), r.text);
    }
}
