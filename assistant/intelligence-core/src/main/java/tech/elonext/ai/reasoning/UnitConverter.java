package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/** Unit conversion by exact factors (length, mass, volume, time, data, speed, area) and affine temperature. */
public final class UnitConverter {
    private static final class Unit {
        final String dim; final BigDecimal factor;
        Unit(String dim, String factor) { this.dim = dim; this.factor = new BigDecimal(factor); }
    }

    private static final Map<String, Unit> UNITS = new LinkedHashMap<>();
    private static void u(String dim, String factor, String... names) { for (String n : names) UNITS.put(n, new Unit(dim, factor)); }
    static {
        u("len", "1", "m", "metro", "metros");
        u("len", "1000", "km", "quilometro", "quilometros", "kilometro", "kilometros");
        u("len", "0.01", "cm", "centimetro", "centimetros");
        u("len", "0.001", "mm", "milimetro", "milimetros");
        u("len", "1609.344", "milha", "milhas", "mi");
        u("len", "0.3048", "pe", "pes", "ft");
        u("len", "0.0254", "polegada", "polegadas", "pol");
        u("len", "0.9144", "jarda", "jardas");
        u("mass", "1", "kg", "quilo", "quilos", "quilograma", "quilogramas");
        u("mass", "0.001", "g", "grama", "gramas");
        u("mass", "0.45359237", "libra", "libras", "lb", "lbs");
        u("mass", "0.028349523125", "onca", "oncas", "oz");
        u("mass", "1000", "tonelada", "toneladas", "t");
        u("vol", "1", "l", "litro", "litros");
        u("vol", "0.001", "ml", "mililitro", "mililitros");
        u("vol", "3.785411784", "galao", "galoes");
        u("vol", "1000", "m3", "metro cubico", "metros cubicos");
        u("time", "1", "segundo", "segundos", "s");
        u("time", "60", "minuto", "minutos");
        u("time", "3600", "hora", "horas");
        u("time", "86400", "dia", "dias");
        u("time", "604800", "semana", "semanas");
        u("time", "31557600", "ano", "anos");
        u("data", "1", "byte", "bytes", "b");
        u("data", "1024", "kb", "kilobyte", "kilobytes");
        u("data", "1048576", "mb", "megabyte", "megabytes");
        u("data", "1073741824", "gb", "gigabyte", "gigabytes");
        u("data", "1099511627776", "tb", "terabyte", "terabytes");
        u("speed", "1", "m/s", "metros por segundo", "metro por segundo");
        u("speed", "0.27777777777777777778", "km/h", "kmh", "quilometros por hora", "quilometro por hora", "km por hora");
        u("speed", "0.44704", "mph", "milhas por hora");
        u("area", "1", "m2", "metro quadrado", "metros quadrados");
        u("area", "10000", "hectare", "hectares", "ha");
        u("area", "1000000", "km2", "quilometro quadrado", "quilometros quadrados");
    }

    public static final class Result {
        public final BigDecimal value; public final String from, to; public final BigDecimal amount;
        /** The amount as it was said ("1 hora e 20 minutos"), or null. */
        private String said;
        Result(BigDecimal amount, String from, BigDecimal value, String to) { this.amount = amount; this.from = from; this.value = value; this.to = to; }
        public String formatted() { return (said == null ? MathEngine.format(amount) + " " + from : said) + " = " + MathEngine.format(value) + " " + to; }
    }

    /** True for a unit this converter knows ("metros", "km", "fahrenheit"), on folded text. */
    public static boolean isUnit(String folded) {
        String u = folded == null ? "" : folded.trim();
        return UNITS.containsKey(u) || tempUnit(u) != null;
    }

    private static final String TEMP = "(celsius|graus celsius|c|fahrenheit|graus fahrenheit|f|kelvin|k)";

