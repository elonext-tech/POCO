package tech.elonext.ai.knowledge;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/**
 * Text extraction for the offline library, in pure Java (no extra libraries): TXT, Markdown, HTML,
 * JSON, JSON Lines, XML, CSV, source code, DOCX, ODT, XLSX and EPUB (XHTML in ZIP). PDF and images are paged
 * sources read by {@link PageReader} (text layer first, OCR where it is missing), so they are refused
 * here with that reason. Inputs are bounded: a document is data, never instructions, and oversized or
 * zip-bomb files are refused. Markup is read by {@link Markup}, which resolves no entity and fetches nothing.
 */
public final class DocumentParser {
    public static final long MAX_BYTES = 64L * 1024 * 1024;
    /** Of the parts that are read; of everything the container inflates, pictures included; entries; and text produced. */
    private static final long MAX_UNZIPPED = 64L << 20, MAX_INFLATED = 512L << 20;
    private static final int MAX_ENTRIES = 20_000, MAX_TEXT = 32 << 20;

    public static final class Section {
        public final String heading; public final String text; public final Integer page;
        public Section(String h, String t, Integer p) { heading = h; text = t; page = p; }
    }

    public static final class Parsed {
        public final String title, mime; public final List<Section> sections;
        public Parsed(String title, String mime, List<Section> s) { this.title = title; this.mime = mime; sections = s; }
    }

    private static final String ODT = "application/vnd.oasis.opendocument.text";

