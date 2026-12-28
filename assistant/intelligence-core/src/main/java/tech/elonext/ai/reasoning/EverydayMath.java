package tech.elonext.ai.reasoning;

import tech.elonext.ai.reasoning.MathSolver.Answer;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/**
 * Everyday sums as people tell them: splitting a bill, instalments against the cash price, fuel, floor area, fences,
 * tiles, tanks, grades, what is left over, "pensei num número". Same rule as {@link MathSolver}, which calls this last:
 * a solver answers only when it has given a role to EVERY number of the sentence and the sentence asks for that result.
 */
final class EverydayMath {
    private EverydayMath() {}

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal TWO = BigDecimal.valueOf(2), HUNDRED = BigDecimal.valueOf(100);
    private static final String N = "(\\d+(?:\\.\\d+)?)", INT = "(\\d{1,4})", LEN = "(?: ?(mm|cm|km|m|metros?|centimetros?))?";
    private static final String ASK = "\\b(?:quant[oa]s?|qual|que|calcul[ae]|me diz|me fala)\\b";

    /** {@code t} is the text {@link MathSolver#prepare} makes; units with an exponent no longer count as numbers. */
    static Answer solve(String prepared) {
        String t = (" " + prepared + " ").replaceAll("\\bm ?\\^? ?2\\b|(?<=\\d)m\\^?2\\b", " metros quadrados ").replaceAll("\\bm ?\\^? ?3\\b|(?<=\\d)m\\^?3\\b", " metros cubicos ")
            .replaceAll("[(),:]", " ").replaceAll("(?<=[a-z])\\.(?= )|(?<=\\d)\\.(?= |$)", " ").replaceAll("(\\d) reais", "$1").replaceAll("\\s+", " ").trim();
        List<BigDecimal> all = numbers(t);
        if (all.isEmpty() || all.size() > 12) return null;
        Answer a;
        if ((a = thought(t, all)) != null || (a = share(t, all)) != null || (a = instalments(t, all)) != null || (a = consumption(t, all)) != null
            || (a = needed(t, all)) != null || (a = mean(t, all)) != null || (a = measures(t, all)) != null || (a = remainder(t, all)) != null || (a = change(t, all)) != null) return a;
        return null;
    }

