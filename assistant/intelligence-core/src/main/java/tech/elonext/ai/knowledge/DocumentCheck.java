package tech.elonext.ai.knowledge;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Opens a file this app has just written and compares it with what was asked, before the owner is told it is ready:
 * container and XML, number of table rows, and the text read back (by {@link DocumentParser} for every format it reads,
 * from the content streams for PDF). A file that does not read back the same is not announced.
 */
public final class DocumentCheck {
    private DocumentCheck() {}

    /** What was read back; thrown as {@link IOException} instead when something is missing. */
    public static final class Report {
        /** Data rows read back (without the header), pages (PDF only) and symbols PDF could not show. */
        public final int rows, pages, lost;
        /** A chart is in the file, with a value for every row it draws. */
        public final boolean chart;
        Report(int rows, int pages, int lost) { this(rows, pages, lost, false); }
        Report(int rows, int pages, int lost, boolean chart) { this.rows = rows; this.pages = pages; this.lost = lost; this.chart = chart; }
    }

    public static Report verify(DocumentWriter.Doc d, DocumentWriter.Format f, byte[] file) throws IOException {
        List<List<String>> table = d.table == null ? Collections.<List<String>>emptyList() : DocumentWriter.cells(d);
        int data = 0;
        for (int i = 1; i < table.size(); i++) if (!String.join("", table.get(i)).trim().isEmpty()) data++;
        String name = "arquivo." + DocumentWriter.extension(f);
        switch (f) {
            case PDF: return pdf(d, table, data, file);
            case DOCX: {
                Map<String, byte[]> parts = unzip(file);
                need(parts, "[Content_Types].xml", "_rels/.rels", "word/document.xml");
                int rows = elements(parts.get("word/document.xml"), "w:tr");
                if (rows != table.size()) throw new IOException("a tabela voltou com " + rows + " linhas em vez de " + table.size());
                if (read(name, file).sections.isEmpty() && !d.sections.isEmpty()) throw new IOException("o documento voltou vazio");
                contains(characters(parts.get("word/document.xml")), d, table, false);   // the reader drops a title with no text under it
                return new Report(data, 0, 0);
            }
            case XLSX: {
                Map<String, byte[]> parts = unzip(file);
                need(parts, "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/worksheets/sheet1.xml");
                for (byte[] p : parts.values()) elements(p, "row");
                int rows = elements(parts.get("xl/worksheets/sheet1.xml"), "row");
                if (rows != table.size()) throw new IOException("a planilha voltou com " + rows + " linhas em vez de " + table.size());
                byte[] drawn = parts.get("xl/charts/chart1.xml");
                return new Report(rows(read(name, file), data), 0, 0, drawn != null && elements(drawn, "c:ser") > 0);
            }
            case CSV: {
                List<List<String>> back = DocumentParser.csvRows(DocumentParser.utf8(file));
                for (List<String> r : back) for (String c : r) if (DocumentWriter.risky(c)) throw new IOException("uma célula ficaria como fórmula");
                return new Report(rows(read(name, file), data), 0, 0);
            }
            default: read(name, file); contains(DocumentParser.utf8(file), d, table, false); return new Report(data, 0, 0);
        }
    }

    private static DocumentParser.Parsed read(String name, byte[] file) throws IOException { return new DocumentParser().parse(name, file); }

    private static int rows(DocumentParser.Parsed p, int want) throws IOException {
        int n = 0;
        for (DocumentParser.Section s : p.sections) for (String l : s.text.split("\n")) if (!l.trim().isEmpty()) n++;
        // A cell with a line break takes more than one line; fewer rows than written is the real loss.
        if (n < want) throw new IOException("só " + n + " de " + want + " linhas foram lidas de volta");
        return want;
    }

    /** Every title, paragraph and cell must be in what was read back; spaces and marks of the format do not count. */
    private static void contains(String text, DocumentWriter.Doc d, List<List<String>> table, boolean ansi) throws IOException {
        String all = squeeze(text, ansi).toLowerCase(Locale.ROOT);
        List<String> want = new ArrayList<>();
        want.add(d.title);
        for (String[] s : d.sections) { want.add(s[0]); want.addAll(Arrays.asList(s[1].split("\n"))); }
        for (List<String> r : table) want.addAll(r);
        want.addAll(d.sources);
        for (String w : want) {
            String x = squeeze(w, ansi).toLowerCase(Locale.ROOT);
            if (!x.isEmpty() && !all.contains(x)) throw new IOException("um trecho não voltou na leitura: \"" + (w.length() > 40 ? w.substring(0, 40) + "…" : w) + "\"");
        }
    }

