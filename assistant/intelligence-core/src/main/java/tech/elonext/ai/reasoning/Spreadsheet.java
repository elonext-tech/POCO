package tech.elonext.ai.reasoning;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/**
 * Small spreadsheet engine (§32, capability 114), deterministic and offline.
 * Cells are addressed A1-style; a cell starting with '=' is a formula with + - * /, parentheses,
 * references, ranges (A1:B3) and the functions SUM/SOMA, AVERAGE/MEDIA, MIN/MINIMO, MAX/MAXIMO,
 * COUNT/CONT and ROUND/ARRED. Decimal arithmetic in BigDecimal. Errors are cell values, as in a
 * spreadsheet: #REF!, #DIV/0!, #CICLO!, #ERRO!. Nothing is executed beyond this grammar.
 */
public final class Spreadsheet {
    public static final int MAX_CELLS = 20_000;
    private static final MathContext MC = MathContext.DECIMAL64;

    private final List<List<String>> raw;
    private final Map<String, Object> cache = new HashMap<>();
    private final Set<String> visiting = new HashSet<>();

    private Spreadsheet(List<List<String>> raw) { this.raw = raw; }

    /** Rows of cells as typed (formulas kept as text). */
    public static Spreadsheet of(List<List<String>> rows) {
        int n = 0;
        List<List<String>> copy = new ArrayList<>();
        for (List<String> r : rows) { n += r.size(); copy.add(new ArrayList<>(r)); }
        if (n > MAX_CELLS) throw new IllegalArgumentException("planilha grande demais (" + n + " células)");
        return new Spreadsheet(copy);
    }

    /** CSV/TSV text; the delimiter is the first of tab, ';' or ',' found in the first line. */
    public static Spreadsheet parse(String text) { return of(readDelimited(text)); }

    public int rows() { return raw.size(); }
    public int cols() { int c = 0; for (List<String> r : raw) c = Math.max(c, r.size()); return c; }
    public String raw(int row, int col) { return row < raw.size() && col < raw.get(row).size() ? raw.get(row).get(col) : ""; }
    public boolean isFormula(int row, int col) { return raw(row, col).trim().startsWith("="); }

    /** The value shown in the cell: a formatted number, text, or an error code. */
    public String display(int row, int col) { return show(value(row, col)); }
    public String display(String ref) { int[] rc = ref(ref); return rc == null ? "#REF!" : display(rc[0], rc[1]); }

    /** Number value of a cell, or null when it is text, empty or an error. */
    public BigDecimal number(int row, int col) { Object v = value(row, col); return v instanceof BigDecimal ? (BigDecimal) v : null; }

    public List<List<String>> evaluated() {
        List<List<String>> out = new ArrayList<>();
        for (int r = 0; r < raw.size(); r++) {
            List<String> row = new ArrayList<>();
            for (int c = 0; c < raw.get(r).size(); c++) row.add(display(r, c));
            out.add(row);
        }
        return out;
    }

    /** Evaluated CSV (comma, quoted when needed). */
    public String toCsv() { return csv(evaluated()); }

