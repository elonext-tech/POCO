package tech.elonext.ai.reasoning;

import tech.elonext.ai.reasoning.MathSolver.Answer;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/**
 * School physics by its formulas (module 12): the word names what is asked, the units say what each number is, and the
 * formula runs only when the units it needs are there, each once, with nothing left over. The formula used is shown.
 */
final class PhysicsMath {
    private PhysicsMath() {}

    private static final MathContext MC = MathContext.DECIMAL64;
    /** Unit as written → {symbol of the quantity, factor to its base unit}. Longest first. */
    private static final String[][] UNITS = {
        {"m\\s?/\\s?s\\s?(?:²|2|\\^2)|metros? por segundo (?:ao quadrado|por segundo)", "a", "1"},
        {"km\\s?/\\s?h|quilometros? por hora", "v", "/3.6"}, {"m\\s?/\\s?s|metros? por segundo", "v", "1"},
        {"cm\\s?(?:³|3|\\^3)|centimetros? cubicos?|ml|mililitros?", "V", "0.000001"}, {"m\\s?(?:³|3|\\^3)|metros? cubicos?", "V", "1"}, {"l|litros?", "V", "0.001"},
        {"cm\\s?(?:²|2|\\^2)|centimetros? quadrados?", "S", "0.0001"}, {"m\\s?(?:²|2|\\^2)|metros? quadrados?", "S", "1"},
        {"kw|quilowatts?", "P", "1000"}, {"w|watts?", "P", "1"}, {"v|volts?", "U", "1"}, {"ohms?|Ω|ω", "R", "1"}, {"ma|miliamperes?", "I", "0.001"}, {"a|amperes?", "I", "1"},
        {"kg|quilos?|quilogramas?", "m", "1"}, {"g|gramas?", "m", "0.001"}, {"n|newtons?", "F", "1"}, {"j|joules?", "E", "1"},
        {"km|quilometros?", "d", "1000"}, {"cm|centimetros?", "d", "0.01"}, {"m|metros?", "d", "1"},
        {"h|horas?", "t", "3600"}, {"min|minutos?", "t", "60"}, {"s|segundos?", "t", "1"}, {"dias?", "D", "1"},
    };
    private static final Pattern AMOUNT;
    static {
        StringBuilder b = new StringBuilder("(?<![\\w.,])(\\d+(?:[.,]\\d+)?)\\s?(?:");
        for (int i = 0; i < UNITS.length; i++) b.append(i == 0 ? "(" : "|(").append(UNITS[i][0]).append(")");
        AMOUNT = Pattern.compile(b.append(")(?![\\p{L}\\p{N}²³])").toString());
    }
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.,])\\d+(?:[.,]\\d+)?");

    private static final class Data {
        final Map<String, BigDecimal> q = new HashMap<>(), raw = new HashMap<>();
        final Map<String, String> unit = new HashMap<>();
        boolean only(String... keys) { return q.size() == keys.length && q.keySet().containsAll(Arrays.asList(keys)); }
        BigDecimal v(String k) { return q.get(k); }
    }

    /** {@code said}: the sentence in lower case, without accents, with its units as written. */
    static Answer solve(String said) {
        String t = said.toLowerCase(Locale.ROOT);
        if (!t.matches("(?s).*(?:velocidade media|forca|energia (?:cinetica|potencial)|corrente|amper|tensao|voltagem|resistencia|potencia|densidade|pressao|trabalho|gast|consom|consum|peso).*")) return null;
        Data d = new Data();
        Matcher m = AMOUNT.matcher(t);
        int found = 0, numbers = 0;
        while (m.find()) {
            int i = 0;
            while (m.group(i + 2) == null) i++;
            BigDecimal n = new BigDecimal(m.group(1).replace(',', '.'));
            if (d.q.containsKey(UNITS[i][1])) return null;   // the same kind twice: which one is which is not known
            d.q.put(UNITS[i][1], UNITS[i][2].startsWith("/") ? n.divide(new BigDecimal(UNITS[i][2].substring(1)), MC) : n.multiply(new BigDecimal(UNITS[i][2]), MC));
            d.raw.put(UNITS[i][1], n);
            d.unit.put(UNITS[i][1], m.group(i + 2));
            found++;
        }
        for (Matcher k = NUMBER.matcher(t.replaceAll("(?:m|cm|s)\\s?\\^?[23]\\b", "")); k.find(); ) numbers++;
        if (numbers != found) return null;
        if (t.contains("velocidade media") && d.only("d", "t")) {
            BigDecimal ms = div(d.v("d"), d.v("t"));
            boolean road = d.unit.get("d").startsWith("k") || d.unit.get("d").startsWith("quilometro");
            return road ? say(ms.multiply(new BigDecimal("3.6"), MC), " km/h", "distância ÷ tempo") : say(ms, " m/s", "distância ÷ tempo");
        }
        if (t.contains("cinetica") && d.only("m", "v")) return say(d.v("m").multiply(d.v("v").pow(2), MC).divide(BigDecimal.valueOf(2), MC), " J", "massa × velocidade² ÷ 2, com a velocidade em m/s");
        if (t.contains("energia potencial") && d.only("m", "d")) return say(d.v("m").multiply(G, MC).multiply(d.v("d"), MC), " J", "massa × gravidade × altura, com gravidade de 9,8 m/s²; com 10 m/s² dá " + number(d.v("m").multiply(BigDecimal.TEN, MC).multiply(d.v("d"), MC)) + " J");
        if (t.matches("(?s).*\\bforca\\b.*") && d.only("m", "a")) return say(d.v("m").multiply(d.v("a"), MC), " N", "força = massa × aceleração");
        if (t.matches("(?s).*\\btrabalho\\b.*") && d.only("F", "d")) return say(d.v("F").multiply(d.v("d"), MC), " J", "trabalho = força × distância");
        if (t.contains("pressao") && d.only("F", "S")) return say(div(d.v("F"), d.v("S")), " Pa", "pressão = força ÷ área");
        if (t.contains("densidade") && d.only("m", "V")) {
            BigDecimal si = div(d.v("m"), d.v("V"));
            return say(si.divide(BigDecimal.valueOf(1000), MC), " g/cm³", "densidade = massa ÷ volume; são " + number(si) + " kg/m³");
        }
        if (t.matches("(?s).*(?:corrente|amper).*")) {
            if (d.only("U", "R")) return say(div(d.v("U"), d.v("R")), " A", "corrente = tensão ÷ resistência");
            if (d.only("P", "U")) return say(div(d.v("P"), d.v("U")), " A", "corrente = potência ÷ tensão");
        }
        if (t.matches("(?s).*(?:tensao|voltagem).*")) {
            if (d.only("I", "R")) return say(d.v("I").multiply(d.v("R"), MC), " V", "tensão = resistência × corrente");
            if (d.only("P", "I")) return say(div(d.v("P"), d.v("I")), " V", "tensão = potência ÷ corrente");
        }
        if (t.contains("resistencia") && d.only("U", "I")) return say(div(d.v("U"), d.v("I")), " Ω", "resistência = tensão ÷ corrente");
        if (t.contains("potencia") && d.only("U", "I")) return say(d.v("U").multiply(d.v("I"), MC), " W", "potência = tensão × corrente");
        if (t.contains("potencia") && d.only("U", "R")) return say(div(d.v("U").pow(2), d.v("R")), " W", "potência = tensão² ÷ resistência");
        if (t.matches("(?s).*(?:gast|consom|consum).*") && d.v("P") != null && d.v("t") != null && !t.matches("(?s).*(?:reais|real|tarifa|r\\$).*")) {
            boolean daily = t.matches("(?s).*(?:por dia|todo dia|todos os dias|diari).*"), month = t.matches("(?s).*(?:por mes|em um mes|no mes|ao mes|mensal|em 1 mes).*");
            BigDecimal kwh = d.v("P").multiply(d.v("t"), MC).divide(BigDecimal.valueOf(3_600_000), MC);
            BigDecimal days = d.v("D") != null ? d.v("D") : daily && month ? BigDecimal.valueOf(30) : null;
            if (d.only("P", "t") && !month) return say(kwh, " kWh" + (daily ? " por dia" : ""), "potência em kW × horas");
            if (days != null && (d.only("P", "t") || d.only("P", "t", "D"))) return say(kwh.multiply(days, MC), " kWh", "potência em kW × horas por dia × " + number(days) + " dias. Multiplique pela tarifa da sua conta para saber em reais");
        }
        return null;
    }

    private static final BigDecimal G = new BigDecimal("9.8");
    private static BigDecimal div(BigDecimal a, BigDecimal b) { return b.signum() == 0 ? null : a.divide(b, MC); }
    private static String number(BigDecimal v) { return v.setScale(v.abs().compareTo(BigDecimal.ONE) < 0 ? 4 : 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ','); }
    private static Answer say(BigDecimal v, String unit, String how) { return v == null ? null : new Answer("física", "São " + number(v) + unit + ". A conta: " + how + ".", v); }
}
