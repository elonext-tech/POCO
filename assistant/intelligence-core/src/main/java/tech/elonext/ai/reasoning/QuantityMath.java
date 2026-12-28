package tech.elonext.ai.reasoning;

import tech.elonext.ai.reasoning.MathSolver.Answer;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/**
 * Sums told as a story, solved by the units instead of by the wording: every number becomes a quantity with its unit
 * ("8 reais por entrega", "23 entregas"), the question names the unit wanted, and only one way of multiplying and dividing
 * the quantities can give that unit. Differences, percentages and rates in time follow the same rule: every number of
 * the text must have a role, and a word that changes the sum (desconto, juros, metade…) means no answer. Called last.
 */
final class QuantityMath {
    private QuantityMath() {}

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final String MONEY = "(?:reais|real|contos?|pilas?|paus?|mangos?|dinheiros?)", N = "(\\d+(?:\\.\\d+)?)";
    /** Never a unit: what follows a number without being the thing counted. */
    private static final Pattern NOT_UNIT = Pattern.compile("(?:de|do|da|dos|das|e|a|o|as|os|em|no|na|nos|nas|por|para|com|cada|que|quanto|quantos|quantas|ao|ou|mais|menos|se|eu|ele|ela|me|meu|minha|hoje|ontem|agora|ai|la|so|ja|foi|foram|fica|ficou|deu|da|gastei|gasto|paguei|tenho|tinha|usei|uso|vou|vai|sao|esta|estou|x|vezes|compro|comprei|recebi|total|falta|faltam|sobra|sobrou|qual|quero|preciso|venci|perdi|errei|acertei|vieram|vendo|vendi|dura|conta|tudo|mesmo|virgula|(?!(?:grou|rei|lei)$)[a-z]+(?:ou|ei|aram|eram|iram|ando|endo|indo))");
    private static final Pattern BLOCK = Pattern.compile("\\b(?:desconto|juros|entrada|parcelas?|prestac\\w+|metade|dobro|triplo|terco|quarto|imposto|taxa|frete|gorjeta|media|velocidade|area|perimetro|volume de|idade de|probabilidade|chance|chances|raiz|elevado|ao quadrado|ao cubo|triangulo|circulo|temperatura|graus|fuso|seculo|gratis|primeir[oa]s?|exceto|menos de|mais de|pelo menos|no maximo|no minimo|cerca|acima|abaixo|alem|tambem|outr[oa]s?|se eu|vezes mais)\\b|[=/^*<>]");
    private static final Map<String, BigDecimal> SECONDS = new HashMap<>();
    static { SECONDS.put("segundo", BigDecimal.ONE); SECONDS.put("minuto", BigDecimal.valueOf(60)); SECONDS.put("hora", BigDecimal.valueOf(3600)); SECONDS.put("dia", BigDecimal.valueOf(86400)); SECONDS.put("semana", BigDecimal.valueOf(604800)); }

    private static final Pattern KNOWN = Pattern.compile("hora|minuto|segundo|dia|semana|mes|ano|quilo|grama|litro|ml|mg|km|metro|gb|mb|cm");

    private static final class Quantity {
        final BigDecimal v; final String unit, per; final int at;
        Quantity(BigDecimal v, String unit, String per, int at) { this.v = v; this.unit = unit; this.per = per; this.at = at; }
        /** Only units spelled for sure: the words of the text have lost their accents here. */
        String shown() { return unit.equals("$") ? MathSolver.money(v) : fmt(v) + (KNOWN.matcher(unit).matches() ? " " + name(unit, v) : ""); }
    }