    public static String csv(List<List<String>> rows) {
        StringBuilder b = new StringBuilder();
        for (List<String> r : rows) {
            for (int i = 0; i < r.size(); i++) {
                if (i > 0) b.append(',');
                String v = r.get(i);
                if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0) v = '"' + v.replace("\"", "\"\"") + '"';
                b.append(v);
            }
            b.append('\n');
        }
        return b.toString();
    }

    /** Formula translated to the English function names Excel and LibreOffice store, without '='. */
    public String englishFormula(int row, int col) {
        String f = raw(row, col).trim().substring(1);
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < f.length()) {
            char ch = f.charAt(i);
            if (Character.isLetter(ch)) {
                int j = i;
                while (j < f.length() && (Character.isLetterOrDigit(f.charAt(j)) || f.charAt(j) == '.' || f.charAt(j) == '_')) j++;
                String w = f.substring(i, j);
                boolean call = j < f.length() && f.charAt(j) == '(';
                b.append(call ? canonical(w) : w.toUpperCase(Locale.ROOT));
                i = j;
            } else { b.append(ch == ';' ? ',' : ch); i++; }
        }
        return b.toString();
    }

    // ---- evaluation ----

    private Object value(int row, int col) {
        String key = row + ":" + col;
        if (cache.containsKey(key)) return cache.get(key);
        if (!visiting.add(key)) return Err.CYCLE;
        Object v;
        try {
            String s = raw(row, col).trim();
            if (s.startsWith("=")) v = new Parser(s.substring(1)).parseAll();
            else { BigDecimal n = toNumber(s); v = n != null ? n : s; }
        } finally { visiting.remove(key); }
        cache.put(key, v);
        return v;
    }

    enum Err {
        REF("#REF!"), DIV0("#DIV/0!"), CYCLE("#CICLO!"), VALUE("#ERRO!");
        final String code; Err(String c) { code = c; }
    }

    private static final class Fail extends RuntimeException {
        final Err err; Fail(Err e) { super(e.code, null, false, false); err = e; }
    }

    private final class Parser {
        final String s; int i;
        Parser(String s) { this.s = s; }

        Object parseAll() {
            try {
                BigDecimal v = expr();
                skip();
                if (i != s.length()) throw new Fail(Err.VALUE);
                return v;
            } catch (Fail f) { return f.err; }
        }

        BigDecimal expr() {
            BigDecimal v = term();
            for (;;) {
                skip();
                if (eat('+')) v = v.add(term(), MC);
                else if (eat('-')) v = v.subtract(term(), MC);
                else return v;
            }
        }

        BigDecimal term() {
            BigDecimal v = unary();
            for (;;) {
                skip();
                if (eat('*')) v = v.multiply(unary(), MC);
                else if (eat('/')) {
                    BigDecimal d = unary();
                    if (d.signum() == 0) throw new Fail(Err.DIV0);
                    v = v.divide(d, MC);
                } else return v;
            }
        }

        BigDecimal unary() {
            skip();
            if (eat('-')) return unary().negate();
            if (eat('+')) return unary();
            return atom();
        }

        BigDecimal atom() {
            skip();
            if (eat('(')) { BigDecimal v = expr(); skip(); if (!eat(')')) throw new Fail(Err.VALUE); return v; }
            if (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                int j = i;
                while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) j++;
                BigDecimal n = new BigDecimal(s.substring(i, j));
                i = j;
                return n;
            }
            int j = i;
            while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '.' || s.charAt(j) == '_')) j++;
            if (j == i) throw new Fail(Err.VALUE);
            String word = s.substring(i, j);
            i = j;
            skip();
            if (i < s.length() && s.charAt(i) == '(') { i++; return call(canonical(word)); }
            int[] rc = ref(word);
            if (rc == null) throw new Fail(Err.REF);
            return cellNumber(rc[0], rc[1], true);
        }

        BigDecimal call(String fn) {
            List<BigDecimal> vals = new ArrayList<>();
            List<BigDecimal> scalars = new ArrayList<>();
            skip();
            if (!eat(')')) {
                do {
                    skip();
                    int save = i;
                    int[][] range = tryRange();
                    if (range != null) {
                        for (int r = range[0][0]; r <= range[1][0]; r++)
                            for (int c = range[0][1]; c <= range[1][1]; c++) {
                                BigDecimal n = cellNumber(r, c, false);
                                if (n != null) vals.add(n);
                            }
                    } else {
                        i = save;
                        BigDecimal n = expr();
                        vals.add(n);
                        scalars.add(n);
                    }
                    skip();
                } while (eat(',') || eat(';'));
                if (!eat(')')) throw new Fail(Err.VALUE);
            }
            switch (fn) {
                case "SUM": { BigDecimal t = BigDecimal.ZERO; for (BigDecimal v : vals) t = t.add(v, MC); return t; }
                case "AVERAGE": {
                    if (vals.isEmpty()) throw new Fail(Err.DIV0);
                    BigDecimal t = BigDecimal.ZERO; for (BigDecimal v : vals) t = t.add(v, MC);
                    return t.divide(BigDecimal.valueOf(vals.size()), MC);
                }
                case "MIN": return vals.isEmpty() ? BigDecimal.ZERO : Collections.min(vals);
                case "MAX": return vals.isEmpty() ? BigDecimal.ZERO : Collections.max(vals);
                case "COUNT": return BigDecimal.valueOf(vals.size());
                case "ROUND": {
                    if (scalars.size() != 2 || vals.size() != 2) throw new Fail(Err.VALUE);
                    return scalars.get(0).setScale(scalars.get(1).intValue(), RoundingMode.HALF_UP);
                }
                default: throw new Fail(Err.VALUE);
            }
        }

        int[][] tryRange() {
            int j = i;
            while (j < s.length() && Character.isLetterOrDigit(s.charAt(j))) j++;
            if (j >= s.length() || s.charAt(j) != ':') return null;
            int[] a = ref(s.substring(i, j));
            int k = j + 1;
            while (k < s.length() && Character.isLetterOrDigit(s.charAt(k))) k++;
            int[] b = ref(s.substring(j + 1, k));
            if (a == null || b == null) throw new Fail(Err.REF);
            i = k;
            return new int[][]{{Math.min(a[0], b[0]), Math.min(a[1], b[1])}, {Math.max(a[0], b[0]), Math.max(a[1], b[1])}};
        }

        /** A single reference must be a number (empty counts as 0); inside a range text is skipped. */
        BigDecimal cellNumber(int r, int c, boolean single) {
            Object v = value(r, c);
            if (v instanceof Err) throw new Fail((Err) v);
            if (v instanceof BigDecimal) return (BigDecimal) v;
            if (((String) v).isEmpty()) return single ? BigDecimal.ZERO : null;
            if (single) throw new Fail(Err.VALUE);
            return null;
        }

        void skip() { while (i < s.length() && s.charAt(i) == ' ') i++; }
        boolean eat(char c) { if (i < s.length() && s.charAt(i) == c) { i++; return true; } return false; }
    }

    static String canonical(String fn) {
        String f = tech.elonext.ai.util.Text.fold(fn).toUpperCase(Locale.ROOT);
        switch (f) {
            case "SOMA": return "SUM";
            case "MEDIA": return "AVERAGE";
            case "MINIMO": return "MIN";
            case "MAXIMO": return "MAX";
            case "CONT": case "CONT.NUM": return "COUNT";
            case "ARRED": return "ROUND";
            default: return f;
        }
    }

    /** "B3" → {2, 1}; null when malformed. */
    public static int[] ref(String a1) {
        String s = a1.trim().toUpperCase(Locale.ROOT).replace("$", "");
        int i = 0, col = 0;
        while (i < s.length() && s.charAt(i) >= 'A' && s.charAt(i) <= 'Z') { col = col * 26 + (s.charAt(i) - 'A' + 1); i++; }
        if (i == 0 || i > 3 || i == s.length()) return null;
        int row;
        try { row = Integer.parseInt(s.substring(i)); } catch (NumberFormatException e) { return null; }
        if (row < 1) return null;
        return new int[]{row - 1, col - 1};
    }

    public static String name(int row, int col) {
        StringBuilder b = new StringBuilder();
        for (int c = col + 1; c > 0; c = (c - 1) / 26) b.insert(0, (char) ('A' + (c - 1) % 26));
        return b.append(row + 1).toString();
    }

    static BigDecimal toNumber(String s) {
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (t.indexOf(',') >= 0 && t.indexOf('.') < 0) t = t.replace(',', '.');
        else if (t.indexOf(',') >= 0 && t.lastIndexOf(',') > t.lastIndexOf('.')) t = t.replace(".", "").replace(',', '.');
        if (!t.matches("-?\\d+(\\.\\d+)?")) return null;
        return new BigDecimal(t);
    }

    static String show(Object v) {
        if (v instanceof Err) return ((Err) v).code;
        if (v instanceof BigDecimal) {
            BigDecimal d = ((BigDecimal) v).round(new MathContext(12)).stripTrailingZeros();
            return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
        }
        return (String) v;
    }

    static List<List<String>> readDelimited(String text) {
        String t = text.replace("\r\n", "\n").replace('\r', '\n');
        int nl = t.indexOf('\n');
        String first = nl < 0 ? t : t.substring(0, nl);
        char d = first.indexOf('\t') >= 0 ? '\t' : first.indexOf(';') >= 0 ? ';' : ',';
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < t.length() && t.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else quoted = false;
                } else cell.append(ch);
            } else if (ch == '"' && cell.length() == 0) quoted = true;
            else if (ch == d) { row.add(cell.toString().trim()); cell.setLength(0); }
            else if (ch == '\n') { row.add(cell.toString().trim()); cell.setLength(0); rows.add(row); row = new ArrayList<>(); }
            else cell.append(ch);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString().trim()); rows.add(row); }
        return rows;
    }
}
