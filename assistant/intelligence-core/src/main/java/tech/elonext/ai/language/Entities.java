package tech.elonext.ai.language;

import java.time.*;
import java.util.*;
import java.util.regex.*;

/**
 * Deterministic entity recognition for pt-BR: spelled numbers, clock times, relative dates and
 * durations. Input is normalized text (see {@link Normalizer}). Ambiguous values are not invented:
 * "às 7" without a period resolves to the next 7 o'clock after now.
 */
public final class Entities {
    private Entities() {}

    private static final Map<String, Long> UNITS = new HashMap<>();
    static {
        String[] u = {"zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze", "treze",
            "catorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove"};
        for (int i = 0; i < u.length; i++) UNITS.put(u[i], (long) i);
        UNITS.put("uma", 1L); UNITS.put("duas", 2L); UNITS.put("quatorze", 14L);
        String[] t = {"vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa"};
        for (int i = 0; i < t.length; i++) UNITS.put(t[i], (long) (20 + 10 * i));
        String[][] h = {{"cem", "100"}, {"cento", "100"}, {"duzentos", "200"}, {"duzentas", "200"}, {"trezentos", "300"}, {"quatrocentos", "400"},
            {"quinhentos", "500"}, {"seiscentos", "600"}, {"setecentos", "700"}, {"oitocentos", "800"}, {"novecentos", "900"}};
        for (String[] x : h) UNITS.put(x[0], Long.parseLong(x[1]));
    }

