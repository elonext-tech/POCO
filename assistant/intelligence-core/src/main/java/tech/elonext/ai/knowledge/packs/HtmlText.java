package tech.elonext.ai.knowledge.packs;

import java.util.*;

/**
 * Plain text of a Wikipedia article page as Kiwix stores it (HTML made by mwoffliner), in the shape the pack
 * builder expects: paragraphs separated by blank lines, section titles on their own line. Kept: paragraphs, list
 * items, headings, definition lists, quotes. Dropped: scripts, styles, tables (infoboxes, navigation boxes), figures
 * and captions, reference marks ("[1]"), reference lists, math markup, edit links and hidden elements. The first
 * heading (the article title) is dropped: the builder adds the title to every passage.
 */
public final class HtmlText {
    private HtmlText() {}

    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
        "script", "style", "table", "figure", "figcaption", "sup", "math", "noscript", "audio", "video", "svg", "button", "nav", "footer", "head", "iframe", "map", "object"));
    private static final Set<String> BLOCK = new HashSet<>(Arrays.asList(
        "p", "div", "section", "details", "summary", "ul", "ol", "dl", "blockquote", "article", "header", "main", "pre", "center", "body", "html"));
    private static final Set<String> LINE = new HashSet<>(Arrays.asList("li", "dd", "dt", "br", "tr"));
    private static final Set<String> VOID = new HashSet<>(Arrays.asList("br", "img", "hr", "meta", "link", "input", "wbr", "source", "area", "base", "col", "embed", "param", "track"));
    private static final String[] SKIP_CLASSES = {"reference", "mw-ref", "navbox", "metadata", "noprint", "mw-editsection", "hatnote", "thumb", "infobox", "toc", "mw-empty-elt", "printfooter", "catlinks"};

    public static String of(String html) {
        StringBuilder out = new StringBuilder(html.length() / 3);
        StringBuilder line = new StringBuilder();
        String skipTag = null; // tag whose content is being skipped; skipDepth counts its nesting
        int skipDepth = 0;
        boolean firstHeading = true;
        int heading = 0; // 2..6 inside a section heading
        int n = html.length(), i = 0;
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<') {
                if (html.startsWith("<!--", i)) { int e = html.indexOf("-->", i + 4); i = e < 0 ? n : e + 3; continue; }
                int e = tagEnd(html, i);
                String tag = html.substring(i + 1, e);
                i = e + 1;
                boolean close = tag.startsWith("/");
                String name = name(close ? tag.substring(1) : tag);
                if (name.isEmpty() || name.startsWith("!") || name.startsWith("?")) continue;
                boolean selfClosing = tag.endsWith("/") || VOID.contains(name);
                if (skipTag != null) {
                    if (name.equals(skipTag) && !selfClosing) { if (close) { if (--skipDepth == 0) skipTag = null; } else skipDepth++; }
                    continue;
                }
                if (!close && !selfClosing && (SKIP.contains(name) || skipByAttributes(tag) || (heading == 0 && name.equals("h1") && firstHeading))) {
                    if (name.equals("h1")) firstHeading = false;
                    skipTag = name; skipDepth = 1;
                    continue;
                }
                if (name.length() == 2 && name.charAt(0) == 'h' && name.charAt(1) >= '1' && name.charAt(1) <= '6') {
                    paragraph(out, line);
                    heading = close ? 0 : name.charAt(1) - '0';
                    continue;
                }
                if (BLOCK.contains(name)) { paragraph(out, line); continue; }
                if (LINE.contains(name)) { if (!close || name.equals("li")) lineBreak(out, line); continue; }
                continue;
            }
            if (skipTag != null) { i++; continue; }
            if (c == '&') {
                int e = html.indexOf(';', i);
                if (e > i && e - i <= 10) { String ent = entity(html.substring(i + 1, e)); if (ent != null) { append(line, ent); i = e + 1; continue; } }
                append(line, "&");
                i++;
                continue;
            }
            append(line, String.valueOf(c));
            i++;
        }
        paragraph(out, line);
        return out.toString().trim();
    }

    private static int tagEnd(String h, int from) {
        char quote = 0;
        for (int i = from + 1; i < h.length(); i++) {
            char c = h.charAt(i);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '"' || c == '\'') quote = c;
            else if (c == '>') return i;
        }
        return h.length() - 1;
    }

    private static String name(String tag) {
        int e = 0;
        while (e < tag.length() && !Character.isWhitespace(tag.charAt(e)) && tag.charAt(e) != '/' && tag.charAt(e) != '>') e++;
        return tag.substring(0, e).toLowerCase(Locale.ROOT);
    }

    private static boolean skipByAttributes(String tag) {
        String t = tag.toLowerCase(Locale.ROOT);
        if (t.contains("display:none") || t.contains("display: none") || t.contains(" hidden") || t.contains("role=\"navigation\"")) return true;
        int c = t.indexOf("class=");
        if (c < 0) return false;
        int q = c + 6;
        if (q >= t.length()) return false;
        char quote = t.charAt(q);
        int e = quote == '"' || quote == '\'' ? t.indexOf(quote, q + 1) : t.indexOf(' ', q);
        String cls = t.substring(quote == '"' || quote == '\'' ? q + 1 : q, e < 0 ? t.length() : e);
        for (String word : cls.split("\\s+")) for (String s : SKIP_CLASSES) if (word.equals(s) || word.startsWith(s + "-") && !s.equals("thumb")) return true;
        return false;
    }

    private static void append(StringBuilder line, String s) {
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (Character.isWhitespace(c) || c == '\u00A0') { if (line.length() > 0 && line.charAt(line.length() - 1) != ' ') line.append(' '); }
            else line.append(c);
        }
    }

    private static void lineBreak(StringBuilder out, StringBuilder line) {
        String t = line.toString().trim();
        line.setLength(0);
        if (t.isEmpty()) return;
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
        out.append(t).append('\n');
    }

    private static void paragraph(StringBuilder out, StringBuilder line) {
        String t = line.toString().trim();
        line.setLength(0);
        if (!t.isEmpty()) {
            if (out.length() > 0) {
                if (out.charAt(out.length() - 1) != '\n') out.append('\n');
            }
            out.append(t).append('\n');
        }
        if (out.length() > 0 && !(out.length() >= 2 && out.charAt(out.length() - 1) == '\n' && out.charAt(out.length() - 2) == '\n')) out.append('\n');
    }

    private static final Map<String, String> NAMED = new HashMap<>();
    static {
        String[] pairs = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "ndash", "–", "mdash", "—", "hellip", "…",
            "laquo", "«", "raquo", "»", "ldquo", "“", "rdquo", "”", "lsquo", "‘", "rsquo", "’", "deg", "°", "copy", "©", "reg", "®", "times", "×",
            "minus", "−", "middot", "·", "ordm", "º", "ordf", "ª", "euro", "€", "thinsp", " ", "ensp", " ", "emsp", " ", "shy", "", "zwj", "", "zwnj", ""};
        for (int k = 0; k < pairs.length; k += 2) NAMED.put(pairs[k], pairs[k + 1]);
    }

    /** Text of an entity name or number ("amp", "#233"), or null when unknown. */
    public static String entity(String e) {
        if (e.startsWith("#")) {
            try {
                int cp = e.startsWith("#x") || e.startsWith("#X") ? Integer.parseInt(e.substring(2), 16) : Integer.parseInt(e.substring(1));
                return cp > 0 && cp <= 0x10FFFF ? new String(Character.toChars(cp)) : null;
            } catch (NumberFormatException x) { return null; }
        }
        return NAMED.get(e);
    }
}