    /** Converts "10 km em milhas", "30 celsius para fahrenheit", "quantos minutos tem 3 horas"; null if not a conversion. */
    public static Result convert(String normalized) {
        String t = Entities.plainNumbers(Entities.digits(normalized));
        Result spoken = spoken(t);
        if (spoken != null) return spoken;
        Matcher q = Pattern.compile("quant[oa]s? (?:graus )?([a-z/0-9 ]+?) (?:tem|ha|sao|cabem em|equivalem a|da|dao) (?:um[a]? |\\b)?(\\d+(?:\\.\\d+)?)? ?([a-z/0-9 ]+?)$").matcher(t);
        String amount = null, from = null, to = null;
        if (q.find()) { to = q.group(1); amount = q.group(2) == null ? "1" : q.group(2); from = q.group(3); }
        else {
            Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?) ?(?:graus )?([a-z/0-9 ]+?) (?:em|para|pra|to|in) (?:graus )?([a-z/0-9 ]+?)$").matcher(t);
            if (!m.find()) return null;
            amount = m.group(1); from = m.group(2); to = m.group(3);
        }
        from = clean(from); to = clean(to);
        BigDecimal a = new BigDecimal(amount);
        BigDecimal temp = temperature(a, from, to);
        if (temp != null) return new Result(a, from, temp, to);
        Unit f = UNITS.get(from), d = UNITS.get(to);
        if (f == null || d == null || !f.dim.equals(d.dim)) return null;
        return new Result(a, from, a.multiply(f.factor, MathContext.DECIMAL128).divide(d.factor, MathContext.DECIMAL128), to);
    }

    private static final String AMOUNT = "(?:\\d+(?:\\.\\d+)?|meia|meio)";
    /** "5 km são quantos metros", "2 horas e 45 minutos dá quantos minutos", "212 fahrenheit é quanto em celsius". */
    private static final Pattern SPOKEN = Pattern.compile("^(?:(?:me|diz|fala|sabe|dizer|se|entao|mano|jarvis|elonext|it|e) )*(" + AMOUNT + " ?[a-z].*?) (?:(?:e|eh|sao|da|dao|tem|vale|valem|faz|fazem|equivalem? a|correspondem? a|vira|viram|fica|ficam|seria|seriam) (?:igual a )?(?:a )?(?:quant[oa]s|quanto(?: (?:e|da|fica))? em)|(?:em|para) quant[oa]s) (.+)$");
    private static final Pattern ASKED = Pattern.compile("^quant[oa]s ([a-z/0-9 ]+?) (?:e|eh|sao|da|dao|tem|ha|cabem|vale|valem|equivalem a)(?: em)? (" + AMOUNT + " ?[a-z].*)$|^quanto (?:e|da|vale|sao|fica|ficam)(?: que e)? (" + AMOUNT + " ?[a-z].*?) (?:em|para) (.+)$");

    private static Result spoken(String t) {
        String base = null, s = t.replaceAll("[?!()]", " ").replaceAll("\\s+", " ").trim();
        Matcher k = Pattern.compile("^(.*?) (?:usando|considerando|com|na)(?: a)?(?: base)?(?: de)? (1000|1024)$").matcher(s);
        if (k.matches()) { s = k.group(1); base = k.group(2); }
        s = s.replaceAll("(?: (?:mesmo|por favor|para mim|ai|mano|hein|vei|no total|ao todo|exatamente))+$", "");
        Matcher m = SPOKEN.matcher(s);
        String from, to;
        if (m.matches()) { from = m.group(1); to = m.group(2); }
        else if ((m = ASKED.matcher(s)).matches()) { from = m.group(2) != null ? m.group(2) : m.group(3); to = m.group(1) != null ? m.group(1) : m.group(4); }
        else return null;
        to = to.replaceFirst("^graus ", "").trim();
        // "2 horas e meia", "3 quilos e 200 gramas": every part in the same dimension, the smaller after the larger.
        BigDecimal sum = BigDecimal.ZERO, last = null;
        String dim = null, unit = null, first = null;
        int parts = 0;
        for (String p : from.split(" e (?=\\d|mei[oa]\\b)| (?=\\d)")) {
            Matcher q = Pattern.compile("^(" + AMOUNT + ") ?(?:graus )?([a-z][a-z/0-9 ]*)?$").matcher(p.trim());
            if (!q.matches()) return null;
            BigDecimal a = q.group(1).startsWith("mei") ? new BigDecimal("0.5") : new BigDecimal(q.group(1));
            String u = q.group(2) == null ? null : q.group(2).trim();
            if (parts++ == 0) {
                if (u == null) return null;
                BigDecimal temp = temperature(a, u, to);
                if (temp != null) return from.contains(" e ") || base != null ? null : new Result(a, u, temp, to);
            } else if (u == null) { if (!q.group(1).startsWith("mei") || parts != 2) return null; u = unit; }
            Unit f = UNITS.get(u);
            if (f == null || dim != null && !dim.equals(f.dim) || last != null && f.factor.compareTo(last) > 0) return null;
            sum = sum.add(a.multiply(f.factor, MathContext.DECIMAL128));
            dim = f.dim; last = f.factor; unit = u;
            if (first == null) first = u;
        }
        Unit d = UNITS.get(to), f = UNITS.get(first);
        if (d == null || f == null || !d.dim.equals(dim) || parts > 3 || base != null && (!dim.equals("data") || parts > 1)) return null;
        BigDecimal amount = sum.divide(f.factor, MathContext.DECIMAL128), v = sum.divide(d.factor, MathContext.DECIMAL128);
        if ("1000".equals(base)) {
            int steps = power(f.factor) - power(d.factor);
            v = steps >= 0 ? amount.multiply(BigDecimal.valueOf(1000).pow(steps)) : amount.divide(BigDecimal.valueOf(1000).pow(-steps), MathContext.DECIMAL128);
        }
        Result r = new Result(amount.setScale(12, RoundingMode.HALF_EVEN).stripTrailingZeros(), first, v, to);
        if (parts > 1 || from.startsWith("mei")) r.said = from.replace('.', ',');
        return r;
    }
    private static int power(BigDecimal factor) { int n = 0; for (BigDecimal f = factor; f.compareTo(BigDecimal.valueOf(1024)) >= 0; f = f.divide(BigDecimal.valueOf(1024), MathContext.DECIMAL128)) n++; return n; }

    private static String clean(String s) {
        s = s.trim().replaceAll("^(de|do|da|em|um|uma) ", "").replaceAll(" (de|do|da)$", "");
        if (UNITS.containsKey(s)) return s;
        // tolerate a trailing word like "converter 2 litros para mililitros agora"
        for (String n : UNITS.keySet()) if (s.equals(n) || s.startsWith(n + " ")) return n;
        return s;
    }

    private static String tempUnit(String s) {
        if (!s.matches(TEMP)) return null;
        return s.contains("celsius") || s.equals("c") ? "C" : s.contains("fahrenheit") || s.equals("f") ? "F" : "K";
    }

    private static BigDecimal temperature(BigDecimal v, String from, String to) {
        String f = tempUnit(from), t = tempUnit(to);
        if (f == null || t == null) return null;
        MathContext mc = MathContext.DECIMAL64;
        BigDecimal c = f.equals("C") ? v : f.equals("F") ? v.subtract(BigDecimal.valueOf(32)).multiply(BigDecimal.valueOf(5)).divide(BigDecimal.valueOf(9), mc) : v.subtract(new BigDecimal("273.15"));
        return t.equals("C") ? c : t.equals("F") ? c.multiply(BigDecimal.valueOf(9)).divide(BigDecimal.valueOf(5), mc).add(BigDecimal.valueOf(32)) : c.add(new BigDecimal("273.15"));
    }
}