    static Answer solve(String prepared) {
        String t = (" " + prepared + " ").replaceAll("[(),:;?!]|(?<!\\d)\\.|\\.(?!\\d)", " , ").replaceAll("(\\d) (?:mil)\\b", "$1000").replaceAll("\\buma duzia e meia\\b", "18 unidades").replaceAll("\\b(?:uma|1) duzia\\b", "12 unidades")
            .replaceAll("\\bmeia duzia\\b", "6 unidades").replaceAll("\\b2 duzias\\b", "24 unidades").replaceAll("\\b3 duzias\\b", "36 unidades").replaceAll("\\b" + N + " " + MONEY + " e " + N + " centavos\\b", "$1#$2 reais").replaceAll("\\s+", " ");
        Matcher c = Pattern.compile("(\\d+)#(\\d{1,2})(?!\\d)").matcher(t);
        StringBuffer b = new StringBuffer();
        while (c.find()) c.appendReplacement(b, c.group(1) + "." + (c.group(2).length() == 1 ? "0" : "") + c.group(2));
        t = c.appendTail(b).toString().replaceAll("(?<=\\d)(km|kg|mg|ml|gb|mb|cm|g|h|m|l|min)\\b", " $1").replaceAll("\\s+", " ");
        if (t.indexOf('#') >= 0 || !t.matches(".*\\b(?:quant[oa]s?|qual|quantidade|porcentagem)\\b.*")) return null;
        // "15% de 300" alone is plain arithmetic, answered as one; a rate per month without the months has no answer.
        if (t.matches("\\W*(?:(?:quanto|qual|calcul\\w+|me|diz|e|da|sao|o|valor|de) )*" + N + " ?% (?:de|do|da) " + N + "[ ,]*") || t.contains("%") && has(t, "ao (?:mes|ano|dia)|a\\.? ?[ma]\\.?")) return null;
        t = minutes(t);
        List<BigDecimal> all = numbers(t);
        Answer a;
        if (all.isEmpty()) return null;
        // A rate in time without the period ("a 2% ao mês, quanto devo"): the sum needs the months, so no answer.
        if (t.contains("%") && has(t, "ao (?:mes|ano|dia)|por (?:mes|ano|dia)") && !has(t, "durante|por \\d+|em \\d+")) return null;
        // Only amounts of time, asked in time ("1 hora e 20 minutos dá quantos minutos"): a conversion, left to the converter.
        if (t.matches("\\s*(?:\\d+(?:\\.\\d+)? (?:h|hrs?|horas?|min|minutos?|seg|segundos?|dias?|semanas?) (?:e )?)+(?:da|sao|e|dao|fica|ficam|equivale a|em) quant[oa]s (?:h|horas|minutos|segundos|dias|semanas)\\b.*")) return null;
        if ((a = clock(t)) != null || (a = weighted(t, all)) != null) return a;
        if (all.size() > 5) return null;
        if (all.size() == 1 && t.contains(" unidades ") && t.matches(".*\\bquant[oa]s (?!por|cada).*") && !has(t, "cust\\w*|sobr\\w*|falt\\w*|rest\\w*|meia de|gast\\w*|us\\w+|com(?:i|eu)|quebr\\w+"))
            return say("São ", all.get(0), "", "cada dúzia tem 12");
        if (BLOCK.matcher(t).find()) return null;
        if ((a = born(t, all)) != null || (a = percent(t, all)) != null || t.contains("%") || (a = pace(t, all)) != null || (a = difference(t, all)) != null || (a = each(t, all)) != null || (a = sum(t, all)) != null) return a;
        return units(t, all);
    }

