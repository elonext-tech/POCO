package tech.elonext.ai.knowledge;

import tech.elonext.ai.reasoning.Spreadsheet;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Document generator (§32, capability 113): one document model written as Markdown, plain text,
 * PDF (text only, Helvetica, WinAnsi so Portuguese accents survive), DOCX and XLSX, with no external
 * library. Sources are kept as a numbered list so every generated report carries its citations.
 * The output is data for the owner to save through the system file picker; nothing is sent anywhere.
 */
public final class DocumentWriter {
    private DocumentWriter() {}

    public static final class Doc {
        public final String title;
        public final List<String[]> sections = new ArrayList<>();   // {heading, body}
        public List<List<String>> table;                             // first row = header
        public final List<String> sources = new ArrayList<>();
        /** In a spreadsheet: "bar", "line" or "pie" draws the table; null for none. */
        public String chart;

        public Doc(String title) { this.title = title == null || title.trim().isEmpty() ? "Documento" : title.trim(); }
        public Doc section(String heading, String body) { sections.add(new String[]{heading == null ? "" : heading, body == null ? "" : body}); return this; }
        public Doc table(List<List<String>> rows) { table = rows; return this; }
        public Doc source(String citation) { sources.add(citation); return this; }
    }

    public enum Format { MARKDOWN, TEXT, PDF, DOCX, XLSX, CSV }

    public static String extension(Format f) {
        switch (f) { case MARKDOWN: return "md"; case TEXT: return "txt"; case PDF: return "pdf"; case DOCX: return "docx"; case XLSX: return "xlsx"; default: return "csv"; }
    }

    public static String mime(Format f) {
        switch (f) {
            case MARKDOWN: return "text/markdown";
            case TEXT: return "text/plain";
            case PDF: return "application/pdf";
            case DOCX: return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case XLSX: return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            default: return "text/csv";
        }
    }

    public static byte[] write(Doc d, Format f) {
        switch (f) {
            case MARKDOWN: return markdown(d).getBytes(StandardCharsets.UTF_8);
            case TEXT: return text(d).getBytes(StandardCharsets.UTF_8);
            case PDF: return pdf(d);
            case DOCX: return docx(d);
            case XLSX: return xlsx(Spreadsheet.of(d.table == null ? Collections.<List<String>>emptyList() : d.table), d.chart, d.title);
            default: return csv(d).getBytes(StandardCharsets.UTF_8);
        }
    }

    // ---- cells ----

    /**
     * A cell typed by the owner or taken from a text, never a formula: one that starts like a formula gets the
     * apostrophe spreadsheets use for "this is text". Formulas are only the ones this app writes itself.
     */
    public static String literal(String cell) {
        String c = cell == null ? "" : cell.trim();
        return risky(c) ? "'" + c : c;
    }

    /** Starts with = + - @ (or a control character) and is not a plain number: a spreadsheet would run it. */
    static boolean risky(String c) { return !c.isEmpty() && "=+-@\t\r".indexOf(c.charAt(0)) >= 0 && !c.matches("[+-]?\\d+(?:[.,]\\d+)*%?"); }

    /** The cell without the text mark, for formats that never run formulas. */
    static String plain(String c) { return c.length() > 1 && c.charAt(0) == '\'' && risky(c.substring(1)) ? c.substring(1) : c; }

    /** The table as read by a person: formulas by their value (decimal comma), the rest exactly as typed. */
    static List<List<String>> cells(Doc d) {
        Spreadsheet sheet = Spreadsheet.of(d.table);
        List<List<String>> out = new ArrayList<>();
        for (int r = 0; r < sheet.rows(); r++) {
            List<String> row = new ArrayList<>();
            for (int c = 0; c < d.table.get(r).size(); c++)
                row.add(!sheet.isFormula(r, c) ? plain(sheet.raw(r, c)) : sheet.number(r, c) == null ? sheet.display(r, c) : sheet.display(r, c).replace('.', ','));
            out.add(row);
        }
        return out;
    }

