package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.*;

/**
 * Exact descriptive statistics (§13 data analysis), deterministic and offline:
 * <ul>
 *   <li>a spoken list ("qual a média de 7, 8,5 e 10", "mediana de 3 5 9 e 12") → the asked statistic;</li>
 *   <li>a CSV/TSV table (from a document or pasted text) → per-column summary of the numeric columns,
 *       and an optional sum grouped by a text column.</li>
 * </ul>
 * Decimal arithmetic in BigDecimal; standard deviation is the sample one (n − 1), as spreadsheets do.
 */
public final class DataAnalysis {
    private DataAnalysis() {}

    public static final class Stats {
        public final int n;
        public final BigDecimal sum, mean, median, min, max, stdev, variance;
        Stats(List<BigDecimal> v) {
            n = v.size();
            List<BigDecimal> s = new ArrayList<>(v);
            Collections.sort(s);
            BigDecimal total = BigDecimal.ZERO;
            for (BigDecimal x : s) total = total.add(x);
            sum = total;
            mean = total.divide(BigDecimal.valueOf(n), MathContext.DECIMAL64);
            median = n % 2 == 1 ? s.get(n / 2) : s.get(n / 2 - 1).add(s.get(n / 2)).divide(BigDecimal.valueOf(2), MathContext.DECIMAL64);
            min = s.get(0);
            max = s.get(n - 1);
            if (n < 2) { stdev = null; variance = null; }
            else {
                BigDecimal ss = BigDecimal.ZERO;
                for (BigDecimal x : s) { BigDecimal d = x.subtract(mean); ss = ss.add(d.multiply(d)); }
                variance = ss.divide(BigDecimal.valueOf(n - 1), MathContext.DECIMAL64);
                stdev = BigDecimal.valueOf(Math.sqrt(variance.doubleValue()));
            }
        }
    }

    public static Stats stats(List<BigDecimal> values) { return values.isEmpty() ? null : new Stats(values); }

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Pattern ASK = Pattern.compile("\\b(media|mediana|soma|somatorio|total|maior|menor|maximo|minimo|desvio padrao|variancia|moda|amplitude|estatisticas?)\\b(?: (?:aritmetica|amostral|populacional|numeros?|desses|destes|dos|das|de|do|da|entre|valores|numeros|notas))*\\s*:?\\s*(.+)$");

    /**
     * Answers a spoken statistic over an explicit list of at least two numbers, or null.
     * "média de 7, 8,5 e 10" → "A média de 7; 8,5; 10 é 8,5." Comma-decimal is read as Portuguese.
     */
    public static String answer(String normalized) {
        Matcher m = ASK.matcher(normalized);
        if (!m.find()) return null;
        String list = tech.elonext.ai.language.Entities.plainNumbers(m.group(2));
        if (!list.matches("[-0-9.,;e ]+")) return null;   // only numbers and separators: "a soma dos ângulos de um triângulo" is not a list
        List<BigDecimal> values = new ArrayList<>();
        Matcher n = NUMBER.matcher(list);
        while (n.find()) values.add(new BigDecimal(n.group()));
        if (values.size() < 2) return null;
        Stats s = stats(values);
        StringBuilder shown = new StringBuilder();
        for (BigDecimal v : values) shown.append(shown.length() == 0 ? "" : "; ").append(MathEngine.format(v));
        String what = m.group(1);
        switch (what) {
            case "media": return "A média de " + shown + " é " + fmt(s.mean) + ".";
            case "mediana": return "A mediana de " + shown + " é " + fmt(s.median) + ".";
            case "soma": case "somatorio": case "total": return "A soma de " + shown + " é " + fmt(s.sum) + ".";
            case "maior": case "maximo": return "O maior de " + shown + " é " + fmt(s.max) + ".";
            case "menor": case "minimo": return "O menor de " + shown + " é " + fmt(s.min) + ".";
            case "amplitude": return "A amplitude de " + shown + " é " + fmt(s.max.subtract(s.min)) + ".";
            case "moda": return mode(values, shown.toString());
            case "variancia": case "desvio padrao": if (normalized.contains("populacional")) return population(what, s, shown.toString());
                if (what.equals("variancia")) return "A variância amostral de " + shown + " é " + fmt(s.variance) + ".";
                return "O desvio padrão amostral de " + shown + " é " + fmt(s.stdev) + ".";
            default: return summary(shown.toString(), s);
        }
    }

    private static String mode(List<BigDecimal> v, String shown) {
        Map<BigDecimal, Integer> n = new TreeMap<>();
        for (BigDecimal x : v) n.merge(x.stripTrailingZeros(), 1, Integer::sum);
        int top = Collections.max(n.values());
        if (top == 1) return "Nenhum valor se repete em " + shown + ", então não há moda.";
        StringBuilder b = new StringBuilder();
        for (Map.Entry<BigDecimal, Integer> e : n.entrySet()) if (e.getValue() == top) b.append(b.length() == 0 ? "" : " e ").append(MathEngine.format(e.getKey()));
        return "A moda de " + shown + " é " + b + " (" + top + " vezes).";
    }