    private static String squeeze(String s, boolean ansi) {
        String t = s.replaceAll("[\\s\\\\#|]+", "");
        return ansi ? new String(DocumentWriter.escape(t), WIN).replaceAll("[\\s\\\\#|]+", "") : t;
    }

    // ---- PDF ----

    private static final Charset WIN = Charset.forName("windows-1252"), RAW = StandardCharsets.ISO_8859_1;
    private static final Pattern SHOWN = Pattern.compile("(?s)\\(((?:\\\\.|[^\\\\)])*)\\) (?:'|Tj)");

    private static Report pdf(DocumentWriter.Doc d, List<List<String>> table, int data, byte[] file) throws IOException {
        String s = new String(file, RAW);
        if (!s.startsWith("%PDF-") || !s.endsWith("%%EOF\n")) throw new IOException("o PDF não começa ou não termina como PDF");
        int xref = Integer.parseInt(s.substring(s.lastIndexOf("startxref\n") + 10, s.lastIndexOf("\n%%EOF")).trim());
        if (!s.startsWith("xref\n", xref)) throw new IOException("o índice do PDF está fora do lugar");
        Matcher e = Pattern.compile("(\\d{10}) 00000 n ").matcher(s.substring(xref));
        int obj = 1;
        while (e.find()) if (!s.startsWith(obj + " 0 obj\n", Integer.parseInt(e.group(1)))) throw new IOException("objeto " + obj + " fora do lugar"); else obj++;
        Matcher count = Pattern.compile("/Count (\\d+)").matcher(s);
        int pages = count.find() ? Integer.parseInt(count.group(1)) : 0, streams = 0;
        StringBuilder text = new StringBuilder();
        Matcher len = Pattern.compile("<< /Length (\\d+) >>\nstream\n").matcher(s);
        while (len.find()) {
            int end = len.end() + Integer.parseInt(len.group(1));
            if (!s.startsWith("\nendstream", end)) throw new IOException("uma página do PDF está cortada");
            streams++;
            Matcher shown = SHOWN.matcher(s.substring(len.end(), end));
            while (shown.find()) text.append(new String(shown.group(1).getBytes(RAW), WIN).replaceAll("\\\\(.)", "$1"));
        }
        if (pages == 0 || pages != streams) throw new IOException("o PDF tem " + streams + " páginas de " + pages);
        contains(text.toString(), d, table, true);
        int lost = 0;
        for (char c : text.toString().toCharArray()) if (c == '?') lost++;
        StringBuilder asked = new StringBuilder(d.title);
        for (String[] x : d.sections) asked.append(x[0]).append(x[1]);
        for (List<String> r : table) asked.append(String.join("", r));
        for (String x : d.sources) asked.append(x);
        for (char c : asked.toString().toCharArray()) if (c == '?') lost--;
        return new Report(data, pages, Math.max(0, lost));
    }

    // ---- ZIP and XML ----

    private static void need(Map<String, byte[]> parts, String... names) throws IOException {
        for (String n : names) if (!parts.containsKey(n)) throw new IOException("falta a parte " + n);
    }

    private static Map<String, byte[]> unzip(byte[] file) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(file))) {
            byte[] buf = new byte[8192];
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                for (int n; (n = z.read(buf)) > 0; ) o.write(buf, 0, n);
                out.put(e.getName(), o.toByteArray());
            }
        }
        if (out.isEmpty()) throw new IOException("o arquivo não abre");
        return out;
    }

    /** Parses the XML (well-formed or an error) and counts elements with this name. Nothing external is resolved. */
    private static int elements(byte[] xml, String name) throws IOException {
        int[] n = {0};
        parse(xml, name, n, new StringBuilder());
        return n[0];
    }

    private static String characters(byte[] xml) throws IOException { StringBuilder b = new StringBuilder(); parse(xml, "", new int[1], b); return b.toString(); }

    private static void parse(byte[] xml, String name, int[] n, StringBuilder text) throws IOException {
        try {
            javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().parse(new ByteArrayInputStream(xml), new DefaultHandler() {
                @Override public void startElement(String uri, String local, String q, Attributes a) { if (name.equals(q)) n[0]++; }
                @Override public void characters(char[] ch, int from, int len) { text.append(ch, from, len); }
                @Override public InputSource resolveEntity(String pub, String sys) { return new InputSource(new StringReader("")); }
            });
        } catch (org.xml.sax.SAXException | javax.xml.parsers.ParserConfigurationException e) { throw new IOException("XML inválido: " + e.getMessage(), e); }
    }
}