    /** CSV as a spreadsheet set to Portuguese opens it: byte order mark (accents), ';' between fields, decimal comma. */
    public static String csv(Doc d) {
        if (d.table == null) return "";
        Spreadsheet sheet = Spreadsheet.of(d.table);
        StringBuilder b = new StringBuilder("\uFEFF");
        for (int r = 0; r < sheet.rows(); r++) {
            for (int c = 0; c < sheet.cols(); c++) {
                if (c > 0) b.append(';');
                String v = sheet.display(r, c);
                if (sheet.isFormula(r, c) && sheet.number(r, c) != null) v = v.replace('.', ',');
                else if (!sheet.isFormula(r, c)) v = literal(sheet.raw(r, c));   // as typed: 1,50 stays 1,50 and 007 stays 007
                boolean quote = v.indexOf(';') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0;
                b.append(quote ? '"' + v.replace("\"", "\"\"") + '"' : v);
            }
            b.append("\r\n");
        }
        return b.toString();
    }

    // ---- text formats ----

    public static String markdown(Doc d) {
        StringBuilder b = new StringBuilder("# ").append(d.title).append("\n\n");
        for (String[] s : d.sections) {
            if (!s[0].isEmpty()) b.append("## ").append(s[0]).append("\n\n");
            if (!s[1].isEmpty()) b.append(s[1].trim()).append("\n\n");
        }
        if (d.table != null && !d.table.isEmpty()) {
            List<List<String>> t = cells(d);
            int cols = 0; for (List<String> r : t) cols = Math.max(cols, r.size());
            for (int r = 0; r < t.size(); r++) {
                b.append('|');
                for (int c = 0; c < cols; c++) b.append(' ').append(c < t.get(r).size() ? t.get(r).get(c).replace("|", "\\|").replace('\n', ' ') : "").append(" |");
                b.append('\n');
                if (r == 0) { b.append('|'); for (int c = 0; c < cols; c++) b.append("---|"); b.append('\n'); }
            }
            b.append('\n');
        }
        if (!d.sources.isEmpty()) {
            b.append("## Fontes\n\n");
            for (int i = 0; i < d.sources.size(); i++) b.append(i + 1).append(". ").append(d.sources.get(i)).append('\n');
        }
        return b.toString();
    }

    public static String text(Doc d) {
        List<String> lines = lines(d);
        StringBuilder b = new StringBuilder();
        for (String l : lines) b.append(l).append('\n');
        return b.toString();
    }

    /** Plain lines of the text format; a long cell pushes its row instead of being cut. */
    static List<String> lines(Doc d) {
        List<String> out = new ArrayList<>();
        out.add(d.title.toUpperCase(Locale.ROOT));
        out.add("");
        for (String[] s : d.sections) {
            if (!s[0].isEmpty()) { out.add(s[0]); out.add(""); }
            for (String p : s[1].trim().split("\n")) out.add(p);
            out.add("");
        }
        if (d.table != null && !d.table.isEmpty()) {
            List<List<String>> t = cells(d);
            int cols = 0; for (List<String> r : t) cols = Math.max(cols, r.size());
            int[] w = new int[cols];
            for (List<String> r : t) for (int c = 0; c < r.size(); c++) w[c] = Math.min(24, Math.max(w[c], r.get(c).length()));
            for (List<String> r : t) {
                StringBuilder b = new StringBuilder();
                for (int c = 0; c < cols; c++) {
                    String v = c < r.size() ? r.get(c) : "";
                    b.append(v);
                    for (int k = v.length(); k < w[c] + 2; k++) b.append(' ');
                }
                out.add(b.toString().replaceAll("\\s+$", ""));
            }
            out.add("");
        }
        if (!d.sources.isEmpty()) {
            out.add("Fontes");
            for (int i = 0; i < d.sources.size(); i++) out.add((i + 1) + ". " + d.sources.get(i));
        }
        return out;
    }

    // ---- PDF ----

    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    static final int PAGE_W = 595, PAGE_H = 842, MARGIN = 56, FONT = 11, LEADING = 15;

    /** Helvetica advance widths (Adobe font metrics) for ' ' to '~', in thousandths of the size. */
    private static final int[] WIDTHS = {
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};