    /** Divided by n, for data that is the whole group; the default is the sample form, divided by n − 1. */
    private static String population(String what, Stats s, String shown) {
        BigDecimal v = s.variance.multiply(BigDecimal.valueOf(s.n - 1)).divide(BigDecimal.valueOf(s.n), MathContext.DECIMAL64);
        return what.equals("variancia") ? "A variância populacional de " + shown + " é " + fmt(v) + "." : "O desvio padrão populacional de " + shown + " é " + fmt(BigDecimal.valueOf(Math.sqrt(v.doubleValue()))) + ".";
    }

    /** True when the normalized text asks for a statistic over a spoken list (number words already as digits). */
    public static boolean asks(String normalized) { return answer(Entities.digits(normalized)) != null; }

    static String summary(String label, Stats s) {
        return label + ": " + s.n + " valores, soma " + fmt(s.sum) + ", média " + fmt(s.mean) + ", mediana " + fmt(s.median)
            + ", mínimo " + fmt(s.min) + ", máximo " + fmt(s.max) + (s.stdev == null ? "" : ", desvio padrão " + fmt(s.stdev)) + ".";
    }

    static String fmt(BigDecimal v) { return MathEngine.format(v.setScale(4, RoundingMode.HALF_EVEN).stripTrailingZeros()); }

    /** Summary of a CSV/TSV table: one line per numeric column; non-numeric cells are counted, never guessed. */
    public static String table(String text, String groupBy) {
        List<String[]> rows = parse(text);
        if (rows.size() < 2) return null;
        String[] head = rows.get(0);
        StringBuilder b = new StringBuilder("Tabela com " + (rows.size() - 1) + " linhas e " + head.length + " colunas.");
        int group = -1;
        for (int c = 0; c < head.length; c++) if (groupBy != null && head[c].trim().equalsIgnoreCase(groupBy.trim())) group = c;
        for (int c = 0; c < head.length; c++) {
            List<BigDecimal> vals = new ArrayList<>();
            int blank = 0, text_ = 0;
            for (int r = 1; r < rows.size(); r++) {
                String cell = c < rows.get(r).length ? rows.get(r)[c].trim() : "";
                BigDecimal v = number(cell);
                if (cell.isEmpty()) blank++; else if (v == null) text_++; else vals.add(v);
            }
            if (vals.size() >= Math.max(1, (rows.size() - 1 - blank) / 2) && !vals.isEmpty()) {
                b.append("\n• ").append(summary(head[c].trim(), stats(vals)));
                if (text_ > 0 || blank > 0) b.append(" (").append(text_).append(" células não numéricas, ").append(blank).append(" vazias ignoradas)");
                if (group >= 0 && group != c) {
                    Map<String, BigDecimal> sums = new TreeMap<>();
                    for (int r = 1; r < rows.size(); r++) {
                        String[] row = rows.get(r);
                        BigDecimal v = c < row.length ? number(row[c].trim()) : null;
                        if (v != null && group < row.length) sums.merge(row[group].trim(), v, BigDecimal::add);
                    }
                    for (Map.Entry<String, BigDecimal> e : sums.entrySet()) b.append("\n   – ").append(e.getKey()).append(": ").append(fmt(e.getValue()));
                }
            }
        }
        return b.toString();
    }

    /** Parses comma, semicolon or tab separated text; quotes keep separators inside a cell. */
    static List<String[]> parse(String text) {
        String[] lines = text.replace("\r", "").split("\n");
        char sep = '\t';
        if (lines[0].indexOf('\t') < 0) sep = lines[0].chars().filter(ch -> ch == ';').count() >= lines[0].chars().filter(ch -> ch == ',').count() && lines[0].indexOf(';') >= 0 ? ';' : ',';
        List<String[]> out = new ArrayList<>();
        for (String l : lines) {
            if (l.trim().isEmpty()) continue;
            List<String> cells = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean quoted = false;
            for (int i = 0; i < l.length(); i++) {
                char ch = l.charAt(i);
                if (ch == '"') { if (quoted && i + 1 < l.length() && l.charAt(i + 1) == '"') { cur.append('"'); i++; } else quoted = !quoted; }
                else if (ch == sep && !quoted) { cells.add(cur.toString()); cur.setLength(0); }
                else cur.append(ch);
            }
            cells.add(cur.toString());
            out.add(cells.toArray(new String[0]));
        }
        return out;
    }

    /** "1.234,56", "1234.56", "R$ 10", "15%" → number; anything else → null. */
    static BigDecimal number(String cell) {
        String t = cell.replaceAll("^(?:R\\$|US\\$|\\$|€)\\s*", "").replaceAll("\\s*%$", "").trim();
        if (t.matches("-?\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?")) t = t.replace(".", "").replace(',', '.');
        else if (t.matches("-?\\d+,\\d+")) t = t.replace(',', '.');
        else if (t.matches("-?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?")) t = t.replace(",", "");
        return t.matches("-?\\d+(?:\\.\\d+)?") ? new BigDecimal(t) : null;
    }
}
