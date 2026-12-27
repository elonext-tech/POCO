package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.DocumentWriter;
import tech.elonext.ai.reasoning.Spreadsheet;

/**
 * Capability 113: the files the app writes are opened by real, independent readers on the host
 * (poppler's pdftotext, pypdf, python-docx, openpyxl and LibreOffice headless), not only by our own parser.
 * Runs whenever those tools are on the PATH (skipped otherwise):
 *   ./gradlew :intelligence-core:test --tests '*DocumentReadersIT'
 */
class DocumentReadersIT {
    private static String run(File dir, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).start();
        byte[] out = readAll(p.getInputStream());
        assertTrue(p.waitFor(180, TimeUnit.SECONDS), "tempo esgotado: " + cmd[0]);
        String s = new String(out, StandardCharsets.UTF_8);
        assertEquals(0, p.exitValue(), Arrays.toString(cmd) + "\n" + s);
        return s;
    }

    private static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        return b.toByteArray();
    }

    private static boolean onPath(String tool) {
        for (String d : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator)) if (new File(d, tool).canExecute()) return true;
        return false;
    }

    private static boolean probe(String code) {
        try {
            Process p = new ProcessBuilder("python3", "-I", "-c", code).redirectErrorStream(true).start();
            readAll(p.getInputStream());
            return p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @Test void independentReadersOpenPdfDocxXlsx() throws Exception {
        for (String tool : new String[] {"pdftotext", "soffice", "python3"}) Assumptions.assumeTrue(onPath(tool), "leitor ausente: " + tool);
        Assumptions.assumeTrue(probe("import pypdf,docx,openpyxl"), "módulos Python pypdf, python-docx e openpyxl ausentes");
        File dir = Files.createTempDirectory("elx-readers").toFile();
        List<List<String>> table = new ArrayList<>();
        for (String line : new String[] {"Item|Total", "Café|=2*10.5", "Pão|4"}) table.add(Arrays.asList(line.split("\\|")));
        DocumentWriter.Doc d = new DocumentWriter.Doc("Relatório de Gastos (março)")
            .section("Resumo", "Gastos do mês com café e pão.\nValores em reais.")
            .table(table).source("notas.pdf, p. 2");
        StringBuilder longText = new StringBuilder();
        for (int i = 1; i <= 120; i++) longText.append("Linha ").append(i).append(" do relatório com acentuação: ação, maçã.\n");
        d.section("Detalhes", longText.toString());
        Files.write(new File(dir, "r.pdf").toPath(), DocumentWriter.pdf(d));
        Files.write(new File(dir, "r.docx").toPath(), DocumentWriter.docx(d));
        List<List<String>> rows = new ArrayList<>();
        for (String line : new String[] {"Item|Valor", "A & B|1,5", "C|2", "Total|=SOMA(B2:B3)"}) rows.add(Arrays.asList(line.split("\\|")));
        Files.write(new File(dir, "r.xlsx").toPath(), DocumentWriter.xlsx(Spreadsheet.of(rows)));

        String pdf = run(dir, "pdftotext", "-layout", "r.pdf", "-");
        assertTrue(pdf.contains("Relatório de Gastos (março)") && pdf.contains("Linha 120") && pdf.contains("maçã"), pdf);
        String py = run(dir, "python3", "-I", "-c",
            "import sys,pypdf,docx,openpyxl\n"
            + "r=pypdf.PdfReader('r.pdf'); print('pdf_pages',len(r.pages))\n"
            + "d=docx.Document('r.docx'); print('docx_tables',len(d.tables)); print('docx_cell',d.tables[0].cell(1,0).text)\n"
            + "print('docx_text','Gastos do m' in '\\n'.join(p.text for p in d.paragraphs))\n"
            + "print('docx_styles',d.paragraphs[0].style.name,'|',d.paragraphs[1].style.name)\n"
            + "w=openpyxl.load_workbook('r.xlsx'); s=w.active; print('xlsx_formula',s['B4'].value)\n"
            + "v=openpyxl.load_workbook('r.xlsx',data_only=True).active; print('xlsx_cached',v['B4'].value, v['A2'].value)\n");
        assertTrue(py.contains("docx_tables 1") && py.contains("docx_cell Café") && py.contains("docx_text True") && py.contains("docx_styles Title | Heading 1"), py);
        assertTrue(!py.contains("Warning"), "leitor avisou sobre o arquivo: " + py);
        assertTrue(py.contains("xlsx_formula =SUM(B2:B3)") && py.contains("xlsx_cached 3.5 A & B"), py);
        int pages = Integer.parseInt(py.replaceAll("(?s).*pdf_pages (\\d+).*", "$1"));
        assertTrue(pages >= 2, py);
        // LibreOffice recalculates the sheet and converts the Word file: both must open without repair.
        run(dir, "soffice", "--headless", "-env:UserInstallation=file://" + new File(dir, "lo").getAbsolutePath(),
            "--convert-to", "csv", "--outdir", dir.getAbsolutePath(), "r.xlsx");
        String csv = new String(Files.readAllBytes(new File(dir, "r.csv").toPath()), StandardCharsets.UTF_8);
        assertTrue(csv.contains("Total,3.5"), csv);
        run(dir, "soffice", "--headless", "-env:UserInstallation=file://" + new File(dir, "lo").getAbsolutePath(),
            "--convert-to", "txt:Text (encoded):UTF8", "--outdir", dir.getAbsolutePath(), "r.docx");
        String txt = new String(Files.readAllBytes(new File(dir, "r.txt").toPath()), StandardCharsets.UTF_8);
        assertTrue(txt.contains("Relatório de Gastos") && txt.contains("notas.pdf, p. 2"), txt);
        System.out.println("Leitores independentes: PDF " + pages + " páginas (pdftotext, pypdf), DOCX (python-docx, LibreOffice), XLSX (openpyxl, LibreOffice recalculou Total=3,5)");
    }
}