    static double width(String s, double size, boolean bold) {
        double w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 126) c = java.text.Normalizer.normalize(String.valueOf(c), java.text.Normalizer.Form.NFD).charAt(0);
            w += c >= 32 && c <= 126 ? WIDTHS[c - 32] : c == '…' ? 834 : 600;
        }
        return w * size / 1000 * (bold ? 1.08 : 1);
    }

    /** Lines that fit {@code max} points, cut at spaces; a word longer than the line is cut inside. */
    static List<String> wrap(String line, double max, double size, boolean bold) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : line.split(" ", -1)) {
            String with = cur.length() == 0 ? word : cur + " " + word;
            if (width(with, size, bold) <= max) { cur.setLength(0); cur.append(with); continue; }
            if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
            while (width(word, size, bold) > max && word.length() > 1) {
                int n = 1;
                while (n < word.length() && width(word.substring(0, n + 1), size, bold) <= max) n++;
                out.add(word.substring(0, n));
                word = word.substring(n);
            }
            cur.append(word);
        }
        out.add(cur.toString());
        return out;
    }

    /** Lays text and table rows down the pages; one content stream per page. */
    private static final class Pages {
        final List<ByteArrayOutputStream> all = new ArrayList<>();
        double y;
        Pages() { next(); }
        void next() { all.add(new ByteArrayOutputStream()); y = PAGE_H - MARGIN; }
        ByteArrayOutputStream now() { return all.get(all.size() - 1); }
        void room(double h) { if (y - h < MARGIN) next(); }

        void text(String line, double size, boolean bold, double leading) {
            for (String l : wrap(line, PAGE_W - 2 * MARGIN, size, bold)) {
                room(leading);
                write(now(), ascii(String.format(Locale.ROOT, "BT /%s %.0f Tf %.0f TL %d %.1f Td\n(", bold ? "F2" : "F1", size, leading, MARGIN, y)));
                write(now(), escape(l));
                write(now(), ascii(") '\nET\n"));
                y -= leading;
            }
        }

        void cell(double x, double top, String line, boolean bold) {
            write(now(), ascii(String.format(Locale.ROOT, "BT /%s 9 Tf %.1f %.1f Td (", bold ? "F2" : "F1", x, top)));
            write(now(), escape(line));
            write(now(), ascii(") Tj ET\n"));
        }

        void rule(double x1, double y1, double x2, double y2) { write(now(), ascii(String.format(Locale.ROOT, "0.5 w 0.7 G %.1f %.1f m %.1f %.1f l S\n", x1, y1, x2, y2))); }

        void table(List<List<String>> t) {
            int cols = 0;
            for (List<String> r : t) cols = Math.max(cols, r.size());
            if (cols == 0) return;
            double full = PAGE_W - 2 * MARGIN, pad = 4, sum = 0;
            double[] w = new double[cols];
            for (int c = 0; c < cols; c++) {
                w[c] = 24;
                for (List<String> r : t) if (c < r.size()) w[c] = Math.max(w[c], Math.min(260, width(r.get(c), 9, true) + 2 * pad));
                sum += w[c];
            }
            fit(w, sum, full);
            for (int i = 0; i < t.size(); i++) {
                double h = height(t.get(i), w, pad, i == 0);
                if (y - h < MARGIN && y < PAGE_H - MARGIN) { next(); if (i > 0) row(t.get(0), w, pad, true); }
                row(t.get(i), w, pad, i == 0);
            }
            y -= LEADING;
        }

        /** Narrow columns keep their natural width; only the wide ones give space (or share what is left over). */
        static void fit(double[] w, double sum, double full) {
            if (sum <= full) { for (int c = 0; c < w.length; c++) w[c] = w[c] * full / sum; return; }
            boolean[] kept = new boolean[w.length];
            double room = full;
            int open = w.length;
            for (boolean again = true; again && open > 0; ) {
                again = false;
                for (int c = 0; c < w.length; c++)
                    if (!kept[c] && w[c] <= room / open) { kept[c] = true; room -= w[c]; open--; again = true; break; }
            }
            for (int c = 0; c < w.length; c++) if (!kept[c]) w[c] = room / open;
        }

        double height(List<String> r, double[] w, double pad, boolean head) {
            int lines = 1;
            for (int c = 0; c < r.size(); c++) lines = Math.max(lines, cellLines(r.get(c), w[c] - 2 * pad, head).size());
            return Math.min(lines * 12 + 6, PAGE_H - 2 * MARGIN - 40);
        }

        static List<String> cellLines(String v, double max, boolean head) {
            List<String> out = new ArrayList<>();
            for (String l : v.split("\n")) out.addAll(wrap(l, Math.max(8, max), 9, head));
            return out;
        }

        void row(List<String> r, double[] w, double pad, boolean head) {
            double h = height(r, w, pad, head), x = MARGIN, end = PAGE_W - MARGIN;
            if (head) rule(MARGIN, y, end, y);
            rule(MARGIN, y, MARGIN, y - h);
            for (int c = 0; c < w.length; c++) {
                double top = y - 12;
                if (c < r.size()) for (String l : cellLines(r.get(c), w[c] - 2 * pad, head)) { if (top < y - h) break; cell(x + pad, top, l, head); top -= 12; }
                x += w[c];
                rule(x, y, x, y - h);
            }
            rule(MARGIN, y - h, end, y - h);
            y -= h;
        }
    }

    public static byte[] pdf(Doc d) {
        Pages pages = new Pages();
        pages.text(d.title, 16, true, 22);
        pages.y -= 6;
        for (String[] s : d.sections) {
            if (!s[0].isEmpty()) { pages.room(40); pages.text(s[0], 13, true, 19); }
            if (!s[1].trim().isEmpty()) for (String p : s[1].trim().split("\n")) pages.text(p, FONT, false, LEADING);
            pages.y -= 6;
        }
        if (d.table != null && !d.table.isEmpty()) pages.table(cells(d));
        if (!d.sources.isEmpty()) {
            pages.room(40);
            pages.text("Fontes", 13, true, 19);
            for (int i = 0; i < d.sources.size(); i++) pages.text((i + 1) + ". " + d.sources.get(i), FONT, false, LEADING);
        }

        // objects: 1 catalog, 2 pages, 3 and 4 fonts, then (page, content) per page
        List<byte[]> objs = new ArrayList<>();
        objs.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
        StringBuilder kids = new StringBuilder();
        for (int p = 0; p < pages.all.size(); p++) kids.append(5 + 2 * p).append(" 0 R ");
        objs.add(ascii("<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + pages.all.size() + " >>"));
        objs.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        objs.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"));
        for (int p = 0; p < pages.all.size(); p++) {
            objs.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_W + " " + PAGE_H + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + (6 + 2 * p) + " 0 R >>"));
            byte[] content = pages.all.get(p).toByteArray();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            write(o, ascii("<< /Length " + content.length + " >>\nstream\n"));
            write(o, content);
            write(o, ascii("\nendstream"));
            objs.add(o.toByteArray());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, ascii("%PDF-1.4\n"));
        write(out, new byte[]{'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
        long[] offsets = new long[objs.size()];
        for (int i = 0; i < objs.size(); i++) {
            offsets[i] = out.size();
            write(out, ascii((i + 1) + " 0 obj\n"));
            write(out, objs.get(i));
            write(out, ascii("\nendobj\n"));
        }
        long xref = out.size();
        StringBuilder x = new StringBuilder("xref\n0 " + (objs.size() + 1) + "\n0000000000 65535 f \n");
        for (long off : offsets) x.append(String.format(Locale.ROOT, "%010d 00000 n \n", off));
        x.append("trailer\n<< /Size ").append(objs.size() + 1).append(" /Root 1 0 R /Info << /Title (")
         .append(new String(escape(d.title), WIN_ANSI)).append(") /Producer (ELONEXT AI ULTRA) >> >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        write(out, x.toString().getBytes(WIN_ANSI));
        return out.toByteArray();
    }

    /** PDF string literal bytes in WinAnsi; characters outside it become '?'. */
    static byte[] escape(String s) {
        StringBuilder b = new StringBuilder();
        java.nio.charset.CharsetEncoder can = WIN_ANSI.newEncoder();
        for (char ch : s.toCharArray()) {
            if (ch == '(' || ch == ')' || ch == '\\') b.append('\\').append(ch);
            else if (ch == '…') b.append("...");
            else if (ch < 32) b.append(' ');
            else b.append(can.canEncode(ch) ? ch : '?');
        }
        return b.toString().getBytes(WIN_ANSI);
    }

    // ---- Office Open XML ----

    public static byte[] docx(Doc d) {
        StringBuilder body = new StringBuilder();
        para(body, d.title, "Title");
        for (String[] s : d.sections) {
            if (!s[0].isEmpty()) para(body, s[0], "Heading1");
            for (String p : s[1].trim().split("\n")) para(body, p, null);
        }
        if (d.table != null && !d.table.isEmpty()) {
            body.append("<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/>"
                + "<w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr><w:tblGrid>");
            int cols = 1;
            for (List<String> r : d.table) cols = Math.max(cols, r.size());
            for (int c = 0; c < cols; c++) body.append("<w:gridCol w:w=\"").append(9000 / cols).append("\"/>");
            body.append("</w:tblGrid>");
            boolean head = true;
            for (List<String> r : cells(d)) {
                body.append("<w:tr>");
                for (int c = 0; c < cols; c++) body.append("<w:tc><w:p><w:r>").append(head ? "<w:rPr><w:b/></w:rPr>" : "").append("<w:t xml:space=\"preserve\">")
                    .append(xml(c < r.size() ? r.get(c) : "")).append("</w:t></w:r></w:p></w:tc>");
                body.append("</w:tr>");
                head = false;
            }
            body.append("</w:tbl><w:p/>");
        }
        if (!d.sources.isEmpty()) {
            para(body, "Fontes", "Heading1");
            for (int i = 0; i < d.sources.size(); i++) para(body, (i + 1) + ". " + d.sources.get(i), null);
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
            + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
        parts.put("_rels/.rels", rels("http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "word/document.xml"));
        // The Title and Heading1 styles the paragraphs name must exist, or readers show them as Normal (no outline, no navigation).
        parts.put("word/_rels/document.xml.rels", rels("http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles", "styles.xml"));
        parts.put("word/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>"
            + "<w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"40\"/></w:rPr></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>"
            + "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"30\"/></w:rPr></w:style>"
            + "</w:styles>");
        parts.put("word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + body + "</w:body></w:document>");
        return zip(parts);
    }

    private static void para(StringBuilder b, String text, String style) {
        b.append("<w:p>");
        if (style != null) b.append("<w:pPr><w:pStyle w:val=\"").append(style).append("\"/></w:pPr>");
        boolean strong = style != null;
        b.append("<w:r>").append(strong ? "<w:rPr><w:b/></w:rPr>" : "").append("<w:t xml:space=\"preserve\">").append(xml(text)).append("</w:t></w:r></w:p>");
    }

    /** Codes and phone numbers are not quantities: a leading zero or more than 15 digits stays text. */
    private static boolean code(String raw) { return raw.trim().matches("0\\d+|\\d{16,}"); }

    /** XLSX with numbers as numbers and formulas kept as formulas (English names) with their cached values. */
    public static byte[] xlsx(Spreadsheet sheet) { return xlsx(sheet, null, null); }

    static byte[] xlsx(Spreadsheet sheet, String chart, String title) {
        StringBuilder rows = new StringBuilder();
        for (int r = 0; r < sheet.rows(); r++) {
            rows.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < sheet.cols(); c++) {
                String raw = sheet.raw(r, c);
                if (raw.isEmpty()) continue;
                String ref = Spreadsheet.name(r, c);
                java.math.BigDecimal n = sheet.number(r, c);
                if (sheet.isFormula(r, c)) {
                    rows.append("<c r=\"").append(ref).append("\"").append(n == null ? " t=\"str\"" : "").append("><f>")
                        .append(xml(sheet.englishFormula(r, c))).append("</f><v>").append(xml(sheet.display(r, c))).append("</v></c>");
                } else if (n != null && !code(raw)) {
                    rows.append("<c r=\"").append(ref).append("\"><v>").append(n.toPlainString()).append("</v></c>");
                } else {
                    String text = plain(raw);
                    // Style 1 is the bold header; style 2 marks "text, not a formula" (quotePrefix), also after the cell is edited.
                    rows.append("<c r=\"").append(ref).append("\"").append(risky(text) ? " s=\"2\"" : r == 0 ? " s=\"1\"" : "").append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(text)).append("</t></is></c>");
                }
            }
            rows.append("</row>");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
            + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>");
        parts.put("_rels/.rels", rels("http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "xl/workbook.xml"));
        parts.put("xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
            + "<sheets><sheet name=\"Planilha1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        String rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
        parts.put("xl/_rels/workbook.xml.rels", rels(rel + "worksheet", "worksheets/sheet1.xml")
            .replace("</Relationships>", "<Relationship Id=\"rId2\" Type=\"" + rel + "styles\" Target=\"styles.xml\"/></Relationships>"));
        parts.put("xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
            + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
            + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
            + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
            + "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" quotePrefix=\"1\"/></cellXfs>"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>");
        StringBuilder widths = new StringBuilder();
        for (int c = 0; c < sheet.cols(); c++) {
            int w = 8;
            for (int r = 0; r < sheet.rows(); r++) w = Math.max(w, Math.min(50, sheet.display(r, c).length() + 2));
            widths.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1).append("\" width=\"").append(w).append("\" customWidth=\"1\"/>");
        }
        parts.put("xl/worksheets/sheet1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" + (widths.length() == 0 ? "" : "<cols>" + widths + "</cols>") + "<sheetData>" + rows + "</sheetData></worksheet>");
        if (chart != null) chart(sheet, chart, title, parts);
        return zip(parts);
    }

    /** Colours go in the file: without a theme, some programs draw the bars with none. */
    private static final String[] COLOURS = {"0F8F6B", "2F6FB3", "C77D1E", "7A55B0", "B5433F", "4F8A3A", "5B6770", "B8A03A"};
    private static String fill(int i) { return "<a:solidFill><a:srgbClr val=\"" + COLOURS[i % COLOURS.length] + "\"/></a:solidFill>"; }
    private static String slices(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append("<c:dPt><c:idx val=\"").append(i).append("\"/><c:bubble3D val=\"0\"/><c:spPr>").append(fill(i)).append("</c:spPr></c:dPt>");
        return b.toString();
    }

    /** Draws the numeric columns against the first one, beside the table; the row of totals stays out. Nothing without numbers. */
    private static void chart(Spreadsheet sheet, String kind, String title, Map<String, String> parts) {
        int last = sheet.rows();
        while (last > 2 && sheet.raw(last - 1, 0).trim().matches("(?i)total(?: geral)?:?|")) last--;
        List<Integer> cols = new ArrayList<>();
        for (int c = 1; c < sheet.cols(); c++) {
            boolean numbers = last > 1;
            for (int r = 1; r < last; r++) if (sheet.number(r, c) == null) { numbers = false; break; }
            if (numbers) cols.add(c);
        }
        if (cols.isEmpty()) return;
        if (kind.equals("pie")) cols = cols.subList(0, 1);
        StringBuilder series = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            int c = cols.get(i);
            String col = Spreadsheet.name(0, c).replaceAll("\\d", "");
            StringBuilder cat = new StringBuilder(), val = new StringBuilder();
            for (int r = 1; r < last; r++) {
                cat.append("<c:pt idx=\"").append(r - 1).append("\"><c:v>").append(xml(plain(sheet.display(r, 0)))).append("</c:v></c:pt>");
                val.append("<c:pt idx=\"").append(r - 1).append("\"><c:v>").append(sheet.number(r, c).toPlainString()).append("</c:v></c:pt>");
            }
            String count = "<c:ptCount val=\"" + (last - 1) + "\"/>";
            series.append("<c:ser><c:idx val=\"").append(i).append("\"/><c:order val=\"").append(i).append("\"/><c:tx><c:strRef><c:f>Planilha1!$").append(col).append("$1</c:f><c:strCache><c:ptCount val=\"1\"/><c:pt idx=\"0\"><c:v>")
                .append(xml(plain(sheet.display(0, c)))).append("</c:v></c:pt></c:strCache></c:strRef></c:tx>").append(kind.equals("pie") ? slices(last - 1) : kind.equals("line")
                    ? "<c:spPr><a:ln w=\"28575\">" + fill(i) + "</a:ln></c:spPr><c:marker><c:symbol val=\"circle\"/><c:spPr>" + fill(i) + "</c:spPr></c:marker>" : "<c:spPr>" + fill(i) + "</c:spPr><c:invertIfNegative val=\"0\"/>")
                .append("<c:cat><c:strRef><c:f>Planilha1!$A$2:$A$").append(last).append("</c:f><c:strCache>").append(count).append(cat).append("</c:strCache></c:strRef></c:cat>")
                .append("<c:val><c:numRef><c:f>Planilha1!$").append(col).append("$2:$").append(col).append("$").append(last).append("</c:f><c:numCache><c:formatCode>General</c:formatCode>").append(count).append(val).append("</c:numCache></c:numRef></c:val>")
                .append(kind.equals("line") ? "<c:smooth val=\"0\"/>" : "").append("</c:ser>");
        }
        String axes = "<c:axId val=\"111\"/><c:axId val=\"112\"/>", plot = kind.equals("pie") ? "<c:pieChart><c:varyColors val=\"1\"/>" + series + "<c:firstSliceAng val=\"0\"/></c:pieChart>"
            : (kind.equals("line") ? "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>" + series + "<c:marker val=\"1\"/>" + axes + "</c:lineChart>"
                : "<c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:varyColors val=\"0\"/>" + series + "<c:gapWidth val=\"60\"/>" + axes + "</c:barChart>")
                + "<c:catAx><c:axId val=\"111\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx val=\"112\"/></c:catAx>"
                + "<c:valAx><c:axId val=\"112\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/><c:crossAx val=\"111\"/></c:valAx>";
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>", rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships", main = "http://schemas.openxmlformats.org/drawingml/2006/main";
        parts.put("xl/charts/chart1.xml", head + "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" xmlns:a=\"" + main + "\" xmlns:r=\"" + rel + "\"><c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:p><a:r><a:t>"
            + xml(plain(title)) + "</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title><c:autoTitleDeleted val=\"0\"/><c:plotArea><c:layout/>" + plot + "</c:plotArea>"
            + (cols.size() > 1 || kind.equals("pie") ? "<c:legend><c:legendPos val=\"b\"/><c:overlay val=\"0\"/></c:legend>" : "") + "<c:plotVisOnly val=\"1\"/></c:chart></c:chartSpace>");
        parts.put("xl/drawings/drawing1.xml", head + "<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\" xmlns:a=\"" + main + "\"><xdr:twoCellAnchor><xdr:from><xdr:col>" + (sheet.cols() + 1)
            + "</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>1</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>" + (sheet.cols() + 9) + "</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>20</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>"
            + "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"2\" name=\"Gráfico 1\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm><a:graphic>"
            + "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" xmlns:r=\"" + rel + "\" r:id=\"rId1\"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>");
        parts.put("xl/drawings/_rels/drawing1.xml.rels", rels(rel + "/chart", "../charts/chart1.xml"));
        parts.put("xl/worksheets/_rels/sheet1.xml.rels", rels(rel + "/drawing", "../drawings/drawing1.xml"));
        parts.put("xl/worksheets/sheet1.xml", parts.get("xl/worksheets/sheet1.xml").replace("</worksheet>", "<drawing xmlns:r=\"" + rel + "\" r:id=\"rId1\"/></worksheet>"));
        parts.put("[Content_Types].xml", parts.get("[Content_Types].xml").replace("</Types>", "<Override PartName=\"/xl/drawings/drawing1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>"
            + "<Override PartName=\"/xl/charts/chart1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawingml.chart+xml\"/></Types>"));
    }

    private static String rels(String type, String target) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"" + type + "\" Target=\"" + target + "\"/></Relationships>";
    }

    static String xml(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default: if ((ch >= 32 || ch == '\t' || ch == '\n') && ch < 0xFFFE) b.append(ch);
            }
        }
        return b.toString();
    }

    private static byte[] zip(Map<String, String> parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> e : parts.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                ze.setTime(315619200000L);   // fixed date (1980-01-02): identical input gives identical bytes
                z.putNextEntry(ze);
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
        return out.toByteArray();
    }

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    private static void write(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }
}