    public static String mimeOf(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".md") || n.endsWith(".markdown")) return "text/markdown";
        if (n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".xhtml")) return "text/html";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".jsonl") || n.endsWith(".ndjson")) return "application/x-ndjson";
        if (n.endsWith(".xml")) return "application/xml";
        if (n.endsWith(".odt")) return ODT;
        if (n.endsWith(".csv") || n.endsWith(".tsv")) return "text/csv";
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".epub")) return "application/epub+zip";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.matches(".*\\.(png|jpe?g|webp|bmp)$")) return "image/*";
        if (n.matches(".*\\.(java|kt|c|cc|cpp|h|hpp|py|js|ts|go|rs|sh|gradle|yml|yaml|toml|sql)$")) return "text/x-code";
        return "text/plain";
    }

    public Parsed parse(String name, byte[] data) throws IOException {
        if (data.length > MAX_BYTES) throw new IOException("arquivo maior que 64 MB");
        String mime = mimeOf(name);
        String title = name.replaceAll("^.*[/\\\\]", "").replaceAll("\\.[^.]+$", "");
        checkContainer(mime, data);
        try { return read(mime, title, data); }
        catch (RuntimeException | StackOverflowError e) { throw new IOException("arquivo danificado: não consegui ler \"" + title + "\"", e); }
    }

    private static Parsed read(String mime, String title, byte[] data) throws IOException {
        switch (mime) {
            case "application/pdf": throw new IOException("PDF é lido página a página (PageReader: texto próprio e OCR)");
            case "image/*": throw new IOException("imagens são lidas pelo OCR (PageReader)");
            case "text/markdown": return new Parsed(title, mime, markdown(utf8(data)));
            case "text/html": return new Parsed(title, mime, html(utf8(data)));
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document": return new Parsed(title, mime, docx(data));
            case ODT: return new Parsed(title, mime, odt(data));
            case "application/xml": return new Parsed(title, mime, xml(utf8(data)));
            case "application/x-ndjson": return new Parsed(title, mime, jsonLines(utf8(data)));
            case "application/epub+zip": return new Parsed(title, mime, epub(data));
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": return new Parsed(title, mime, xlsx(data));
            case "text/csv": return new Parsed(title, mime, csv(utf8(data)));
            default: return new Parsed(title, mime, plain(utf8(data)));
        }
    }

    /**
     * A file must be what its name says: Office/EPUB files are ZIP containers, text formats carry no binary
     * control bytes. A renamed executable or archive is refused instead of being parsed as something else.
     */
    static void checkContainer(String mime, byte[] data) throws IOException {
        boolean zip = data.length >= 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4;
        boolean wantsZip = mime.startsWith("application/vnd.openxmlformats") || mime.equals(ODT) || mime.equals("application/epub+zip");
        if (wantsZip && !zip) throw new IOException("o arquivo não é o que a extensão diz (esperado um contêiner ZIP)");
        boolean utf16 = data.length >= 2 && ((data[0] == (byte) 0xFF && data[1] == (byte) 0xFE) || (data[0] == (byte) 0xFE && data[1] == (byte) 0xFF));
        if (!wantsZip && !utf16 && !mime.equals("application/pdf") && !mime.equals("image/*")) {
            if (zip || (data.length >= 4 && data[0] == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F')
                    || (data.length >= 2 && data[0] == 'M' && data[1] == 'Z'))
                throw new IOException("arquivo binário com extensão de texto: recusado");
            int bad = 0, n = Math.min(data.length, 65536);
            for (int i = 0; i < n; i++) { int b = data[i] & 0xff; if (b == 0 || (b < 9) || (b > 13 && b < 32 && b != 27)) bad++; }
            if (n > 0 && bad > n / 100 + 2) throw new IOException("arquivo de texto com bytes binários: recusado");
        }
    }

    static String utf8(byte[] d) {
        if (d.length >= 2 && d[0] == (byte) 0xFF && d[1] == (byte) 0xFE) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16LE);
        if (d.length >= 2 && d[0] == (byte) 0xFE && d[1] == (byte) 0xFF) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16BE);
        String s;
        try { s = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(d)).toString(); }
        catch (java.nio.charset.CharacterCodingException e) { s = new String(d, java.nio.charset.Charset.forName("windows-1252")); }   // older Brazilian spreadsheets and texts
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    static List<Section> plain(String s) {
        List<Section> out = new ArrayList<>();
        out.add(new Section(null, s.replace("\r\n", "\n"), null));
        return out;
    }

    public static List<Section> markdown(String s) {
        List<Section> out = new ArrayList<>();
        String heading = null;
        StringBuilder b = new StringBuilder();
        for (String line : s.replace("\r\n", "\n").split("\n")) {
            Matcher m = Pattern.compile("^#{1,6}\\s+(.*)$").matcher(line);
            if (m.matches()) {
                if (b.toString().trim().length() > 0) out.add(new Section(heading, b.toString().trim(), null));
                heading = m.group(1).trim();
                b.setLength(0);
            } else b.append(line).append('\n');
        }
        if (b.toString().trim().length() > 0) out.add(new Section(heading, b.toString().trim(), null));
        return out;
    }

    private static final Set<String> BREAKS = new HashSet<>(Arrays.asList("br", "p", "div", "li", "tr", "h4", "h5", "h6", "ul", "ol", "table", "section", "article", "blockquote", "pre", "dt", "dd"));
    private static final Set<String> RAW = new HashSet<>(Arrays.asList("script", "style", "title", "template", "noscript"));

    static List<Section> html(String html) {
        List<Section> out = new ArrayList<>();
        Markup m = new Markup(html);
        String heading = null;
        StringBuilder b = new StringBuilder(), h = null;
        while (m.next()) {
            if (m.kind == Markup.Kind.TEXT) { (h == null ? b : h).append(m.text); continue; }
            String n = m.name.toLowerCase(Locale.ROOT);
            if (m.kind == Markup.Kind.OPEN && RAW.contains(n)) { m.skipRaw(n); continue; }
            if (n.matches("h[1-3]")) {
                if (m.kind == Markup.Kind.OPEN) { add(out, heading, tidy(b)); b.setLength(0); h = new StringBuilder(); }
                else if (h != null) { heading = tidy(h).replace('\n', ' '); if (heading.isEmpty()) heading = null; h = null; }
            } else if (n.equals("td") || n.equals("th")) { if (m.kind == Markup.Kind.CLOSE) (h == null ? b : h).append(' '); }
            else (h == null ? b : h).append(BREAKS.contains(n) ? '\n' : ' ');
            if (h != null && h.length() > 2000) { b.append(h); h = null; }   // a heading never closed is ordinary text
        }
        if (h != null) b.append(h);
        add(out, heading, tidy(b));
        return out;
    }

    private static String tidy(CharSequence s) {
        return s.toString().replace('\u00A0', ' ').replaceAll("[ \\t\\r]+", " ").replaceAll(" *\\n[ \\n]*\\n *", "\n\n").replaceAll(" *\\n *", "\n").replaceAll(" +([.,;:!?])", "$1").trim();
    }

    private static void add(List<Section> out, String heading, String text) { if (!text.isEmpty()) out.add(new Section(heading, text, null)); }

    /** Delimiter of a CSV/TSV file: the one (comma, semicolon, tab) that splits the first line into most fields. */
    static char delimiter(String firstLine) {
        char best = ',';
        int most = 0;
        for (char c : new char[] {',', ';', '\t'}) {
            int n = splitCsvLine(firstLine, c).size();
            if (n > most) { most = n; best = c; }
        }
        return best;
    }

    /** RFC 4180 fields of one record (quotes, doubled quotes, delimiters inside quotes). */
    static List<String> splitCsvLine(String line, char delim) {
        List<String> out = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (q) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { f.append('"'); i++; }
                else if (c == '"') q = false;
                else f.append(c);
            } else if (c == '"') q = true;
            else if (c == delim) { out.add(f.toString().trim()); f.setLength(0); }
            else f.append(c);
        }
        out.add(f.toString().trim());
        return out;
    }

    /** A quoted field longer than this has a quote that was never closed. */
    private static final int MAX_FIELD = 64 * 1024;

    /**
     * Records of a CSV text; a quoted field may span lines. A quote counts only at the start of a field, and one that is
     * never closed is taken as an ordinary character, so a damaged line does not swallow the rest of the file.
     */
    static List<List<String>> csvRows(String s) {
        String t = s.replace("\r\n", "\n").replace('\r', '\n');
        int nl = t.indexOf('\n');
        char d = delimiter(nl < 0 ? t : t.substring(0, nl));
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < t.length(); ) {
            List<String> row = new ArrayList<>();
            boolean end = false, any = false;
            while (!end) {
                int start = i, close = -1;
                while (start < t.length() && t.charAt(start) == ' ') start++;
                StringBuilder f = new StringBuilder();
                if (start < t.length() && t.charAt(start) == '"') {
                    for (int k = start + 1; k < t.length() && k - start <= MAX_FIELD; k++) {
                        char c = t.charAt(k);
                        if (c != '"') f.append(c);
                        else if (k + 1 < t.length() && t.charAt(k + 1) == '"') { f.append('"'); k++; }
                        else { close = k; break; }
                    }
                    if (close < 0) f.setLength(0); else i = close + 1;
                }
                while (i < t.length() && t.charAt(i) != d && t.charAt(i) != '\n') f.append(t.charAt(i++));
                String v = f.toString().trim();
                any |= !v.isEmpty();
                row.add(v);
                end = i >= t.length() || t.charAt(i) == '\n';
                i++;
            }
            if (any) rows.add(row);
        }
        return rows;
    }

    static List<Section> csv(String s) throws IOException { return table(null, csvRows(s)); }

    /** Rows as "column: value" lines (40 rows per section) so each chunk keeps the header with its values. */
    static List<Section> table(String name, List<List<String>> rows) throws IOException {
        List<Section> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        List<String> header = rows.get(0);
        StringBuilder b = new StringBuilder();
        int first = 1;
        long total = 0;
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            StringBuilder line = new StringBuilder();
            for (int c = 0; c < r.size(); c++) {
                if (r.get(c).isEmpty()) continue;
                if (line.length() > 0) line.append(" | ");
                String h = c < header.size() && !header.get(c).isEmpty() ? header.get(c) : "coluna " + (c + 1);
                line.append(h).append(": ").append(r.get(c));
            }
            if ((total += line.length()) > MAX_TEXT) throw new IOException("tabela grande demais");
            if (line.length() > 0) b.append(line).append('\n');
            if (i % 40 == 0) { out.add(new Section(label(name, first, i), b.toString(), null)); b.setLength(0); first = i + 1; }
        }
        if (b.length() > 0) out.add(new Section(rows.size() > 41 || name != null ? label(name, first, rows.size() - 1) : null, b.toString(), null));
        return out;
    }

    static String label(String sheet, int from, int to) {
        return (sheet == null ? "" : sheet + ", ") + "linhas " + from + "–" + to;
    }

    private static Map<String, byte[]> unzip(byte[] data, Pattern want) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0, inflated = 0;
        int entries = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = z.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("contêiner com arquivos demais: recusado");
                boolean keep = !e.isDirectory() && !e.getName().contains("..") && want.matcher(e.getName()).matches();
                ByteArrayOutputStream o = keep ? new ByteArrayOutputStream() : null;
                int n;
                while ((n = z.read(buf)) > 0) {   // entries that are not wanted are inflated too, so they count
                    if ((inflated += n) > MAX_INFLATED || keep && (total += n) > MAX_UNZIPPED) throw new IOException("conteúdo compactado grande demais: recusado");
                    if (keep) o.write(buf, 0, n);
                }
                if (keep) files.putIfAbsent(e.getName(), o.toByteArray());
            }
        } catch (ZipException e) {
            throw new IOException("contêiner danificado ou protegido por senha", e);
        } catch (EOFException e) {
            throw new IOException("contêiner incompleto", e);
        }
        return files;
    }

    private static final Pattern HEADING_STYLE = Pattern.compile("(?i)(heading|t[ií]?tulo|title).*");

    /** Paragraphs under their headings; a table row becomes one line with its cells. Deleted (tracked) text is not read. */
    static List<Section> docx(byte[] data) throws IOException {
        byte[] doc = unzip(data, Pattern.compile("word/document\\.xml")).get("word/document.xml");
        if (doc == null) throw new IOException("DOCX sem word/document.xml");
        List<Section> out = new ArrayList<>();
        Markup m = new Markup(utf8(doc));
        String heading = null;
        StringBuilder b = new StringBuilder(), line = new StringBuilder();
        boolean title = false, inText = false;
        int cells = 0;
        while (m.next()) {
            if (m.kind == Markup.Kind.TEXT) { if (inText) line.append(m.text); continue; }
            switch (m.name) {
                case "w:t": inText = m.kind == Markup.Kind.OPEN; break;
                case "w:tab": case "w:br": case "w:cr": if (m.open()) line.append(m.name.equals("w:tab") ? '\t' : ' '); break;
                case "w:pStyle": if (m.open()) { String v = m.attr("w:val"); title = v != null && HEADING_STYLE.matcher(v).matches(); } break;
                case "mc:Fallback": if (m.kind == Markup.Kind.OPEN) m.skipElement(); break;   // a second copy of the same content
                case "w:tc": if (m.kind == Markup.Kind.OPEN) cells++; else { cells--; line.append(" | "); } break;
                case "w:tr": if (m.kind == Markup.Kind.CLOSE) { paragraph(b, line); } break;
                case "w:p":
                    inText = false;
                    if (m.kind != Markup.Kind.CLOSE) { if (cells == 0) title = false; break; }
                    if (cells > 0) { line.append(' '); break; }
                    if (title && line.toString().trim().length() > 0) { add(out, heading, b.toString().trim()); b.setLength(0); heading = line.toString().trim(); line.setLength(0); }
                    else paragraph(b, line);
                    title = false;
                    break;
                default:
            }
        }
        paragraph(b, line);
        add(out, heading, b.toString().trim());
        return out;
    }

    /** Ends a line of the document: table cells separated by " | ", nothing for an empty one. */
    private static void paragraph(StringBuilder b, StringBuilder line) {
        String t = line.toString().replaceAll("(?:\\s*\\|\\s*)+$", "").replaceAll(" +", " ").trim();
        line.setLength(0);
        if (!t.isEmpty()) b.append(t).append('\n');
    }

    /** OpenDocument text: content.xml, with headings, lists and table rows. Tracked changes and comments are not read. */
    static List<Section> odt(byte[] data) throws IOException {
        byte[] doc = unzip(data, Pattern.compile("content\\.xml")).get("content.xml");
        if (doc == null) throw new IOException("ODT sem content.xml");
        String xml = utf8(doc);
        if (xml.indexOf("<office:") < 0) throw new IOException("o ODT está protegido por senha ou danificado");
        List<Section> out = new ArrayList<>();
        Markup m = new Markup(xml);
        String heading = null;
        StringBuilder b = new StringBuilder(), line = new StringBuilder();
        int inText = 0, cells = 0;
        while (m.next()) {
            if (m.kind == Markup.Kind.TEXT) { if (inText > 0) line.append(m.text.replaceAll("\\s+", " ")); continue; }
            switch (m.name) {
                case "text:tracked-changes": case "office:annotation": case "text:note-citation": if (m.kind == Markup.Kind.OPEN) m.skipElement(); break;
                case "text:s": if (m.open()) line.append(' '); break;
                case "text:tab": case "text:line-break": if (m.open()) line.append(m.name.equals("text:tab") ? '\t' : ' '); break;
                case "table:table-cell": if (m.kind == Markup.Kind.OPEN) cells++; else if (m.kind == Markup.Kind.CLOSE) { cells--; line.append(" | "); } break;
                case "table:table-row": if (m.kind == Markup.Kind.CLOSE) paragraph(b, line); break;
                case "text:h": case "text:p":
                    if (m.kind == Markup.Kind.OPEN) inText++;
                    else if (m.kind == Markup.Kind.CLOSE) {
                        inText = Math.max(0, inText - 1);
                        if (cells > 0) { line.append(' '); break; }
                        if (m.name.equals("text:h") && line.toString().trim().length() > 0) { add(out, heading, b.toString().trim()); b.setLength(0); heading = line.toString().replaceAll("\\s+", " ").trim(); line.setLength(0); }
                        else paragraph(b, line);
                    }
                    break;
                default:
            }
        }
        paragraph(b, line);
        add(out, heading, b.toString().trim());
        return out;
    }

    /** The chapters in the reading order of the package file; in the order of the container when it has none. */
    static List<Section> epub(byte[] data) throws IOException {
        Map<String, byte[]> f = unzip(data, Pattern.compile("(?i).*\\.(x?html?|opf)"));
        LinkedHashSet<String> order = new LinkedHashSet<>();
        for (String k : f.keySet()) if (k.toLowerCase(Locale.ROOT).endsWith(".opf")) {
            String base = k.substring(0, k.lastIndexOf('/') + 1);
            Map<String, String> href = new HashMap<>();
            Markup m = new Markup(utf8(f.get(k)));
            while (m.next()) {
                if (!m.open()) continue;
                String n = m.name.substring(m.name.indexOf(':') + 1);
                if (n.equals("item") && m.attr("id") != null && m.attr("href") != null) href.put(m.attr("id"), base + percent(m.attr("href").replaceFirst("#.*", "")));
                else if (n.equals("itemref") && href.containsKey(String.valueOf(m.attr("idref")))) order.add(href.get(m.attr("idref")));
            }
            break;
        }
        order.retainAll(f.keySet());
        if (order.isEmpty()) for (String k : f.keySet()) if (!k.toLowerCase(Locale.ROOT).endsWith(".opf")) order.add(k);
        List<Section> out = new ArrayList<>();
        for (String k : order) out.addAll(html(utf8(f.get(k))));
        return out;
    }

    private static String percent(String s) {
        try { return s.indexOf('%') < 0 ? s : java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); }
        catch (IllegalArgumentException | UnsupportedEncodingException e) { return s; }
    }

    /** One object per line, each as a "field: value" line. Lines that are not JSON are counted; a file mostly of them is plain text. */
    static List<Section> jsonLines(String s) throws IOException {
        List<String> lines = new ArrayList<>();
        int bad = 0;
        for (String l : s.split("\r?\n")) {
            if (l.trim().isEmpty()) continue;
            try { StringBuilder b = new StringBuilder(); flatten("", tech.elonext.ai.util.Json.parse(l), b); lines.add(b.toString()); }
            catch (IllegalArgumentException e) { bad++; }
        }
        if (lines.isEmpty() || bad > lines.size()) return plain(s);
        List<Section> out = groups(null, lines);
        if (bad > 0) out.add(new Section("Leitura", (bad == 1 ? "1 linha não era JSON válido e não foi lida." : bad + " linhas não eram JSON válido e não foram lidas."), null));
        return out;
    }

    private static void flatten(String path, Object v, StringBuilder b) {
        if (v instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) flatten(path.isEmpty() ? String.valueOf(e.getKey()) : path + "." + e.getKey(), e.getValue(), b);
        else if (v instanceof List && !plainList((List<?>) v)) { int i = 0; for (Object o : (List<?>) v) flatten(path + "[" + (++i) + "]", o, b); }
        else if (v != null) {
            if (b.length() > 0) b.append(" | ");
            String t = v instanceof List ? v.toString().replaceAll("^\\[|\\]$", "") : String.valueOf(v);
            b.append(path.isEmpty() ? "" : path + ": ").append(t);
        }
    }

    private static boolean plainList(List<?> l) { for (Object o : l) if (o instanceof Map || o instanceof List) return false; return true; }

    /** Lines in sections of 40, labelled with their numbers, like the rows of a table. */
    private static List<Section> groups(String name, List<String> lines) {
        List<Section> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i += 40) {
            int to = Math.min(lines.size(), i + 40);
            out.add(new Section(name == null && lines.size() <= 40 ? null : label(name, i + 1, to).replace("linhas", name == null ? "linhas" : "itens"), String.join("\n", lines.subList(i, to)), null));
        }
        return out;
    }

    /**
     * XML data: each child of the root is a record, written as "element: value" with nested names and attributes, in
     * sections named after the element. A file without elements is kept as plain text.
     */
    static List<Section> xml(String s) throws IOException {
        List<Section> out = new ArrayList<>();
        Markup m = new Markup(s);
        Deque<String> path = new ArrayDeque<>();
        String record = null;
        List<String> lines = new ArrayList<>();
        StringBuilder b = new StringBuilder(), text = new StringBuilder();
        long total = 0;
        boolean elements = false;
        for (boolean more = m.next(); ; more = m.next()) {
            if (more && m.kind == Markup.Kind.TEXT) { text.append(m.text); continue; }
            value(b, path, "", text.toString());
            text.setLength(0);
            if (more && m.open()) {
                elements = true;
                if (path.size() == 1) {   // a record begins
                    if (!m.name.equals(record) && !lines.isEmpty()) { out.addAll(groups(record, lines)); lines.clear(); }
                    record = m.name;
                }
                if (path.size() >= 200) throw new IOException("XML com elementos aninhados demais");
                path.addLast(m.name);
                for (Map.Entry<String, String> a : m.attributes().entrySet()) if (!a.getKey().startsWith("xmlns")) value(b, path, a.getKey(), a.getValue());
            }
            if (!more || m.kind == Markup.Kind.EMPTY || m.kind == Markup.Kind.CLOSE && path.contains(m.name)) {
                if (more) while (!path.pollLast().equals(m.name)) { /* elements left open inside the one that ends */ }
                if ((!more || path.size() <= 1) && b.length() > 0) { if ((total += b.length()) > MAX_TEXT) throw new IOException("XML grande demais"); lines.add(b.toString()); b.setLength(0); }
            }
            if (!more) break;
        }
        if (!elements) return plain(s);
        if (!lines.isEmpty()) out.addAll(groups(record, lines));
        return out;
    }

    private static void value(StringBuilder b, Deque<String> path, String attribute, String raw) {
        String v = raw.replaceAll("\\s+", " ").trim();
        if (v.isEmpty()) return;
        if (b.length() > 0) b.append(" | ");
        int i = 0;
        StringBuilder p = new StringBuilder();
        for (String e : path) if (i++ >= Math.min(2, path.size() - 1)) p.append(p.length() == 0 ? "" : ".").append(e);
        if (!attribute.isEmpty()) p.append(p.length() == 0 ? "" : ".").append(attribute);
        b.append(p).append(": ").append(v);
    }

    /**
     * XLSX: shared strings + each worksheet in workbook order, read as a table per sheet. Formulas are not
     * evaluated: the cached value Excel stored is used, and nothing in the file is executed (macros are
     * not even read: .xlsm is not accepted).
     */
    static List<Section> xlsx(byte[] data) throws IOException {
        Map<String, byte[]> f = unzip(data, Pattern.compile("xl/sharedStrings\\.xml|xl/workbook\\.xml|xl/worksheets/sheet\\d+\\.xml|xl/_rels/workbook\\.xml\\.rels"));
        List<String> shared = new ArrayList<>();
        if (f.containsKey("xl/sharedStrings.xml")) {
            Markup m = new Markup(utf8(f.get("xl/sharedStrings.xml")));
            StringBuilder t = new StringBuilder();
            boolean on = false;
            while (m.next()) {
                if (m.kind == Markup.Kind.TEXT) { if (on) t.append(m.text); }
                else if (m.name.equals("t")) on = m.kind == Markup.Kind.OPEN;
                else if (m.name.equals("rPh") && m.kind == Markup.Kind.OPEN) m.skipElement();   // pronunciation, not content
                else if (m.name.equals("si") && m.kind != Markup.Kind.OPEN) { shared.add(t.toString()); t.setLength(0); }
            }
        }
        Map<String, String> target = new LinkedHashMap<>();
        if (f.containsKey("xl/_rels/workbook.xml.rels")) {
            Markup m = new Markup(utf8(f.get("xl/_rels/workbook.xml.rels")));
            while (m.next()) if (m.open() && m.name.equals("Relationship") && m.attr("Id") != null && m.attr("Target") != null)
                target.put(m.attr("Id"), "xl/" + m.attr("Target").replaceFirst("^/?xl/", ""));
        }
        List<String[]> sheets = new ArrayList<>();
        if (f.containsKey("xl/workbook.xml")) {
            Markup m = new Markup(utf8(f.get("xl/workbook.xml")));
            while (m.next()) if (m.open() && m.name.equals("sheet")) {
                String path = target.get(String.valueOf(m.attr("r:id")));
                if (path != null && f.containsKey(path)) sheets.add(new String[] {m.attr("name") == null ? "Planilha" : m.attr("name"), path});
            }
        }
        if (sheets.isEmpty()) for (String k : f.keySet()) if (k.startsWith("xl/worksheets/")) sheets.add(new String[] {k.replaceAll(".*/|\\.xml", ""), k});
        List<Section> out = new ArrayList<>();
        long total = 0;
        for (String[] sh : sheets) {
            List<List<String>> rows = new ArrayList<>();
            List<String> cells = new ArrayList<>();
            String type = "";
            StringBuilder v = new StringBuilder();
            boolean on = false;
            Markup m = new Markup(utf8(f.get(sh[1])));
            while (m.next()) {
                if (m.kind == Markup.Kind.TEXT) { if (on) v.append(m.text); continue; }
                switch (m.name) {
                    case "row":
                        if (m.kind == Markup.Kind.OPEN) { cells = new ArrayList<>(); break; }
                        boolean any = false;
                        for (String x : cells) any |= !x.isEmpty();
                        if (any) rows.add(cells);
                        cells = new ArrayList<>();
                        break;
                    case "v": on = m.kind == Markup.Kind.OPEN; break;
                    case "t": on = m.kind == Markup.Kind.OPEN && "inlineStr".equals(type); break;
                    case "c":
                        if (m.open()) {
                            type = m.attr("t") == null ? "" : m.attr("t");
                            v.setLength(0);
                            String ref = m.attr("r") == null ? "" : m.attr("r").replaceAll("\\d+$", "");
                            int col = ref.matches("[A-Z]{1,3}") ? column(ref) : cells.size();
                            if (col < MAX_COLUMNS) while (cells.size() < col) cells.add("");
                        }
                        if (m.kind == Markup.Kind.OPEN) break;
                        String value = v.toString().trim();
                        v.setLength(0);
                        if (type.equals("s")) {
                            int i = value.matches("\\d{1,8}") ? Integer.parseInt(value) : -1;
                            value = i >= 0 && i < shared.size() ? shared.get(i).trim() : "";
                        }
                        if ((total += value.length() + 1) > MAX_TEXT) throw new IOException("planilha grande demais");
                        if (cells.size() < MAX_COLUMNS) cells.add(value);
                        break;
                    default:
                }
            }
            out.addAll(table(sh[0], rows));
        }
        if (out.isEmpty()) throw new IOException("planilha sem células com valor");
        return out;
    }

    /** What Excel itself allows; a reference beyond it is damage or an attack. */
    private static final int MAX_COLUMNS = 16_384;

    /** Zero-based column of an Excel reference ("A" → 0, "AB" → 27). */
    static int column(String letters) {
        int c = 0;
        for (int i = 0; i < letters.length(); i++) c = c * 26 + (letters.charAt(i) - 'A' + 1);
        return c - 1;
    }
}