    private static List<BigDecimal> numbers(String t) {
        List<BigDecimal> l = new ArrayList<>();
        for (Matcher m = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?").matcher(t); m.find(); ) l.add(new BigDecimal(m.group()));
        return l;
    }
    private static BigDecimal bd(String s) { return new BigDecimal(s); }
    private static String fmt(BigDecimal v) { return MathSolver.fmt(v); }
    private static String approx(BigDecimal v) { return (v.compareTo(v.setScale(4, RoundingMode.HALF_EVEN)) == 0 ? "" : "cerca de ") + fmt(v); }
    private static boolean has(String t, String re) { return Pattern.compile("\\b(?:" + re + ")\\b").matcher(t).find(); }
    private static Matcher find(String t, String re) { Matcher m = Pattern.compile(re).matcher(t); return m.find() ? m : null; }
    private static Answer say(String kind, String lead, BigDecimal v, String unit, String how) { return new Answer(kind, lead + approx(v) + unit + ".\nPasso a passo: " + how + ".", v); }

    // ---------------------------------------------------------------------------------------- "pensei num número"

    /** Undoes, from the result back, the operations told in order; any word it does not know means no answer. */
    private static Answer thought(String t, List<BigDecimal> all) {
        Matcher h = find(t, "\\b(?:pensei|penso|pensa|imaginei|escolhi|peguei|tenho)(?: em| no| num)?(?: um| num| numero)* numero\\b");
        if (h == null) return null;
        String s = t.substring(h.end()) + " ";
        Pattern op = Pattern.compile("\\b(?:(dobrei|dobro|multipliquei por 2|tripliquei|triplo|quadrupliquei)|(?:(?:dividi|parti)(?: ele)? (?:ao|no|pela) (meio|metade)|(tirei a metade|peguei a metade))|(somei|acrescentei|juntei|adicionei|coloquei|mais)(?: com| mais)? " + N + "|(tirei|subtrai|diminui|descontei|menos) " + N
            + "|(multipliquei por|vezes) " + N + "|(dividi por|dividido por) " + N + "|(?:deu|resultou em|ficou(?: com| em)?|cheguei (?:em|a|no)|obtive|(?:o )?resultado (?:foi|deu|e)|igual a) " + N + ")\\b");
        List<Object[]> steps = new ArrayList<>();
        BigDecimal result = null;
        Matcher m = op.matcher(s);
        StringBuffer left = new StringBuffer();
        int used = 0;
        while (m.find()) {
            if (result != null) return null;   // something was told after the result
            if (m.group(1) != null) { steps.add(new Object[] {'*', BigDecimal.valueOf(m.group(1).startsWith("tri") ? 3 : m.group(1).startsWith("quad") ? 4 : 2)}); if (m.group(1).endsWith("2")) used++; }
            else if (m.group(2) != null || m.group(3) != null) steps.add(new Object[] {'/', TWO});
            else if (m.group(4) != null) { steps.add(new Object[] {'+', bd(m.group(5))}); used++; }
            else if (m.group(6) != null) { steps.add(new Object[] {'-', bd(m.group(7))}); used++; }
            else if (m.group(8) != null) { steps.add(new Object[] {'*', bd(m.group(9))}); used++; }
            else if (m.group(10) != null) { steps.add(new Object[] {'/', bd(m.group(11))}); used++; }
            else { result = bd(m.group(12)); used++; }
            m.appendReplacement(left, " ");
        }
        m.appendTail(left);
        if (result == null || steps.isEmpty() || used != all.size()) return null;
        if (!left.toString().trim().matches("(?:(?:e|ai|depois|entao|dele|nele|ele|isso|disso|tudo|esse|numero|em|qual|que|foi|era|e|o|eu|pensei|quanto|no|final|fim|descobre|adivinha|me|diz|a|soma|valor)(?: +|$))*")) return null;
        BigDecimal v = result, check;
        for (int i = steps.size() - 1; i >= 0; i--) v = apply(v, (Character) steps.get(i)[0], (BigDecimal) steps.get(i)[1], true);
        check = v;
        for (Object[] o : steps) check = apply(check, (Character) o[0], (BigDecimal) o[1], false);
        if (check.subtract(result).abs().compareTo(new BigDecimal("1e-15")) > 0) return null;
        return say("equação", "O número é ", v, "", "voltei do resultado, " + fmt(result) + ", desfazendo cada conta. Conferindo: refazendo as contas com " + fmt(v) + " chego a " + fmt(check));
    }

    private static BigDecimal apply(BigDecimal v, char op, BigDecimal n, boolean undo) {
        if (undo) op = op == '+' ? '-' : op == '-' ? '+' : op == '*' ? '/' : '*';
        return op == '+' ? v.add(n) : op == '-' ? v.subtract(n) : op == '*' ? v.multiply(n, MC) : v.divide(n, MC);
    }

    // ---------------------------------------------------------------------------------------- money

    private static final String GROUP = "(?:pessoas|amig[oa]s|irmaos|irmas|filh[oa]s|colegas|criancas|familias|funcionarios|net[oa]s|soci[oa]s|alun[oa]s|prim[oa]s|partes|cabecas|convidados|moradores|jogadores|casais|sobrinhos)";

    private static Answer share(String t, List<BigDecimal> all) {
        if (all.size() != 2 || t.contains("%") || !has(t, "quanto|quantos|quantas") || !has(t, "cada(?: um| uma| pessoa)?|por pessoa|por cabeca")) return null;
        if (!has(t, "divid\\w*|rach\\w*|repart\\w*|separ\\w*|distribu\\w*|entre|somos|racha|vaquinha") || has(t, "km|litros?|horas?|minutos?|dias?|ganhou|pagou|deu \\d+ cada")) return null;
        Matcher g = find(t, "\\b" + INT + " " + GROUP + "\\b");
        if (g == null) g = find(t, "\\b(?:entre|somos(?: em)?|por|em) " + INT + "(?= |$)");
        if (g == null || has(t, "comigo|contando comigo")) return null;
        BigDecimal n = bd(g.group(1)), total = all.get(0).compareTo(n) == 0 ? all.get(1) : all.get(0);
        // "eu e mais 3 amigos" are four people.
        if (find(t, "\\beu e (?:mais )?(?:meus |minhas |outros |outras )?" + INT + " " + GROUP) != null) n = n.add(BigDecimal.ONE);
        if (n.signum() == 0) return null;
        return say("divisão", "Dá ", total.divide(n, MC), " para cada", fmt(total) + " ÷ " + fmt(n));
    }

    private static final String TIMES = "(?:x|vezes|parcelas|prestacoes)(?: iguais)?(?: mensais)?";

    /** "12x de 89,90" is a price; with "à vista" it is compared, with "entrada" it is added. */
    private static Answer instalments(String t, List<BigDecimal> all) {
        if (t.contains("%")) return null;
        Matcher m = find(t, "\\b" + INT + " ?" + TIMES + " (?:de|por|a) " + N + "\\b");
        if (m == null) {
            m = find(t, "\\b" + N + "(?: [a-z]+){0,3}? (?:em|por) " + INT + " ?" + TIMES + "(?= |$)");
            if (m == null || all.size() != 2 || !has(t, "quanto|valor|quanto e|qual") || !has(t, "parcela|prestacao|cada|por mes|mensal") || has(t, "juros") && !t.contains("sem juros")) return null;
            BigDecimal v = bd(m.group(1)).divide(bd(m.group(2)), MC);
            return new Answer("parcelas", "Cada parcela fica em " + MathSolver.money(v) + ".\nPasso a passo: " + MathSolver.money(bd(m.group(1))) + " ÷ " + m.group(2) + ", sem juros.", v);
        }
        BigDecimal n = bd(m.group(1)), each = bd(m.group(2)), total = n.multiply(each);
        String sum = fmt(n) + " × " + MathSolver.money(each) + " = " + MathSolver.money(total);
        if (all.size() == 2) return has(t, "quanto|total|qual") && !has(t, "a vista|entrada|juros|falta\\w*|ja paguei") ? new Answer("parcelas", "No total dá " + MathSolver.money(total) + ".\nPasso a passo: " + sum + ".", total) : null;
        if (all.size() != 3) return null;
        Matcher e = find(t, "\\bentrada (?:de |e |foi )*" + N + "|\\b" + N + " de entrada");
        if (e != null && !has(t, "a vista") && has(t, "quanto|total|qual")) {
            BigDecimal in = bd(e.group(1) != null ? e.group(1) : e.group(2)), v = total.add(in);
            return new Answer("parcelas", "No total dá " + MathSolver.money(v) + ".\nPasso a passo: " + sum + ", mais a entrada de " + MathSolver.money(in) + ".", v);
        }
        Matcher c = find(t, "\\ba vista (?:e|esta|custa|sai|fica|por|de|era|sai por|fica por|da)* ?" + N + "|\\b" + N + "(?: [a-z]+)? a vista\\b");
        if (c == null || e != null || !has(t, "a mais|diferenca|mais caro|juros|economiz\\w*|compensa|vale a pena|quanto mais|melhor")) return null;
        BigDecimal cash = bd(c.group(1) != null ? c.group(1) : c.group(2)), diff = total.subtract(cash);
        String how = ".\nPasso a passo: " + sum + "; menos " + MathSolver.money(cash) + " à vista.";
        return new Answer("parcelas", diff.signum() == 0 ? "Dá o mesmo valor, " + MathSolver.money(total) + ", nos dois jeitos." : "Parcelando você paga " + MathSolver.money(diff.abs()) + (diff.signum() > 0 ? " a mais" : " a menos") + how, diff.abs());
    }

    /** What is left of an amount after a part (fractions, percentages) or after spending. */
    private static Answer remainder(String t, List<BigDecimal> all) {
        boolean left = has(t, "sobra|sobrou|sobram|sobraram|resta|restou|restam|fico com|fiquei com|fica para mim");
        if (has(t, "% de (?:sobra|quebra|perda|folga)|de sobra|resto|restante|cada|por dia|por mes|juros|\\d+ (?:pizzas|bolos|tortas|barras)")) return null;
        String s = t.replaceAll("\\bmetade\\b", "1/2").replaceAll("\\bmeia (?=pizza|torta|barra)", "1/2 da ");
        Matcher p = Pattern.compile("\\b(\\d+|um|uma) (meio|terco|quarto|quinto|sexto|setimo|oitavo|nono|decimo)s?\\b").matcher(s);
        List<String> names = Arrays.asList("meio", "terco", "quarto", "quinto", "sexto", "setimo", "oitavo", "nono", "decimo");
        StringBuffer b = new StringBuffer();
        while (p.find()) p.appendReplacement(b, (p.group(1).startsWith("u") ? "1" : p.group(1)) + "/" + (names.indexOf(p.group(2)) + 2));
        s = p.appendTail(b).toString();
        Rational part = Rational.ZERO;
        StringBuilder shown = new StringBuilder();
        Matcher f = Pattern.compile("(?<![\\d./])(\\d{1,4})/(\\d{1,4})(?![\\d/])|(?<![\\d.])" + N + " ?%").matcher(s);
        int parts = 0;
        while (f.find()) {
            if (f.group(1) != null && bd(f.group(2)).signum() == 0) return null;
            part = part.add(f.group(1) != null ? Rational.evaluate(f.group(1) + "/" + f.group(2)) : Rational.of(f.group(3)).divide(Rational.of(100)));
            shown.append(parts++ == 0 ? "" : " + ").append(f.group().trim());
        }
        List<BigDecimal> rest = numbers(f.replaceAll(" "));
        if (parts > 0 && part.compareTo(Rational.ONE) <= 0) {
            if (has(t, "desconto|aumento|off|imposto|mais|menos|vezes|gorjeta")) return null;
            Rational over = Rational.ONE.subtract(part);
            if (rest.isEmpty() && left && has(t, "pizza|bolo|torta|barra|chocolate|tanque|salario|dinheiro|mesada|livro|terreno|total|tudo"))
                return new Answer("fração", "Sobra " + over + " (" + approx(over.decimal()) + ").\nPasso a passo: 1 − (" + shown + ") = " + over + ".", over.decimal());
            if (rest.size() == 1 && left && has(t, "quant[oa]s?|qual")) {
                BigDecimal v = rest.get(0).multiply(over.decimal(), MC);
                return say("fração", "Sobram ", v, "", fmt(rest.get(0)) + " menos " + shown + " dele, que são " + approx(rest.get(0).subtract(v)));
            }
            return null;
        }
        if (!left || all.size() < 2 || t.contains("%") || t.contains("/") || has(t, "km|kg|litros?|horas?|minutos?|dias?|semanas?|vezes|x|pessoas|parcelas?")) return null;
        Matcher had = find(t, "^(?:(?:eu|se|hoje|mano|entao) )*(?:tinha|tenho|recebi|recebo|ganhei|ganho|saquei|levei|sai com|peguei|comecei com)(?: r)? " + N + "(?: [a-z]+){0,4}? (?:e )?(?:gastei|gasto|paguei|pago|dei|comprei|perdi|usei|comi|vendi|emprestei|doei)\\b(.*)$");
        if (had == null || has(had.group(2), "ganhei|recebi|achei|devolv\\w*|voltou|tirou")) return null;
        BigDecimal v = all.get(0), sum = BigDecimal.ZERO;
        if (v.compareTo(bd(had.group(1))) != 0) return null;
        for (BigDecimal x : all.subList(1, all.size())) sum = sum.add(x);
        return v.compareTo(sum) < 0 ? say("conta", "Não sobra nada, faltam ", sum.subtract(v), "", fmt(v) + " − " + fmt(sum)) : say("conta", "Sobram ", v.subtract(sum), "", fmt(v) + " − " + fmt(sum));
    }

    private static Answer change(String t, List<BigDecimal> all) {
        if (all.size() != 2 || t.contains("%") || !has(t, "troco") || !has(t, "quanto|qual") || has(t, "cada|x|vezes|kg|quilos?|litros?|tem de troco para")) return null;
        Matcher m = find(t, "\\b(?:com|dei|entreguei)(?: uma nota)?(?: de)? " + N + "\\b");
        if (m == null) return null;
        BigDecimal paid = bd(m.group(1)), cost = all.get(0).compareTo(paid) == 0 ? all.get(1) : all.get(0);
        if (paid.compareTo(cost) < 0) return null;
        return new Answer("conta", "O troco é " + MathSolver.money(paid.subtract(cost)) + ".\nPasso a passo: " + MathSolver.money(paid) + " − " + MathSolver.money(cost) + ".", paid.subtract(cost));
    }

    // ---------------------------------------------------------------------------------------- fuel and speed

    private static Answer consumption(String t, List<BigDecimal> all) {
        Matcher km = find(t, "\\b" + N + " ?(?:km|quilometros)(?! ?(?:/|por) ?(?:l|litro|h|hora))\\b"), l = find(t, "\\b" + N + " ?(?:l|litros?)\\b"), h = find(t, "\\b" + N + " ?(?:h|horas?)\\b");
        Matcher rate = find(t, "\\b" + N + " ?(?:km|quilometros)? ?(?:/|por|com 1|a cada|com um) ?(?:l|litro)\\b");
        boolean fuel = has(t, "km/l|(?:km|quilometros) (?:por|com 1|com um|a cada) litro|consumo|por litro|cada litro");
        if (all.size() == 2 && km != null && l != null && rate == null && fuel && t.matches(".*" + ASK + ".*") && bd(l.group(1)).signum() > 0)
            return say("consumo", "Faz ", bd(km.group(1)).divide(bd(l.group(1)), MC), " km por litro", fmt(bd(km.group(1))) + " km ÷ " + fmt(bd(l.group(1))) + " litros");
        if (all.size() == 2 && km != null && h != null && has(t, "velocidade|km/h|(?:km|quilometros) por hora") && find(t, "\\d ?(?:km/h|km por hora)") == null && t.matches(".*" + ASK + ".*") && bd(h.group(1)).signum() > 0) {
            if (has(t, "metros? por segundo|m/s|metros?/segundo")) return say("velocidade", "A velocidade média é ", bd(km.group(1)).multiply(BigDecimal.valueOf(1000)).divide(bd(h.group(1)).multiply(BigDecimal.valueOf(3600)), MC), " m/s", fmt(bd(km.group(1))) + " km ÷ " + fmt(bd(h.group(1))) + " horas = " + approx(bd(km.group(1)).divide(bd(h.group(1)), MC)) + " km/h; ÷ 3,6");
            return say("velocidade", "A velocidade média é ", bd(km.group(1)).divide(bd(h.group(1)), MC), " km/h", fmt(bd(km.group(1))) + " km ÷ " + fmt(bd(h.group(1))) + " horas");
        }
        if (rate == null || bd(rate.group(1)).signum() == 0) return null;
        BigDecimal r = bd(rate.group(1));
        Matcher km2 = find(t.replace(rate.group(), " "), "\\b" + N + " ?(?:km|quilometros)\\b"), l2 = find(t.replace(rate.group(), " "), "\\b" + N + " ?(?:l|litros)\\b");
        if (all.size() == 2 && km2 != null && has(t, "quantos litros|quanto de gasolina|quanto de combustivel|quantos l")) return say("consumo", "Gasta ", bd(km2.group(1)).divide(r, MC), " litros", fmt(bd(km2.group(1))) + " km ÷ " + fmt(r) + " km por litro");
        if (all.size() == 2 && l2 != null && has(t, "quantos km|quantos quilometros|quanto anda|quanto roda|ate onde")) return say("consumo", "Anda ", bd(l2.group(1)).multiply(r), " km", fmt(bd(l2.group(1))) + " litros × " + fmt(r) + " km por litro");
        Matcher price = find(t, "\\b(?:gasolina|etanol|alcool|diesel|combustivel|litro)(?: do litro)? (?:a|por|esta|custa|custando|de|e|sai|esta a)(?: a)? " + N + "\\b");
        if (all.size() == 3 && km2 != null && price != null && !price.group(1).equals(rate.group(1)) && has(t, "quanto")) {
            BigDecimal v = bd(km2.group(1)).divide(r, MC).multiply(bd(price.group(1)), MC);
            return new Answer("consumo", "Gasta " + MathSolver.money(v) + " de combustível.\nPasso a passo: " + fmt(bd(km2.group(1))) + " km ÷ " + fmt(r) + " km por litro = " + approx(bd(km2.group(1)).divide(r, MC)) + " litros; × " + MathSolver.money(bd(price.group(1))) + ".", v);
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------- grades and means

    private static final Pattern LIST = Pattern.compile("(?<![\\d.])" + N + "(?:(?: e| mais)? \\d+(?:\\.\\d+)?(?!\\.?\\d)){1,}(?= |$)");

    /** How many the sentence says there are ("nas 3 provas", "nas últimas 4 semanas"), taken out of the text; -1 when not said. */
    private static final Pattern COUNT = Pattern.compile("\\b(?:em|nas|nos|nessas|nesses|das|dos|as|os|essas|minhas|meus)(?: ultim[oa]s| primeir[oa]s)? " + INT + "(?: ultim[oa]s| primeir[oa]s)? (?:provas|notas|semanas|meses|dias|trabalhos|bimestres|vezes|partidas|jogos|primeiras|materias|avaliacoes|trimestres)\\b");

    private static Answer mean(String t, List<BigDecimal> all) {
        if (DataAnalysis.answer(t) != null) return null;   // "média de 7, 8,5 e 10" already has its own answer
        if (!has(t, "media") || !t.matches(".*" + ASK + ".*") || t.contains("%") || has(t, "peso|pesos|ponderada|preciso|precisa|tenho que|passar|km|km/h|velocidade|idade media|fechar")) return null;
        Matcher c = COUNT.matcher(t);
        int said = -1;
        String s = t;
        if (c.find()) { said = Integer.parseInt(c.group(1)); s = t.substring(0, c.start()) + " ; " + t.substring(c.end()); }
        Matcher l = LIST.matcher(s);
        if (!l.find()) return null;
        List<BigDecimal> v = numbers(l.group());
        if (v.size() != numbers(s).size() || said >= 0 && said != v.size()) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal x : v) sum = sum.add(x);
        return say("estatística", "A média é ", sum.divide(BigDecimal.valueOf(v.size()), MC), "", "a soma, " + fmt(sum) + ", dividida por " + v.size());
    }

    private static Answer needed(String t, List<BigDecimal> all) {
        if (!has(t, "media") || !has(t, "preciso|precisa|tenho que|tem que|necessari[oa]|falta tirar|devo tirar") || !has(t, "quanto|qual|que nota") || t.contains("%") || has(t, "peso|pesos|ponderada")) return null;
        Matcher g = find(t, "\\b(?:media (?:final )?(?:de |e |ser |minima |for |dar |fica |ficar |em |com )*|(?:fechar|passar|ficar|terminar)(?: com)?(?: a)?(?: media)?(?: com| de| em)? )" + N + "\\b");
        if (g == null) return null;
        String s = t.substring(0, g.start()) + " ; " + t.substring(g.end());
        int total = -1;
        Matcher sum = find(s, "\\b(?:sao|tem|de) " + INT + " (?:provas|notas|bimestres|trimestres|avaliacoes)(?: no total| ao todo| no ano)?\\b");
        if (sum != null) { total = Integer.parseInt(sum.group(1)); s = s.substring(0, sum.start()) + " ; " + s.substring(sum.end()); }
        Matcher c = COUNT.matcher(s);
        int said = -1;
        if (c.find()) { said = Integer.parseInt(c.group(1)); s = s.substring(0, c.start()) + " ; " + s.substring(c.end()); }
        Matcher l = Pattern.compile("(?<![\\d.])" + N + "(?:(?: e| mais)? \\d+(?:\\.\\d+)?)*(?= |$)").matcher(s);
        if (!l.find()) return null;
        List<BigDecimal> v = numbers(l.group());
        int k = v.size();
        if (k != numbers(s).size() || said >= 0 && said != k) return null;
        List<String> ordinals = Arrays.asList("segunda", "terceira", "quarta", "quinta", "sexta", "setima", "oitava");
        Matcher o = find(s, "\\bna (segunda|terceira|quarta|quinta|sexta|setima|oitava|ultima|proxima|outra)\\b");
        if (o == null && total < 0) return null;   // how many are still to come was not said
        if (o != null && ordinals.contains(o.group(1)) && ordinals.indexOf(o.group(1)) != k - 1) return null;
        if (total < 0) total = k + 1;
        if (total <= k || o != null && total != k + 1) return null;
        BigDecimal have = BigDecimal.ZERO, goal = bd(g.group(1)), left = BigDecimal.valueOf(total - k);
        for (BigDecimal x : v) have = have.add(x);
        BigDecimal need = goal.multiply(BigDecimal.valueOf(total)).subtract(have).divide(left, MC);
        String how = "\nPasso a passo: para média " + fmt(goal) + " em " + total + " notas a soma tem de dar " + fmt(goal.multiply(BigDecimal.valueOf(total))) + "; você já tem " + fmt(have) + ".";
        if (need.signum() <= 0) return new Answer("média", "Você já garantiu a média: precisa de 0." + how, BigDecimal.ZERO);
        return new Answer("média", "Você precisa de " + approx(need) + (total - k > 1 ? " em cada uma das " + (total - k) + " que faltam" : "") + "." + how + (need.compareTo(BigDecimal.TEN) > 0 && goal.compareTo(BigDecimal.TEN) <= 0 ? " Se a nota vai só até 10, não dá mais para chegar nessa média." : ""), need);
    }

    // ---------------------------------------------------------------------------------------- measures

    private static String unit(String u) { return u == null ? "" : u.startsWith("m") && !u.equals("mm") ? "m" : u.startsWith("cent") ? "cm" : u; }

    private static Answer measures(String t, List<BigDecimal> all) {
        if (t.contains("%") || !t.matches(".*" + ASK + ".*") && !has(t, "area|perimetro")) return null;
        String by = " ?(?:x|por|\\*|vezes) ?";
        Matcher three = find(t, "\\b" + N + LEN + by + N + LEN + by + N + LEN + "(?= |$)");
        if (three == null) three = find(t, "\\b" + N + LEN + " (?:de|por) (?:comprimento|largura)(?: e| por)? " + N + LEN + " (?:de|por) (?:comprimento|largura)(?: e| por)? " + N + LEN + " (?:de|por) (?:altura|profundidade|fundura)\\b");
        if (three != null) {
            if (all.size() != 3 || !has(t, "litros?|metros cubicos") || has(t, "metade|cheia ate|pela metade")) return null;
            Set<String> u = new TreeSet<>();
            for (int i : new int[] {2, 4, 6}) if (three.group(i) != null) u.add(unit(three.group(i)));
            if (u.size() != 1 || !u.iterator().next().matches("m|cm")) return null;
            boolean m = u.contains("m");
            BigDecimal v = bd(three.group(1)).multiply(bd(three.group(3))).multiply(bd(three.group(5)));
            String dims = fmt(bd(three.group(1))) + " × " + fmt(bd(three.group(3))) + " × " + fmt(bd(three.group(5)));
            if (!has(t, "litros?")) return m ? say("geometria", "O volume é ", v, " m³", dims) : null;
            return say("geometria", "Cabem ", m ? v.multiply(BigDecimal.valueOf(1000)) : v.divide(BigDecimal.valueOf(1000), MC), " litros", dims + " = " + fmt(v) + (m ? " m³, e cada m³ são 1.000 litros" : " cm³, e cada litro são 1.000 cm³"));
        }
        Matcher two = find(t, "\\b" + N + LEN + by + N + LEN + "(?= |$)");
        if (two == null) two = find(t, "\\b" + N + LEN + " de (?:comprimento|largura|frente|fundo|altura)(?: e| por)? " + N + LEN + " de (?:comprimento|largura|frente|fundo|fundos|altura)\\b");
        if (two == null) {
            Matcher sq = find(t, "\\bquadrad[oa](?: [a-z]+){0,3}? (?:de|com) (?:lado )?" + N + LEN + "\\b");
            return sq != null && all.size() == 1 && FENCE.matcher(t).find() ? say("geometria", "São ", bd(sq.group(1)).multiply(BigDecimal.valueOf(4)), unit(sq.group(2)).isEmpty() ? "" : " " + unit(sq.group(2)), "4 lados de " + fmt(bd(sq.group(1)))) : null;
        }
        String ua = unit(two.group(2)), ub = unit(two.group(4));
        if (!ua.isEmpty() && !ub.isEmpty() && !ua.equals(ub)) return null;
        String u = ub.isEmpty() ? ua : ub;
        BigDecimal a = bd(two.group(1)), b = bd(two.group(3)), area = a.multiply(b);
        if (FENCE.matcher(t).find() && !has(t, "metros quadrados|area")) {
            BigDecimal around = a.add(b).multiply(TWO);
            String how = "2 × (" + fmt(a) + " + " + fmt(b) + ")";
            if (all.size() == 2) return say("geometria", "São ", around, u.isEmpty() ? "" : " " + u, how);
            Matcher k = find(t, "\\b" + INT + " (?:fios|voltas|fiadas|carreiras)\\b");
            return all.size() == 3 && k != null ? say("geometria", "São ", around.multiply(bd(k.group(1))), u.isEmpty() ? "" : " " + u, how + " = " + fmt(around) + " em cada volta, × " + k.group(1)) : null;
        }
        if (has(t, "triangulo|triangular|circulo|circular|volume|litros por")) return null;
        Matcher cover = find(t, "\\b(caixa|lata|galao|rolo|pacote|saco|litro|balde|peca)s?\\b(?: [a-z]+){0,3}? (?:cobr\\w+|rend\\w+|d\\w+ para|tem|vem com|vem|faz|de|com|pinta)(?: ate| uns)? " + N + " metros quadrados\\b");
        if (cover != null && all.size() == 3 && u.matches("m?") && t.matches(".*\\b(?:quant[oa]s?) (?:" + cover.group(1) + "|galoe|litro)\\w*\\b.*")) {
            BigDecimal each = bd(cover.group(2));
            if (each.signum() == 0) return null;
            BigDecimal exact = area.divide(each, MC), whole = exact.setScale(0, RoundingMode.CEILING);
            String name = cover.group(1).equals("galao") ? whole.compareTo(BigDecimal.ONE) == 0 ? "galão" : "galões" : (cover.group(1).equals("peca") ? "peça" : cover.group(1)) + (whole.compareTo(BigDecimal.ONE) == 0 ? "" : "s");
            return say("geometria", whole.compareTo(BigDecimal.ONE) == 0 ? "Precisa de " : "São ", whole, " " + name, fmt(a) + " × " + fmt(b) + " = " + fmt(area) + " m²; ÷ " + fmt(each) + " = " + fmt(exact) + (whole.compareTo(exact) == 0 ? "" : ", arredondado para cima") + ". Não contei sobra para recortes");
        }
        if (all.size() == 2 && has(t, "metros quadrados|area|metragem") && !has(t, "cada|custa|preco|valor|reais")) return say("geometria", "São ", area, u.isEmpty() ? has(t, "metros quadrados") ? " m²" : "" : " " + u + "²", fmt(a) + " × " + fmt(b));
        return null;
    }

    private static final Pattern FENCE = Pattern.compile("\\b(?:cercar|contornar|cercando|cerca|perimetro|em volta|ao redor|dar (?:a|uma) volta|metros de (?:cerca|arame|muro|tela|grade|rodape|moldura|fita|alambrado))\\b");
}
