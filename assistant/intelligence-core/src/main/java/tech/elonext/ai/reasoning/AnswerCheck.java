package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import tech.elonext.ai.util.Text;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;

/**
 * Deterministic checks over text the model wrote or sources it was given. Nothing is rewritten: a wrong sum gets a note
 * with the right value, and sources that disagree are named side by side, so the person decides.
 */
public final class AnswerCheck {
    private AnswerCheck() {}

    /** At most this many sums are checked per answer. */
    public static final int MAX_SUMS = 12;

    private static final String N = "\\d+(?:\\.\\d{3})*(?:,\\d+)?|\\d+\\.\\d+";
    private static final Pattern SUM = Pattern.compile("(?<![\\d.,/^x×*÷+\\-=(])((?:" + N + ")(?: ?[+\\-−–×x*÷/] ?(?:" + N + ")){1,6}) ?= ?(?:R\\$ ?)?(-?(?:" + N + "))(?![\\d%^]|[.,/]\\d| ?[+×x*÷/^=] ?\\d)");
    private static final Pattern SHARE = Pattern.compile("(" + N + ") ?% de (?:R\\$ ?)?(" + N + ") (?:é|=|são|dá|equivale a|corresponde a) (?:R\\$ ?)?(" + N + ")(?![\\d%]|[.,]\\d)");

    /** "12 × 8 = 96, não 94" for each sum in the text that is wrong; empty when all hold or there is none. */
    public static List<String> wrongSums(String answer) {
        List<String> out = new ArrayList<>();
        if (answer == null || answer.length() > 20_000) return out;
        int seen = 0;
        for (Matcher m = SUM.matcher(answer); m.find() && seen < MAX_SUMS; seen++) {
            String e = m.group(1).replaceAll("[−–]", "-").replaceAll("[×x]", "*").replace('÷', '/');
            // "10/12/2026 = …" and hyphenated codes are not sums.
            if (e.matches("\\d{1,2}/\\d{1,2}/\\d{2,4}")) continue;
            verify(out, m.group(1), plain(e), plain(m.group(2)));
        }
        for (Matcher m = SHARE.matcher(answer); m.find() && seen < MAX_SUMS; seen++) verify(out, m.group(1) + "% de " + m.group(2), plain(m.group(1)) + " % " + plain(m.group(2)), plain(m.group(3)));
        return out;
    }

    private static void verify(List<String> out, String shown, String expression, String said) {
        try {
            BigDecimal right = MathEngine.evaluate(expression).value, got = new BigDecimal(said);
            // The answer may round: half a unit of the last digit written is the tolerance.
            BigDecimal slack = BigDecimal.ONE.movePointLeft(Math.max(0, got.scale())).multiply(new BigDecimal("0.51"));
            if (got.scale() <= 0 && right.stripTrailingZeros().scale() <= 0) slack = BigDecimal.ZERO;
            if (right.subtract(got).abs().compareTo(slack) > 0) out.add(shown.trim() + " = " + MathSolver.fmt(right) + ", não " + MathEngine.format(got));
        } catch (ArithmeticException | NumberFormatException ignored) { /* not a sum after all */ }
    }

    private static String plain(String s) { return Entities.plainNumbers(s); }

    // ------------------------------------------------------------------ sources that disagree

    private static final Pattern YEAR = Pattern.compile("\\b(nasc|morr|fale|fund|inaugur|cria|descob|public|lanc|proclam|abol|independ|invent|comec|termin|assin)\\p{L}*\\b[^.!?]{0,60}?\\b(1\\d{3}|20\\d{2})\\b");
    private static final Pattern MEASURE = Pattern.compile("\\b(altura|comprimento|area|populacao|extensao|profundidade|temperatura|distancia|velocidade|duracao|idade|largura|peso)\\b[^.!?]{0,40}?\\b(\\d+(?:\\.\\d{3})*(?:,\\d+)?)(?: ?(mil|milhoes|bilhoes))? ?(km2|km/h|km|m|metros|quilometros|cm|kg|habitantes|pessoas|graus|anos|horas)\\b");

    /**
     * A disagreement between two sources about the same thing (the year of the same event, the same measure in the same
     * unit), or null. Only the first statement of each kind in each source counts, and measures within 5% agree.
     */
    public static String conflict(List<String> texts, List<String> names) {
        for (int i = 0; i < Math.min(texts.size(), 4); i++) for (int j = i + 1; j < Math.min(texts.size(), 4); j++) {
            if (names.get(i).equals(names.get(j))) continue;
            String a = Text.foldSameLength(texts.get(i)), b = Text.foldSameLength(texts.get(j));
            String c = differ(first(YEAR, a, false), first(YEAR, b, false), 0);
            if (c == null) c = differ(first(MEASURE, a, true), first(MEASURE, b, true), 0.05);
            if (c != null) { String[] v = c.split("\\|"); return "As fontes discordam: " + names.get(i) + " diz " + v[0] + " e " + names.get(j) + " diz " + v[1] + "."; }
        }
        return null;
    }

    private static Map<String, String> first(Pattern p, String t, boolean measure) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Matcher m = p.matcher(t); m.find() && out.size() < 20; )
            out.putIfAbsent(measure ? m.group(1) + " " + m.group(4) + (m.group(3) == null ? "" : " " + m.group(3)) : m.group(1), m.group(2));
        return out;
    }

    private static String differ(Map<String, String> a, Map<String, String> b, double tolerance) {
        for (Map.Entry<String, String> e : a.entrySet()) {
            String o = b.get(e.getKey());
            if (o == null || o.equals(e.getValue())) continue;
            double x = Double.parseDouble(plain(e.getValue())), y = Double.parseDouble(plain(o));
            if (Math.abs(x - y) > tolerance * Math.max(x, y)) {
                String unit = e.getKey().indexOf(' ') > 0 ? " " + e.getKey().substring(e.getKey().indexOf(' ') + 1) : "";
                return e.getValue() + unit + "|" + o + unit;
            }
        }
        return null;
    }
}
