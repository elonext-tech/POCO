package tech.elonext.nexus;

import java.io.IOException;
import java.util.*;

/** JSON pequeno e sem dependência: objeto = LinkedHashMap, lista = ArrayList, número = Long ou Double. */
final class MiniJson {
    private final String s;
    private int i, depth;
    private MiniJson(String s) { this.s = s; }

    static Object read(String s) throws IOException { MiniJson j = new MiniJson(s); Object v = j.value(); j.space(); if (j.i != s.length()) throw j.bad(); return v; }
    @SuppressWarnings("unchecked") static Map<String, Object> object(String s) throws IOException { Object o = read(s); if (!(o instanceof Map)) throw new IOException("resposta em formato inesperado"); return (Map<String, Object>) o; }
    @SuppressWarnings("unchecked") static Map<String, Object> map(Object o) { return o instanceof Map ? (Map<String, Object>) o : Collections.<String, Object>emptyMap(); }
    static List<?> list(Object o) { return o instanceof List ? (List<?>) o : Collections.emptyList(); }
    static String text(Object o) { return o instanceof String ? (String) o : ""; }

    private IOException bad() { return new IOException("JSON inválido na posição " + i); }
    private void space() { while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++; }
    private boolean eat(char c) { space(); if (i < s.length() && s.charAt(i) == c) { i++; return true; } return false; }
    private Object word(String w, Object v) throws IOException { if (!s.startsWith(w, i)) throw bad(); i += w.length(); return v; }

    private Object value() throws IOException {
        space(); if (i >= s.length() || ++depth > 100) throw bad();
        try {
            char c = s.charAt(i);
            if (c == '{') {
                i++; Map<String, Object> m = new LinkedHashMap<>(); if (eat('}')) return m;
                do { space(); if (i >= s.length() || s.charAt(i) != '"') throw bad(); String k = string(); if (!eat(':')) throw bad(); m.put(k, value()); } while (eat(','));
                if (!eat('}')) throw bad(); return m;
            }
            if (c == '[') { i++; List<Object> l = new ArrayList<>(); if (eat(']')) return l; do l.add(value()); while (eat(',')); if (!eat(']')) throw bad(); return l; }
            if (c == '"') return string();
            if (c == 't') return word("true", Boolean.TRUE);
            if (c == 'f') return word("false", Boolean.FALSE);
            if (c == 'n') return word("null", null);
            int a = i; while (i < s.length() && "+-.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
            String n = s.substring(a, i);
            try { if (n.matches("-?\\d{1,18}")) return Long.valueOf(n); return Double.valueOf(n); } catch (NumberFormatException e) { throw bad(); }
        } finally { depth--; }
    }
    private String string() throws IOException {
        StringBuilder b = new StringBuilder(); i++;
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            if (i >= s.length()) break;
            c = s.charAt(i++);
            int k = "\"\\/bfnrt".indexOf(c);
            if (k >= 0) b.append("\"\\/\b\f\n\r\t".charAt(k));
            else if (c == 'u' && i + 4 <= s.length()) { try { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); } catch (NumberFormatException e) { throw bad(); } i += 4; }
            else throw bad();
        }
        throw bad();
    }

    static String write(Object o) { StringBuilder b = new StringBuilder(); write(o, b); return b.toString(); }
    private static void write(Object o, StringBuilder b) {
        if (o instanceof Map) { b.append('{'); boolean first = true; for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) { if (!first) b.append(','); first = false; quote(String.valueOf(e.getKey()), b); b.append(':'); write(e.getValue(), b); } b.append('}'); }
        else if (o instanceof Collection) { b.append('['); boolean first = true; for (Object x : (Collection<?>) o) { if (!first) b.append(','); first = false; write(x, b); } b.append(']'); }
        else if (o == null || o instanceof Number || o instanceof Boolean) b.append(o);
        else quote(o.toString(), b);
    }
    private static void quote(String s, StringBuilder b) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c < ' ' || c == '\u2028' || c == '\u2029') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }
}