    /**
     * Replaces spelled-out numbers with digits: "vinte e cinco" → "25", "mil e duzentos" → "1200", "5 mil" → "5000",
     * "meia hora" stays. Only what is one number in Portuguese is joined: "doze e dezoito" stays two numbers.
     */
    public static String digits(String normalized) {
        String[] w = normalized.split(" ");
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < w.length) {
            if (i + 1 < w.length && scale(w[i + 1]) > 0 && w[i].matches("\\d+(?:[.,]\\d+)?")) {   // "5 mil", "2,5 milhoes"
                java.math.BigDecimal v = new java.math.BigDecimal(plainNumbers(w[i])).multiply(java.math.BigDecimal.valueOf(scale(w[i + 1])));
                long[] rest = scale(w[i + 1]) == 1000 ? tail(w, i + 2) : new long[] {0, i + 2};   // "5 mil e duzentos"
                append(out, v.add(java.math.BigDecimal.valueOf(rest[0])).stripTrailingZeros().toPlainString().replace('.', ','));
                i = (int) rest[1];
                continue;
            }
            long[] n = number(w, i);
            if (n == null) { append(out, w[i]); i++; continue; }
            int j = (int) n[1];
            // "um"/"uma" alone are articles far more often than numbers ("um poema"); keep them unless followed by a unit word.
            boolean article = j == i + 1 && (w[i].equals("um") || w[i].equals("uma")) && !(i + 1 < w.length && w[i + 1].matches("(hora|horas|minuto|minutos|dia|dias|semana|semanas|mes|meses|ano|anos|km|metro|metros|litro|litros|quilo|quilos|kg|segundo|segundos)"));
            if (article) { append(out, w[i]); i++; continue; }
            append(out, Long.toString(n[0]));
            i = j;
        }
        return out.toString();
    }

    private static long scale(String w) { return w.equals("mil") ? 1000 : w.matches("milhao|milhoes") ? 1_000_000 : w.matches("bilhao|bilhoes") ? 1_000_000_000 : 0; }

    /** {value, end} of the number that starts at i, or null. */
    private static long[] number(String[] w, int i) {
        long total = 0, last = Long.MAX_VALUE;
        int j = i;
        while (j < w.length) {
            int at = j > i && w[j].equals("e") ? j + 1 : j;
            if (at >= w.length) break;
            long[] g = scale(w[at]) > 0 ? new long[] {1, at} : below1000(w, at);
            if (g == null) break;
            long sc = g[1] < w.length ? scale(w[(int) g[1]]) : 0;
            if (sc == 0) sc = 1; else g[1]++;
            if (sc >= last || j > i && last < 1000) break;   // "mil e dois mil" are two numbers
            total += g[0] * sc;
            last = sc;
            j = (int) g[1];
            if (sc == 1) break;
        }
        return j == i ? null : new long[] {total, j};
    }

    /** What may follow "5 mil": "e duzentos", "quinhentos". */
    private static long[] tail(String[] w, int i) {
        int at = i < w.length && w[i].equals("e") ? i + 1 : i;
        long[] g = at < w.length && !w[at].matches("um|uma") ? below1000(w, at) : null;
        return g == null || g[1] < w.length && scale(w[(int) g[1]]) > 0 ? new long[] {0, i} : g;
    }

    private static long[] below1000(String[] w, int i) {
        Long v = UNITS.get(w[i]);
        if (v == null) return null;
        long total = v; int j = i + 1;
        long room = w[i].equals("cem") ? 0 : v >= 100 ? 100 : v >= 20 ? 10 : 0;   // what a following word must be below
        while (room > 0 && j < w.length) {
            int at = w[j].equals("e") ? j + 1 : j;
            Long n = at < w.length ? UNITS.get(w[at]) : null;
            if (n == null || n == 0 || n >= room) break;
            total += n;
            room = room == 100 && n >= 20 ? 10 : 0;
            j = at + 1;
        }
        return new long[] {total, j};
    }

    /** Brazilian numerals as the code reads them: "1.500,75" → "1500.75", "2,5" → "2.5"; "2.5" stays. */
    public static String plainNumbers(String t) {
        Matcher m = Pattern.compile("(?<![\\d.,])[1-9]\\d{0,2}(?:\\.\\d{3})+(?![\\d.])").matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, m.group().replace(".", ""));
        return m.appendTail(b).toString().replaceAll("(\\d),(\\d)", "$1.$2");
    }

    private static void append(StringBuilder b, String s) { if (b.length() > 0) b.append(' '); b.append(s); }

    private static final Pattern CLOCK = Pattern.compile("\\b(?:as |a |para as |pras )?(\\d{1,2})(?:(?: ?h ?| ?horas? ?|:)(\\d{2})?| e (meia|\\d{1,2}))?(?: (da manha|da tarde|da noite|da madrugada))?\\b");
    private static final Pattern IN_DURATION = Pattern.compile("\\b(?:em|daqui a|daqui|dentro de) (\\d+|meia) (segundos?|minutos?|horas?|dias?|semanas?)\\b");

    /** "às 7 e meia da noite" → 19:30. Returns null when no clock time is present. */
    public static LocalTime clock(String text) {
        String t = digits(text).replaceFirst("\\bas \\d+ (?!horas\\b)[a-z]{2,}s\\b(?=.*\\bas \\d)", "");     // "lavar as 2 camisas às 9": the first number counts things
        Matcher m = Pattern.compile("\\b(?:as|a|para as|pras|ao meio dia|meio dia|meia noite)\\b.*").matcher(t);
        if (t.contains("meio dia")) return LocalTime.NOON;
        if (t.contains("meia noite")) return LocalTime.MIDNIGHT;
        if (!m.find()) return null;
        Matcher c = CLOCK.matcher(t.substring(m.start()));
        if (!c.find()) return null;
        int h = Integer.parseInt(c.group(1));
        int min = 0;
        if (c.group(2) != null) min = Integer.parseInt(c.group(2));
        else if (c.group(3) != null) min = c.group(3).equals("meia") ? 30 : Integer.parseInt(c.group(3));
        String period = c.group(4);
        if (period != null && (period.endsWith("tarde") || period.endsWith("noite")) && h < 12) h += 12;
        if (h > 23 || min > 59) return null;
        return LocalTime.of(h, min);
    }

    /** "em 10 minutos" → 600000 ms; null when absent. */
    public static Long inDurationMs(String text) {
        Matcher m = IN_DURATION.matcher(digits(text));
        if (!m.find()) return null;
        double n = m.group(1).equals("meia") ? 0.5 : Double.parseDouble(m.group(1));
        String u = m.group(2);
        long unit = u.startsWith("segundo") ? 1000L : u.startsWith("minuto") ? 60_000L : u.startsWith("hora") ? 3_600_000L : u.startsWith("dia") ? 86_400_000L : 604_800_000L;
        return (long) (n * unit);
    }

    private static final String[] WEEKDAYS = {"segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo"};
    private static final String[] MONTHS = {"janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"};

    /** "a segunda parcela", "quinta série": an ordinal, not a day of the week. */
    private static final String NOT_ORDINAL = "(?! (?:parcelas?|vias?|vez|doses?|fases?|etapas?|series?|temporada|prestacao|guerra|opcao|chamada|edicao|colocad[oa]|maior|melhor|pergunta|questao)\\b)";

    /** Relative or absolute date in the text ("hoje", "amanha", "depois de amanha", "sexta", "25 de dezembro"); null when absent. */
    public static LocalDate date(String text, LocalDate today) {
        String t = digits(text);
        if (t.contains("depois de amanha")) return today.plusDays(2);
        if (t.contains("amanha")) return today.plusDays(1);
        if (t.contains("anteontem")) return today.minusDays(2);
        if (t.contains("ontem")) return today.minusDays(1);
        if (t.matches(".*\\bhoje\\b.*")) return today;
        Matcher dm = Pattern.compile("\\b(\\d{1,2}) de (" + String.join("|", MONTHS) + ")(?: de (\\d{4}))?").matcher(t);
        if (dm.find()) {
            int day = Integer.parseInt(dm.group(1));
            int month = Arrays.asList(MONTHS).indexOf(dm.group(2)) + 1;
            int year = dm.group(3) != null ? Integer.parseInt(dm.group(3)) : today.getYear();
            try {
                LocalDate d = LocalDate.of(year, month, day);
                if (dm.group(3) == null && d.isBefore(today)) d = d.plusYears(1);
                return d;
            } catch (DateTimeException e) { return null; }
        }
        Matcher num = Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?\\b").matcher(t);
        if (num.find()) {
            try {
                int y = num.group(3) == null ? today.getYear() : Integer.parseInt(num.group(3));
                if (y < 100) y += 2000;
                return LocalDate.of(y, Integer.parseInt(num.group(2)), Integer.parseInt(num.group(1)));
            } catch (DateTimeException e) { return null; }
        }
        for (int i = 0; i < WEEKDAYS.length; i++) {
            if (t.matches(".*\\b" + WEEKDAYS[i] + "\\b" + NOT_ORDINAL + ".*")) {
                DayOfWeek target = DayOfWeek.of(i + 1);
                int delta = (target.getValue() - today.getDayOfWeek().getValue() + 7) % 7;
                return today.plusDays(delta == 0 ? 7 : delta);
            }
        }
        return null;
    }

    private static final Pattern DAY_NUMBER = Pattern.compile("\\bdia \\d{1,2}\\b(?:/\\d{1,2}(?:/\\d{2,4})?)?|\\b\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?\\b|\\b\\d{1,2} de (?:" + String.join("|", MONTHS) + ")(?: de \\d{4})?\\b");

    /** The next day with this number; a month without it is skipped. Null when no month has it. */
    private static LocalDate next(int day, LocalDate today) {
        if (day < 1 || day > 31) return null;
        for (LocalDate m = today.withDayOfMonth(1); ; m = m.plusMonths(1))
            if (day <= m.lengthOfMonth() && !m.withDayOfMonth(day).isBefore(today)) return m.withDayOfMonth(day);
    }

    /** For a reminder: "hoje às oito" said at ten in the morning is eight in the evening. What has no later reading stays in the past. */
    public static ZonedDateTime ahead(String text, ZonedDateTime now) {
        ZonedDateTime z = when(text, now);
        return z == null || z.isAfter(now) || z.getHour() >= 12 || !z.toLocalDate().equals(now.toLocalDate()) || digits(text).matches(".*\\bda (?:manha|madrugada)\\b.*") ? z : z.plusHours(12);
    }

    /** Combines date, clock time and "em N minutos" into one instant; null when the text has no time reference. */
    public static ZonedDateTime when(String text, ZonedDateTime now) {
        Long in = inDurationMs(text);
        if (in != null) return now.plusNanos(in * 1_000_000L);
        LocalDate d = date(text, now.toLocalDate());
        String t = digits(text);
        LocalTime c = clock(DAY_NUMBER.matcher(t).replaceAll(" ").replaceAll(" +", " ").trim());     // "a conta dia 5" is a day, not five o'clock
        Matcher day = Pattern.compile("\\bdia (\\d{1,2})\\b(?!/)").matcher(t);
        if (d == null && day.find()) d = next(Integer.parseInt(day.group(1)), now.toLocalDate());
        if (d == null && c == null) return null;
        if (c == null) c = LocalTime.of(9, 0);
        if (d == null) {
            ZonedDateTime z = now.with(c).withSecond(0).withNano(0);
            if (!z.isAfter(now)) {
                // "às 7" in the evening without a period: next 7 o'clock, morning or evening, whichever comes first.
                ZonedDateTime pm = c.getHour() < 12 ? z.plusHours(12) : null;
                z = pm != null && pm.isAfter(now) ? pm : z.plusDays(1);
            }
            return z;
        }
        return ZonedDateTime.of(d, c, now.getZone());
    }
}
