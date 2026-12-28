package tech.elonext.ai.knowledge;

import tech.elonext.ai.knowledge.packs.HtmlText;
import java.util.*;

/**
 * Forward-only reader of XML and HTML for documents nobody vouches for. It never resolves anything: a DOCTYPE is
 * skipped whole, so external entities and entity bombs do not exist here, and an undeclared entity stays as written.
 * It is linear in the size of the text and takes damaged markup as it comes instead of failing.
 */
final class Markup {
    enum Kind { OPEN, CLOSE, EMPTY, TEXT }

    private final String s;
    private int i;
    Kind kind;
    /** Element name with its prefix, as written; and the decoded text of a TEXT. */
    String name = "", text = "";
    private String tag = "";

    Markup(String s) { this.s = s; }

    boolean next() {
        int n = s.length();
        while (i < n) {
            if (s.charAt(i) != '<') {
                int e = s.indexOf('<', i);
                if (e < 0) e = n;
                text = decode(s.substring(i, e));
                i = e;
                kind = Kind.TEXT;
                return true;
            }
            if (s.startsWith("<!--", i)) { i = after("-->", i + 4); continue; }
            if (s.startsWith("<![CDATA[", i)) {
                int e = s.indexOf("]]>", i + 9);
                text = s.substring(i + 9, e < 0 ? n : e);
                i = e < 0 ? n : e + 3;
                kind = Kind.TEXT;
                return true;
            }
            if (s.startsWith("<?", i)) { i = after("?>", i + 2); continue; }
            if (s.startsWith("<!", i)) { doctype(); continue; }
            boolean close = i + 1 < n && s.charAt(i + 1) == '/';
            int from = i + (close ? 2 : 1);
            if (from >= n || !Character.isLetter(s.charAt(from)) && s.charAt(from) != '_') { text = "<"; i++; kind = Kind.TEXT; return true; }   // a loose "<"
            int e = from;
            char q = 0;
            for (; e < n; e++) {
                char c = s.charAt(e);
                if (q != 0) { if (c == q) q = 0; }
                else if ((c == '"' || c == '\'') && !close) q = c;
                else if (c == '>') break;
            }
            tag = s.substring(from, e);
            i = Math.min(n, e + 1);
            int k = 0;
            while (k < tag.length() && !Character.isWhitespace(tag.charAt(k)) && tag.charAt(k) != '/' && tag.charAt(k) != '>') k++;
            name = tag.substring(0, k);
            kind = close ? Kind.CLOSE : tag.endsWith("/") ? Kind.EMPTY : Kind.OPEN;
            return true;
        }
        return false;
    }

    private int after(String mark, int from) { int e = s.indexOf(mark, from); return e < 0 ? s.length() : e + mark.length(); }

    /** "<!DOCTYPE … [ … ]>": skipped with everything it declares. */
    private void doctype() {
        int depth = 0;
        for (i += 2; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { int e = s.indexOf(c, i + 1); if (e < 0) { i = s.length(); return; } i = e; }
            else if (c == '[') depth++;
            else if (c == ']') depth--;
            else if (c == '>' && depth <= 0) { i++; return; }
        }
    }

    /** Raw content of script and style, which is not markup. */
    void skipRaw(String element) {
        for (int e = i; (e = s.indexOf("</", e)) >= 0; e += 2)
            if (s.regionMatches(true, e + 2, element, 0, element.length())) { i = e; return; }
        i = s.length();
    }

    /** Skips everything up to the end of the element just opened. */
    void skipElement() {
        String n = name;
        for (int depth = 1; depth > 0 && next(); ) if (name.equals(n)) { if (kind == Kind.OPEN) depth++; else if (kind == Kind.CLOSE) depth--; }
    }

    boolean open() { return kind == Kind.OPEN || kind == Kind.EMPTY; }

    /** Attributes of the current element, in order, decoded; at most 200. */
    Map<String, String> attributes() {
        Map<String, String> m = new LinkedHashMap<>();
        int p = name.length(), n = tag.length();
        while (p < n && m.size() < 200) {
            while (p < n && (Character.isWhitespace(tag.charAt(p)) || tag.charAt(p) == '/')) p++;
            int a = p;
            while (p < n && tag.charAt(p) != '=' && !Character.isWhitespace(tag.charAt(p)) && tag.charAt(p) != '/') p++;
            String k = tag.substring(a, p);
            while (p < n && Character.isWhitespace(tag.charAt(p))) p++;
            if (p >= n || tag.charAt(p) != '=') { if (!k.isEmpty()) m.put(k, ""); else p++; continue; }
            p++;
            while (p < n && Character.isWhitespace(tag.charAt(p))) p++;
            if (p >= n) break;
            char q = tag.charAt(p);
            int e;
            if (q == '"' || q == '\'') { e = tag.indexOf(q, ++p); if (e < 0) e = n; }
            else { e = p; while (e < n && !Character.isWhitespace(tag.charAt(e))) e++; }
            if (!k.isEmpty()) m.put(k, decode(tag.substring(p, e)));
            p = e + 1;
        }
        return m;
    }

    String attr(String k) { return attributes().get(k); }

    static String decode(String t) {
        int a = t.indexOf('&');
        if (a < 0) return t;
        StringBuilder b = new StringBuilder(t.length());
        int last = 0;
        for (; a >= 0; a = t.indexOf('&', a + 1)) {
            int e = -1;
            for (int k = a + 1; k < t.length() && k < a + 12; k++) if (t.charAt(k) == ';') { e = k; break; }
            String v = e < 0 ? null : "apos".equals(t.substring(a + 1, e)) ? "'" : HtmlText.entity(t.substring(a + 1, e));
            if (v == null) continue;
            b.append(t, last, a).append(v);
            last = e + 1;
            a = e;
        }
        return b.append(t, last, t.length()).toString();
    }
}