    /** "1 hora e 20 minutos" is one amount, not two. */
    private static String minutes(String t) {
        Matcher m = Pattern.compile("\\b(\\d{1,4}) (?:horas?|hrs?|h) e (\\d{1,2}) (?:minutos?|min)\\b").matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) + " minutos");
        return m.appendTail(b).toString();
    }

    private static List<BigDecimal> numbers(String t) {
        List<BigDecimal> l = new ArrayList<>();
        for (Matcher m = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?").matcher(t); m.find(); ) l.add(new BigDecimal(m.group()));
        return l;
    }
    private static String fmt(BigDecimal v) { return MathSolver.fmt(v); }
    private static String approx(BigDecimal v) { return (v.compareTo(v.setScale(4, RoundingMode.HALF_EVEN)) == 0 ? "" : "cerca de ") + fmt(v); }
    private static boolean has(String t, String re) { return Pattern.compile("\\b(?:" + re + ")\\b").matcher(t).find(); }
    private static Answer say(String lead, BigDecimal v, String unit, String how) { return new Answer("conta", lead + approx(v) + unit + ".\nPasso a passo: " + how + ".", v); }

    /** Singular, so that "sacos" and "cada saco" are the same unit; money has one name. */
    private static String unit(String w) {
        if (w == null || NOT_UNIT.matcher(w).matches()) return "";
        if (w.matches(MONEY)) return "$";
        String[][] same = {{"h|hrs?|horas?", "hora"}, {"min|mins|minutos?|minutinhos?", "minuto"}, {"seg|segs|segundos?", "segundo"}, {"kg|kgs|quilos?|kilos?|quilogramas?", "quilo"}, {"g|gramas?", "grama"}, {"l|litros?", "litro"}, {"ml|mililitros?", "ml"}, {"mg|miligramas?", "mg"},
            {"km|kms|quilometros?", "km"}, {"m|metros?", "metro"}, {"mes|meses|mensal|mensais", "mes"}};
        for (String[] s : same) if (w.matches(s[0])) return s[1];
        return w.matches(".*[rz]es") ? w.substring(0, w.length() - 2) : w.endsWith("oes") ? w.substring(0, w.length() - 3) + "ao" : w.endsWith("ns") ? w.substring(0, w.length() - 2) + "m" : w.endsWith("s") && w.length() > 3 ? w.substring(0, w.length() - 1) : w;
    }

    private static final Pattern QUANTITY = Pattern.compile("(?<![\\d.])(\\d+(?:\\.\\d+)?)(?: (?!" + NOT_UNIT.pattern() + "(?: |$))([a-z]+))?(?: (?:quadrados?|cubicos?))?(?:(?: (?:por|/|a cada|em cada|cada|para cada|o|a) (?!" + NOT_UNIT.pattern() + "(?: |$))([a-z]+))|( cada)(?= |$)(?! \\d))?");

    /** Asked for: "quantos sacos" → saco; "quanto" (gasto, deu, custa…) → money, or "" when the sentence has no money in it. */
    private static String asked(String t) {
        String found = null;
        for (Matcher m = Pattern.compile("\\bquant[oa]s? (?:de )?([a-z]+)\\b|\\bquant[oa]s?\\b").matcher(t); m.find(); ) {
            String u = m.group(1) == null || !m.group().matches("quant[oa]s .*") ? "$" : unit(m.group(1));
            if (u.isEmpty()) u = "?";
            if (found != null && !found.equals(u)) return null;
            found = u;
        }
        return found;
    }

    // ------------------------------------------------------------------------------ products and quotients by unit

    private static Answer units(String t, List<BigDecimal> all) {
        String want = asked(t);
        if (want == null || all.size() < 2 || all.size() > 4 || has(t, "falta\\w*|sobr\\w*|rest\\w*|troco|diferenca|a mais|a menos|lucro|engord\\w*|cresc\\w*|economiz\\w*|juntos|somando|ao todo|mais")) return null;
        List<Quantity> q = new ArrayList<>();
        String s = t.replaceAll(" , ", " ");
        Matcher m = QUANTITY.matcher(s);
        while (m.find()) {
            String u = unit(m.group(2)), per = unit(m.group(3));
            if (m.group(3) != null && per.isEmpty()) return null;
            if (m.group(4) != null) per = "*";
            // "cada saco faz 4 metros", "o pacote vem 48": the rate said backwards.
            Matcher back = Pattern.compile("\\b(?:cada|1|um|uma) ([a-z]+)(?: (?:que|so|ja))?(?: (?:faz|rende|da|tem|vem com|vem|cobre|leva|gasta|custa|vale|pesa|dura|serve|produz|cabem|cabe|e|sai|sai por))(?: para| de| uns| umas| a)? $").matcher(s.substring(0, m.start()));
            if (per.isEmpty() && back.find()) per = unit(back.group(1));
            if (per.isEmpty() && u.isEmpty() || u.equals("$") && per.isEmpty()) {   // "a camisa custa 45, quantas camisas": the price of what is asked
                Matcher one = Pattern.compile("\\b(?:o|a) ([a-z]+)(?: [a-z]+)? (?:custa|vale|sai por|esta|e) (?:por |a )?$").matcher(s.substring(0, m.start()));
                if (one.find() && unit(one.group(1)).equals(want)) { per = want; u = "$"; }
            }
            q.add(new Quantity(new BigDecimal(m.group(1)), u, per, m.start()));
        }
        if (q.size() != all.size()) return null;
        // "6 diárias de 180", "12 plantões de 12 horas", "grupos de 4": what comes after "de" is how much each one has.
        for (int i = 0; i < q.size(); i++) {
            Quantity x = q.get(i);
            if (!x.per.isEmpty()) continue;
            Matcher of = Pattern.compile("\\b([a-z]+) (?:de|a) $").matcher(s.substring(0, x.at));
            if (!of.find()) continue;
            String u = unit(of.group(1));
            boolean counted = i > 0 && q.get(i - 1).unit.equals(u) && !u.isEmpty();
            if (counted || !u.isEmpty() && u.equals(want)) q.set(i, new Quantity(x.v, x.unit, u, x.at));
        }
        // "32 alunos, grupos de 4": the four are students. "é 32 a lata, compro 4": the four are cans. "vem 48, uso 6 por dia": the same thing.
        Set<String> plain = new LinkedHashSet<>(), pers1 = new LinkedHashSet<>();
        int bare = 0, alone = 0;
        for (Quantity x : q) { if (!x.per.isEmpty() && !x.per.equals("*")) pers1.add(x.per); if (x.unit.isEmpty()) { bare++; if (x.per.isEmpty()) alone++; } else if (x.per.isEmpty()) plain.add(x.unit); }
        for (int i = 0; i < q.size(); i++) {
            Quantity x = q.get(i);
            if (!x.unit.isEmpty()) continue;
            if (!x.per.isEmpty() && x.per.equals(want) && plain.size() == 1 && bare == 1) q.set(i, new Quantity(x.v, plain.iterator().next(), x.per, x.at));
            else if (x.per.isEmpty() && alone == 1 && plain.isEmpty() && pers1.size() == 1 && s.substring(0, x.at).matches(".*\\b(?:compro|comprei|comprar|levo|levei|levar|quero|peguei|pego|uso|usei|gasto|consumo|peco|pedi|preciso de|tenho) $")) q.set(i, new Quantity(x.v, pers1.iterator().next(), "", x.at));
            else if (bare == 2 && q.size() == 2 && !want.equals("$") && pers1.size() == 1 && pers1.contains(want)) q.set(i, new Quantity(x.v, "unidade", x.per, x.at));
        }
        // "custa 4,50 … 22 dias": a price with nothing else said is per thing counted; "cada" is per whatever the other counts.
        String counted = null; int free = 0;
        for (Quantity x : q) if (x.per.isEmpty() && !x.unit.isEmpty() && !x.unit.equals("$")) { counted = x.unit; free++; }
        boolean loneCount = free == 1;
        for (int i = 0; i < q.size(); i++) {
            Quantity x = q.get(i);
            String before = s.substring(0, x.at);
            boolean price = before.matches(".*\\b(?:cust[ao]|custam|custou|custando|preco|pago|paga|paguei|cobro|cobra|cobram|vale|valem|sai|saiu|esta|ta) (?:a |de |por |e |r )*$");
            String u = x.unit;
            if (x.per.equals("*")) { if (!loneCount || counted == null) return null; q.set(i, x = new Quantity(x.v, u.isEmpty() ? "$" : u, counted, x.at)); }
            else if (u.isEmpty() && !x.per.isEmpty()) q.set(i, x = new Quantity(x.v, "$", x.per, x.at));
            else if (u.isEmpty() && price) q.set(i, x = new Quantity(x.v, "$", "", x.at));
            if (x.unit.equals("$") && x.per.isEmpty() && price && want.equals("$") && loneCount && q.size() == 2 && !has(t, "por (?:dia|mes|semana|ano|hora)|juntei|tenho|tinha|total|tudo|cada")) q.set(i, new Quantity(x.v, "$", counted, x.at));
        }
        // "18 kg" and "por quilo" agree by unit(); a unit left empty has no role.
        for (Quantity x : q) if (x.unit.isEmpty()) return null;
        if (want.equals("$") && q.stream().noneMatch(x -> x.unit.equals("$"))) {
            // "ganhei 45 diamantes por dia, em 12 dias dá quanto": the only thing that is not a divisor is what is asked.
            Set<String> tops = new LinkedHashSet<>(), pers = new HashSet<>();
            for (Quantity x : q) { tops.add(x.unit); if (!x.per.isEmpty()) pers.add(x.per); }
            tops.removeAll(pers);
            if (pers.isEmpty() || tops.size() != 1) return null;
            want = tops.iterator().next();
        }
        BigDecimal answer = null; String how = null;
        for (int mask = 0; mask < 1 << q.size(); mask++) {
            Map<String, Integer> dim = new HashMap<>();
            BigDecimal v = BigDecimal.ONE;
            StringBuilder up = new StringBuilder(), down = new StringBuilder();
            boolean zero = false;
            for (int i = 0; i < q.size(); i++) {
                Quantity x = q.get(i);
                int e = (mask >> i & 1) == 0 ? 1 : -1;
                dim.merge(x.unit, e, Integer::sum);
                if (!x.per.isEmpty()) dim.merge(x.per, -e, Integer::sum);
                if (e < 0 && x.v.signum() == 0) { zero = true; break; }
                v = e > 0 ? v.multiply(x.v, MC) : v.divide(x.v, MC);
                (e > 0 ? up : down).append(e > 0 ? up.length() == 0 ? "" : " × " : " ÷ ").append(x.shown());
            }
            if (zero || up.length() == 0) continue;
            dim.values().removeIf(e -> e == 0);
            if (dim.size() != 1 || !Integer.valueOf(1).equals(dim.get(want))) continue;
            if (answer != null) return null;
            answer = v; how = up.toString() + down;
        }
        if (answer == null) return null;
        if (want.equals("$")) return new Answer("conta", "Dá " + MathSolver.money(answer) + ".\nPasso a passo: " + how + ".", answer);
        if (!KNOWN.matcher(want).matches() && has(t, "consigo|posso|da para|dao para|cabem|encho")) {
            BigDecimal most = answer.setScale(0, RoundingMode.FLOOR);
            if (most.compareTo(answer.round(new MathContext(20))) != 0) return new Answer("conta", "Dá " + fmt(most) + ".\nPasso a passo: " + how + " = " + approx(answer) + ", e só vale número inteiro.", most);
        }
        BigDecimal up = answer.setScale(0, RoundingMode.CEILING);
        if (!KNOWN.matcher(want).matches() && has(t, "precis\\w+|necessari[oa]s?") && up.compareTo(answer.round(new MathContext(20))) != 0)
            return new Answer("conta", "São " + up + ", porque a última vai incompleta.\nPasso a passo: " + how + " = " + approx(answer) + ", arredondado para cima.", up);
        String note = !KNOWN.matcher(want).matches() && up.compareTo(answer.round(new MathContext(20))) != 0 ? " Para número inteiro, conte " + up + " se precisar cobrir tudo, ou " + answer.setScale(0, RoundingMode.FLOOR) + " se não puder passar." : "";
        return new Answer("conta", "Dá " + approx(answer) + (KNOWN.matcher(want).matches() ? " " + name(want, answer) : "") + ".\nPasso a passo: " + how + "." + note, answer);
    }
    private static String name(String u, BigDecimal v) { return u.matches("ml|mg|km|gb|mb|cm") ? u : u.equals("mes") ? v.compareTo(BigDecimal.ONE) == 0 ? "mês" : "meses" : v.compareTo(BigDecimal.ONE) == 0 ? u : u + "s"; }

    // ------------------------------------------------------------------------------ rates in time

    /** "500 ml em 4 horas, quantos ml por hora", "19 batimentos em 15 segundos, quanto por minuto". */
    private static Answer pace(String t, List<BigDecimal> all) {
        if (all.size() != 2) return null;
        Matcher m = Pattern.compile("(?<![\\d.])" + N + "(?: ([a-z]+))?[a-z ,]*? (?:em|durante) " + N + " ([a-z]+)\\b(.*)$").matcher(t);
        if (!m.find() || !SECONDS.containsKey(unit(m.group(4)))) return null;
        Matcher ask = Pattern.compile("\\b(?:quant[oa]s?|qual)\\b.*? (?:por|a cada|cada|em 1|em um|em uma) (segundo|minuto|hora|dia|semana)\\b").matcher(m.group(5));
        if (!ask.find() || new BigDecimal(m.group(3)).signum() == 0) return null;
        BigDecimal per = SECONDS.get(ask.group(1)).divide(SECONDS.get(unit(m.group(4))), MC), v = new BigDecimal(m.group(1)).multiply(per).divide(new BigDecimal(m.group(3)), MC);
        String u = unit(m.group(2));
        return say("Dá ", v, (u.equals("$") ? " reais" : KNOWN.matcher(u).matches() ? " " + name(u, v) : "") + " por " + ask.group(1), fmt(new BigDecimal(m.group(1))) + " ÷ " + fmt(new BigDecimal(m.group(3))) + (per.compareTo(BigDecimal.ONE) == 0 ? "" : " × " + fmt(per)));
    }

    /** "das 13h às 15h30, quantos minutos". */
    private static Answer clock(String t) {
        Matcher m = Pattern.compile("^(.*)\\b(?:das?|de|desde as) (\\d{1,2}) ?(?:h|horas?|:)(?: ?(\\d{2}))? (?:as|a|ate|ate as) (\\d{1,2}) ?(?:h|horas?|:)(?: ?(\\d{2}))?\\b(.*)$").matcher(t);
        if (!m.matches() || (m.group(1) + m.group(6)).matches(".*\\d.*") || !has(t, "quanto tempo|quant[oa]s (?:horas|minutos)")) return null;
        int a = Integer.parseInt(m.group(2)) * 60 + (m.group(3) == null ? 0 : Integer.parseInt(m.group(3))), b = Integer.parseInt(m.group(4)) * 60 + (m.group(5) == null ? 0 : Integer.parseInt(m.group(5)));
        if (a >= 1440 || b > 1440) return null;
        int d = b - a; boolean night = d <= 0;
        if (night) d += 1440;
        String hm = (d / 60 > 0 ? d / 60 + " h" : "") + (d % 60 > 0 ? (d / 60 > 0 ? " " : "") + d % 60 + " min" : ""), how = "Passo a passo: do começo ao fim são " + hm + (night ? ", passando da meia-noite" : "") + ".";
        return has(t, "minutos") ? new Answer("conta", "São " + d + " minutos.\n" + how, BigDecimal.valueOf(d)) : say("São ", BigDecimal.valueOf(d).divide(BigDecimal.valueOf(60), MC), " horas", "do começo ao fim são " + hm);
    }

    private static Answer born(String t, List<BigDecimal> all) {
        if (all.size() != 2 || !has(t, "nasci|nasceu") || !has(t, "quantos anos|que idade|qual (?:a )?(?:minha |sua )?idade")) return null;
        BigDecimal a = all.get(0).min(all.get(1)), b = all.get(0).max(all.get(1));
        if (a.intValue() < 1800 || b.intValue() > 2300 || a.scale() > 0 || b.scale() > 0) return null;
        return say("Faz ", b.subtract(a), " anos em " + b, b + " − " + a + ". Antes do aniversário é um ano a menos");
    }

    /** "5 na P1 peso 2 e 8 na P2 peso 3". */
    private static Answer weighted(String t, List<BigDecimal> all) {
        if (!has(t, "media|ponderada") || !has(t, "peso")) return null;
        String s = t.replaceAll("\\b(?:na|no|em) (?:p|n|av|prova|trabalho|nota) ?\\d+\\b", " ").replaceAll("\\s+", " ");
        BigDecimal sum = BigDecimal.ZERO, w = BigDecimal.ZERO; int used = 0;
        StringBuilder how = new StringBuilder();
        for (Matcher m = Pattern.compile("(?<![\\d.])" + N + "(?: (?:na|no) [a-z]+(?: [a-z]+)?)?[ ,]*(?:com |de |e )?peso (?:de |e )?" + N).matcher(s); m.find(); used += 2) {
            BigDecimal v = new BigDecimal(m.group(1)), p = new BigDecimal(m.group(2));
            sum = sum.add(v.multiply(p)); w = w.add(p); how.append(used == 0 ? "" : " + ").append(fmt(v)).append(" × ").append(fmt(p));
        }
        return used < 4 || used != numbers(s).size() || w.signum() == 0 ? null : say("A média ponderada é ", sum.divide(w, MC), "", "(" + how + ") ÷ " + fmt(w));
    }

    // ------------------------------------------------------------------------------ percentages and differences

    private static Answer percent(String t, List<BigDecimal> all) {
        boolean asks = has(t, "(?:qual|quantos|quanto|que|em|minha|a|de) (?:e |foi |a |o |minha |meu |sua |seu )*(?:porcentagem|percentual)|quant[oa]s? (?:por cento|%)") || t.matches(".*\\bquant[oa]s? ?%.*");
        if (asks && all.size() == 2 && !t.matches(".*\\d ?%.*")) {
            BigDecimal x = all.get(0), y = all.get(1);
            Matcher deal = Pattern.compile("\\b(?:compr\\w+|pag\\w+|custo\\w*)\\b[a-z ]*? " + N + "\\b.*\\b(?:vend\\w+|revend\\w+)\\b[a-z ]*? " + N).matcher(t);
            if (has(t, "lucro|ganho|margem")) {
                if (!deal.find() || has(t, "margem|sobre a venda|sobre o preco de venda") || x.signum() == 0) return null;
                return say("O lucro é de ", y.subtract(x).multiply(HUNDRED).divide(x, MC), "% sobre o custo", "(" + fmt(y) + " − " + fmt(x) + ") ÷ " + fmt(x) + " × 100");
            }
            if (has(t, "aument\\w*|subi\\w*|cai\\w*|baix\\w*|diminu\\w*|cresc\\w*|passou|era|foi de|errei|perdi|falta\\w*|sobr\\w*|menos|mais")) return null;
            boolean partOf = has(t, "(?:de|das|dos|em|entre) (?:um total de |as |os )?" + fmtRe(x.max(y)));
            if (!partOf || x.max(y).signum() == 0) return null;
            return say("Dá ", x.min(y).multiply(HUNDRED).divide(x.max(y), MC), "%", fmt(x.min(y)) + " ÷ " + fmt(x.max(y)) + " × 100");
        }
        Matcher p = Pattern.compile("(?<![\\d.])" + N + " ?%").matcher(t);
        if (!p.find() || all.size() != 2) return null;
        BigDecimal pc = new BigDecimal(p.group(1)); String rest = p.replaceFirst(" ");
        if (numbers(rest).size() != 1) return null;
        BigDecimal n = numbers(rest).get(0), part = n.multiply(pc).divide(HUNDRED, MC);
        if (has(t, "nao|falt(?:aram|ou|am)|ausentes|rest\\w*|errei|perdi|cai\\w*|baix\\w*|diminu\\w*|menos|aument\\w*|subi\\w*|passou|fico com|liquido")) return null;
        // "20 m² e 10% de sobra, compro quantos": the extra is bought too.
        if (has(t, "% (?:de |a |para )?(?:sobra|quebra|perda|recorte|recortes|a mais|mais|folga|margem)") || t.matches(".*% (?:de |a |para )?(?:sobra|quebra|perda|recortes?|mais|folga)\\b.*")) {
            if (!has(t, "compr\\w*|prec\\w+|lev\\w+|ped\\w+|total")) return null;
            return say("São ", n.add(part), "", fmt(n) + " + " + fmt(pc) + "% (" + fmt(part) + ")");
        }
        if (has(t, "sobr\\w*")) return null;
        return say("Dá ", part, "", fmt(pc) + "% de " + fmt(n));
    }
    private static String fmtRe(BigDecimal v) { return Pattern.quote(v.toPlainString()) + "(?![.\\d])"; }

    /** "num total de 10 pontos, 25 questões: quanto vale cada uma". */
    private static Answer each(String t, List<BigDecimal> all) {
        if (all.size() != 2 || !t.matches(".*\\bquant[oa]s? (?:[a-z]+ ){0,4}(?:para )?cada(?: [a-z]+)?[ ,]*$") || has(t, "por (?:dia|hora|semana|mes)")) return null;
        Matcher m = Pattern.compile("\\b(?:total|tudo|soma|valendo|deu|custou|custaram|paguei)(?: (?:de|e|foi|deu|por))* " + N + "\\b").matcher(t);
        if (!m.find()) return null;
        BigDecimal total = new BigDecimal(m.group(1)), n = all.get(0).compareTo(total) == 0 ? all.get(1) : all.get(0);
        return n.signum() == 0 || n.scale() > 0 ? null : say("Dá ", total.divide(n, MC), " cada", fmt(total) + " ÷ " + fmt(n));
    }

    /** "a luz veio 184 e a água 79, quanto dá junto". Different things, prices per unit or counts are never added. */
    private static Answer sum(String t, List<BigDecimal> all) {
        if (all.size() < 2 || !has(t, "junt[oa]s?|somando|ao todo|no total|tudo|total") || !has(t, "quanto|quantos|quantas|qual") || has(t, "cada|por|vezes|a \\d+(?:\\.\\d+)?|de \\d+(?:\\.\\d+)?|dura|sobr\\w*|falt\\w*|rest\\w*|troco|gast\\w+ .* tenho|menos")) return null;
        Set<String> u = new HashSet<>();
        for (Matcher m = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?(?: ([a-z]+))?").matcher(t); m.find(); ) { String x = unit(m.group(1)); u.add(x.equals("$") ? "" : x); }
        if (u.size() != 1) return null;
        BigDecimal v = BigDecimal.ZERO; StringBuilder how = new StringBuilder();
        for (BigDecimal x : all) { v = v.add(x); how.append(how.length() == 0 ? "" : " + ").append(fmt(x)); }
        return say("Dá ", v, "", how.toString());
    }

    /** Two amounts of the same thing and a word for what is between them; or what is left after spending. */
    private static Answer difference(String t, List<BigDecimal> all) {
        boolean left = has(t, "sobr(?:a|ou|am|aram)|rest(?:a|ou|am|aram)|fic(?:o|ou|a|amos) com quant[oa]s?"), missing = has(t, "falt(?:a|am|ou|aram)"), gap = has(t, "troco|diferenca|engord(?:ou|ei)|emagrec(?:i|eu)|cresc(?:i|eu)|ganhou de peso|aumentou|economiz(?:o|ei|ou|a)|lucro");
        if (!left && !missing && !gap || has(t, "cada|vezes|diarias?|por (?:dia|hora|semana|mes|pessoa|cento)(?= .*\\d)|dividi\\w*|media")) return null;
        List<String> units = new ArrayList<>();
        for (Matcher m = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?(?: ([a-z]+))?").matcher(t); m.find(); ) { String u = unit(m.group(1)); if (!u.isEmpty() && !u.equals("$") && !units.contains(u)) units.add(u); }
        if (units.size() > 1) return null;
        BigDecimal first = all.get(0), sum = BigDecimal.ZERO;
        if (all.size() == 2) {
            BigDecimal d = first.subtract(all.get(1)).abs();
            String how = fmt(first.max(all.get(1))) + " − " + fmt(first.min(all.get(1)));
            if (missing && !has(t, "tenho|juntei|guardei|ja|fiz|li|paguei|andei|tinha|economizei")) return null;
            if (left && !has(t, "gast\\w+|pag\\w+|us\\w+|perd\\w+|dei|com(?:i|eu|eram|emos)|vend\\w+|compr\\w+|tir\\w+|consum\\w+|empreste\\w*|doei|quebr\\w+")) return null;
            if (left && first.compareTo(all.get(1)) < 0) return say("Não sobra nada, faltam ", d, "", how);
            return say(missing ? "Faltam " : left ? "Sobram " : "A diferença é de ", d, "", how);
        }
        if (!left || !has(t, "gastei|gasto|paguei|pago|comprei|usei|perdi|dei") || !t.matches("[^\\d]*\\b(?:tinha|tenho|recebi|recebo|ganhei|ganho|fiz|faturei|tirei|saquei|peguei)\\b[^\\d]*\\d.*") || has(t.substring(t.indexOf(first.toPlainString())), "recebi|ganhei|devolv\\w+|achei")) return null;
        for (BigDecimal x : all.subList(1, all.size())) sum = sum.add(x);
        return first.compareTo(sum) < 0 ? say("Não sobra nada, faltam ", sum.subtract(first), "", fmt(first) + " − " + fmt(sum)) : say("Sobram ", first.subtract(sum), "", fmt(first) + " − " + fmt(sum));
    }
}
