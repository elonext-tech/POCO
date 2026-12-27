package tech.elonext.ai.reasoning;

import tech.elonext.ai.reasoning.MathSolver.Answer;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/**
 * Everyday accounts that the unit solver leaves out because the units are implicit: a shopping list with a price for each
 * thing, a price table with how many of each were done, a fixed rate less what was already received, an area by its two
 * sides, a stock that goes up and down. Called after everything else. Each rule uses every number of the sentence; one
 * number left over, or a word that changes the sum (desconto, juros…), means no answer.
 */
final class LedgerMath {
    private LedgerMath() {}

    private static final String N = "(\\d+(?:\\.\\d+)?)", CUR = "(?: ?(?:reais|real|conto|contos|pila|pilas))?";
    private static final Pattern BLOCK = Pattern.compile("\\b(?:desconto|juros|entrada|parcelas?|metade|dobro|triplo|terco|quarto|imposto|taxa|frete|vezes)\\b");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    static Answer solve(String prepared) {
        String t = (" " + prepared + " ").replaceAll("\\br\\$ ?", "").replaceAll("[(),:;?!]|(?<!\\d)\\.|\\.(?!\\d)", " , ").replaceAll("(\\d)(kg|km|m|l|g)\\b", "$1 $2").replaceAll("\\s+", " ");
        List<BigDecimal> all = new ArrayList<>();
        for (Matcher m = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?").matcher(t); m.find(); ) all.add(new BigDecimal(m.group()));
        if (all.isEmpty() || all.size() > 8) return null;
        Answer a;
        if ((a = shared(t, all)) != null || (a = service(t, all)) != null || (a = rest(t, all)) != null || (a = fee(t, all)) != null) return a;
        if (t.indexOf('%') >= 0 || BLOCK.matcher(t).find()) return null;
        if ((a = grades(t, all)) != null || (a = legs(t, all)) != null || (a = years(t, all)) != null || (a = body(t, all)) != null || (a = area(t, all)) != null || (a = average(t, all)) != null || (a = daily(t, all)) != null || (a = groups(t, all)) != null) return a;
        if ((a = shopping(t, all)) != null || (a = table(t, all)) != null || (a = herd(t, all)) != null || (a = production(t, all)) != null || (a = tank(t, all)) != null) return a;
        return stock(t, all);
    }

    private static Answer money(BigDecimal v, String how) { return new Answer("conta", "Dá " + MathSolver.money(v) + ".\nPasso a passo: " + how + ".", v); }
    private static Answer say(String lead, BigDecimal v, String unit, String how) {
        BigDecimal r = v.setScale(2, RoundingMode.HALF_UP);
        return new Answer("conta", lead + (r.compareTo(v) == 0 ? "" : "cerca de ") + MathSolver.fmt(r) + unit + ".\nPasso a passo: " + how + ".", v);
    }
    private static String f(BigDecimal v) { return MathSolver.fmt(v); }
    private static BigDecimal bd(String s) { return new BigDecimal(s); }
    private static boolean has(String t, String w) { return Pattern.compile("\\b(?:" + w + ")\\b").matcher(t).find(); }
    private static Matcher find(String t, String re) { Matcher m = Pattern.compile(re).matcher(t); return m.find() ? m : null; }

    /** "3 quilo de tomate a 7,50 e 2 de cebola a 5 reais". */
    private static Answer shopping(String t, List<BigDecimal> all) {
        Matcher m = Pattern.compile(N + " (?:[a-z]+ ){0,4}?(?:a|por) " + N + CUR + "(?: (?:cada|o quilo|a unidade|o litro|a duzia|o pacote|o metro))?(?= )").matcher(t);
        BigDecimal sum = BigDecimal.ZERO; StringBuilder how = new StringBuilder(); int used = 0;
        while (m.find()) {
            if (m.group().matches(".*\\b(?:hora|horas|metro por|por dia|km).*")) return null;
            BigDecimal q = bd(m.group(1)), p = bd(m.group(2));
            sum = sum.add(q.multiply(p)); used += 2;
            how.append(how.length() == 0 ? "" : " + ").append(f(q)).append(" × ").append(MathSolver.money(p));
        }
        return used >= 4 && used == all.size() && has(t, "compr\\w+|gast\\w+|deu|da|total|pag\\w+|vend\\w+|levei|peguei") ? money(sum, how.toString()) : null;
    }

    /** "cobro 35 na mão e 40 no pé, fiz 6 mão e 4 pé". */
    private static Answer table(String t, List<BigDecimal> all) {
        if (all.size() < 4 || all.size() % 2 != 0) return null;
        Map<String, BigDecimal> price = new LinkedHashMap<>();
        Matcher m = Pattern.compile(N + CUR + " (?:n[oa]|pel[oa]|por|a|o) ([a-z]{2,})").matcher(t);
        int end = 0;
        while (m.find()) { if (price.put(one(m.group(2)), bd(m.group(1))) != null) return null; end = m.end(); }
        if (price.size() * 2 != all.size()) return null;
        BigDecimal sum = BigDecimal.ZERO; StringBuilder how = new StringBuilder(); Set<String> done = new HashSet<>();
        Matcher c = Pattern.compile(N + " (?:de )?([a-z]{2,})").matcher(t.substring(end));
        while (c.find()) {
            BigDecimal p = price.get(one(c.group(2)));
            if (p == null || !done.add(one(c.group(2)))) return null;
            sum = sum.add(p.multiply(bd(c.group(1))));
            how.append(how.length() == 0 ? "" : " + ").append(c.group(1)).append(" × ").append(MathSolver.money(p));
        }
        return done.size() == price.size() ? money(sum, how.toString()) : null;
    }
    private static String one(String w) { return w.endsWith("s") && w.length() > 3 ? w.substring(0, w.length() - 1) : w; }

    /** "12 boi com 18 arroba cada um, a 310 real a arroba". */
    private static Answer herd(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 3 ? null : find(t, N + " [a-z]+ (?:com|de) " + N + " ([a-z]+) cada(?: (?:um|uma))?\\b.* (?:a|por) " + N + CUR + "(?: (?:a|o|cada|por) ([a-z]+))");
        if (m == null || !one(m.group(3)).equals(one(m.group(5)))) return null;
        BigDecimal v = bd(m.group(1)).multiply(bd(m.group(2))).multiply(bd(m.group(4)));
        return money(v, m.group(1) + " × " + m.group(2) + " = " + f(bd(m.group(1)).multiply(bd(m.group(2)))) + ", vezes " + MathSolver.money(bd(m.group(4))));
    }

    /** "85 litro por dia, em 30 dia dá quantos litro". */
    private static Answer production(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 ? null : find(t, N + " ([a-z]+)(?: de [a-z]+)? (?:por|ao|a cada|no) (dia|mes|semana|hora|ano)\\b.*\\b(?:em|durante|por) " + N + " (dia|mes|mese|semana|hora|ano)s?\\b");
        if (m == null || !m.group(3).equals(m.group(5).equals("mese") ? "mes" : m.group(5)) || !t.contains("quant") && !has(t, "da|total")) return null;
        BigDecimal v = bd(m.group(1)).multiply(bd(m.group(4)));
        return say("Dá ", v, " " + (one(m.group(2)).matches("litro|quilo|metro|peca|caixa|saco|hora|pagina|grama") ? one(m.group(2)) + "s" : m.group(2)), m.group(1) + " × " + m.group(4));
    }

    /** "gasolina a 6,20 e botei 35 litros, quanto paguei". */
    private static Answer tank(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 ? null : find(t, "\\b(?:gasolina|etanol|alcool|diesel|carne|leite|cafe|tecido|corda|areia|cimento|racao)(?: (?:esta|ta))? a " + N + CUR + "(?: o (?:litro|quilo|metro|saco))?(?: ,)*(?: e)?(?: eu)? (?:botei|coloquei|pus|abasteci|comprei|levei|peguei) " + N + " (?:litros?|quilos?|kg|metros?|sacos?|l)\\b");
        return m == null || !has(t, "quanto") || has(t, "km") ? null : money(bd(m.group(1)).multiply(bd(m.group(2))), m.group(2) + " × " + MathSolver.money(bd(m.group(1))));
    }

    /** "ganho 180 a diária, trabalhei 11 dia e já peguei 500 de vale, quanto falta receber". */
    private static Answer daily(String t, List<BigDecimal> all) {
        Matcher m = find(t, "\\b(?:ganho|recebo|cobro|diaria de) " + N + CUR + "(?: (?:a|por|na|de) (?:diaria|dia|hora|faxina|aula|visita))?\\b.*?\\b(?:trabalhei|fiz|fui|dei) " + N + " (?:dias?|horas?|diarias?|faxinas?|aulas?|visitas?)\\b(.*)$");
        if (m == null) return null;
        BigDecimal v = bd(m.group(1)).multiply(bd(m.group(2)));
        if (all.size() == 2 && has(t, "quanto|receb\\w+")) return money(v, m.group(2) + " × " + MathSolver.money(bd(m.group(1))));
        Matcher off = all.size() != 3 ? null : find(m.group(3), "\\b(?:peguei|recebi|adiantei|adiantaram|pegaram|tirei) " + N);
        if (off == null || !has(t, "falta|resta|receber|sobra")) return null;
        return money(v.subtract(bd(off.group(1))), m.group(2) + " × " + MathSolver.money(bd(m.group(1))) + " = " + MathSolver.money(v) + ", menos " + MathSolver.money(bd(off.group(1))));
    }

    /** "4 turmas com 32 alunos cada e já corrigi 37 provas, quantas faltam". */
    private static Answer groups(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 3 || !has(t, "faltam?|restam?|sobram?") ? null : find(t, N + " [a-z]+ (?:com|de) " + N + " [a-z]+(?: em)? cada(?: (?:um|uma))?\\b.*?\\bja \\w+ " + N);
        if (m == null) return null;
        BigDecimal v = bd(m.group(1)).multiply(bd(m.group(2)));
        return v.compareTo(bd(m.group(3))) < 0 ? null : say("Faltam ", v.subtract(bd(m.group(3))), "", m.group(1) + " × " + m.group(2) + " = " + f(v) + ", menos " + m.group(3));
    }

    /** "15 kills em 6 partidas dá qual média". */
    private static Answer average(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 || !has(t, "media") ? null : find(t, N + " [a-z]+ em " + N + " ([a-z]+)\\b");
        if (m == null || bd(m.group(2)).signum() == 0 || has(t, "velocidade|km|litros?")) return null;
        return say("A média é ", bd(m.group(1)).divide(bd(m.group(2)), MathContext.DECIMAL128), " por " + (m.group(3).equals("meses") ? "mês" : one(m.group(3))), m.group(1) + " ÷ " + m.group(2));
    }

    /** "um pasto de 250 metro por 400 metro dá quantos hectare", "parede de 6 por 2,80, quantos metro quadrado". */
    private static Answer area(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 ? null : find(t, N + "(?: (?:m|metros?))? (?:por|x) " + N + "(?: (?:m|metros?))?\\b");
        if (m == null) return null;
        BigDecimal v = bd(m.group(1)).multiply(bd(m.group(2)));
        if (has(t, "hectares?|ha")) return say("São ", v.movePointLeft(4), v.movePointLeft(4).compareTo(BigDecimal.ONE) == 0 ? " hectare" : " hectares", m.group(1) + " × " + m.group(2) + " = " + f(v) + " m², e 1 hectare tem 10.000 m²");
        return has(t, "metros? quadrados?|m2|m²") ? say("São ", v, " m²", m.group(1) + " × " + m.group(2)) : null;
    }

    /** "quantos anos se passaram entre a Proclamação, em 1889, e a Revolução de 1930". */
    private static Answer years(String t, List<BigDecimal> all) {
        if (all.size() != 2 || !has(t, "quantos anos") || !has(t, "entre|passaram|passou|separam|depois|antes|diferenca") || has(t, "nasc\\w+|idade")) return null;
        BigDecimal a = all.get(0).min(all.get(1)), b = all.get(0).max(all.get(1));
        if (a.scale() > 0 || b.scale() > 0 || a.intValue() < 1000 || b.intValue() > 2300 || a.equals(b)) return null;
        return new Answer("conta", "Foram " + b.subtract(a) + " anos.\nPasso a passo: " + b + " − " + a + ".", b.subtract(a));
    }

    /** Body mass index from the two measures said with their units. */
    private static Answer body(String t, List<BigDecimal> all) {
        if (all.size() != 2 || !has(t, "imc|indice de massa(?: corporal)?")) return null;
        Matcher w = find(t, N + " (?:kg|quilos?)\\b"), h = find(t, "(?<![\\d.])([12]\\.\\d{1,2}) ?(?:m|metros?)?(?= )");
        if (w == null || h == null || h.group(1).equals(w.group(1))) return null;
        BigDecimal v = bd(w.group(1)).divide(bd(h.group(1)).pow(2), MathContext.DECIMAL128).setScale(1, RoundingMode.HALF_UP);
        String band = v.compareTo(bd("18.5")) < 0 ? "abaixo do peso" : v.compareTo(bd("25")) < 0 ? "peso normal" : v.compareTo(bd("30")) < 0 ? "sobrepeso" : "obesidade";
        return new Answer("conta", "O IMC é " + f(v) + ".\nPasso a passo: " + f(bd(w.group(1))) + " ÷ (" + f(bd(h.group(1))) + " × " + f(bd(h.group(1))) + "). Na tabela para adultos é a faixa \"" + band + "\"; quem avalia a saúde é um profissional.", v);
    }

    /** "deu 286 mais 10% de serviço, dividido por 4 pessoas". */
    private static Answer service(String t, List<BigDecimal> all) {
        Matcher m = find(t, N + CUR + "(?: ,)* (?:mais|com|e) (?:os )?" + N + " ?% (?:de |do )?(?:servico|gorjeta|garcom|taxa)?");
        if (m == null || has(t, "desconto|juros|ao mes")) return null;
        BigDecimal v = bd(m.group(1)).multiply(BigDecimal.ONE.add(bd(m.group(2)).divide(HUNDRED)));
        Matcher p = find(t.substring(m.end() - 1), "(?:dividi\\w*|divid\\w*|rach\\w*|em|entre|para)(?: (?:por|em|entre|para))? " + N + " (?:pessoas|amigos|gente|colegas|casais)?");
        String how = MathSolver.money(bd(m.group(1))) + " + " + m.group(2) + "% = " + MathSolver.money(v);
        if (p != null && all.size() == 3 && bd(p.group(1)).signum() > 0) {
            BigDecimal each = v.divide(bd(p.group(1)), MathContext.DECIMAL128);
            return new Answer("conta", "Cada um paga " + MathSolver.money(each) + ".\nPasso a passo: " + how + ", dividido por " + p.group(1) + ".", each);
        }
        return p == null && all.size() == 2 && has(t, "servico|gorjeta|garcom") ? money(v, how) : null;
    }

    /** "6 amigos dividiram uma conta de 312 e deixaram 10% de gorjeta, quanto cada um pagou". */
    private static Answer shared(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 3 || !has(t, "cada") ? null : find(t, "\\b(\\d+) (?:amigos|amigas|pessoas|colegas|casais|irmaos|primos) (?:dividiram|racharam|dividimos|rachamos|vao dividir|vao rachar) (?:uma |a )?conta de " + N + CUR + "(?: ,)*(?: e)?(?: (?:deixaram|deixamos|deram|pagaram|vao deixar|mais|com))+ " + N + " ?% de (?:gorjeta|servico)");
        if (m == null || bd(m.group(1)).signum() == 0) return null;
        BigDecimal v = bd(m.group(2)).multiply(BigDecimal.ONE.add(bd(m.group(3)).divide(HUNDRED))), each = v.divide(bd(m.group(1)), MathContext.DECIMAL128);
        return new Answer("conta", "Cada um paga " + MathSolver.money(each) + ".\nPasso a passo: " + MathSolver.money(bd(m.group(2))) + " + " + m.group(3) + "% = " + MathSolver.money(v) + ", dividido por " + m.group(1) + ".", each);
    }

    /** "leu 40% de um livro de 350 páginas, quantas faltam": the part not done yet. */
    private static Answer rest(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 || !has(t, "faltam?|restam?|sobram?|sobrou|sobraram|restaram|faltaram") || !has(t, "quant[oa]s?") ? null
            : find(t, "\\b(?:l(?:i|eu)|gast(?:ei|ou)|us(?:ei|ou)|percorr(?:i|eu)|vend(?:i|eu)|com(?:i|eu)|f(?:iz|ez)|pag(?:uei|ou)|corrig(?:i|iu)|plant(?:ei|ou)|colh(?:i|eu)|pint(?:ei|ou)|and(?:ei|ou)) " + N + " ?% (?:de|do|da|dos|das) (?:(?:um|uma|meu|minha|meus|minhas|seu|sua) )?[a-z]+ (?:de|com) " + N);
        if (m == null || bd(m.group(1)).compareTo(HUNDRED) > 0) return null;
        BigDecimal left = HUNDRED.subtract(bd(m.group(1)));
        return say("Faltam ", bd(m.group(2)).multiply(left).divide(HUNDRED), "", "falta " + f(left) + "% de " + f(bd(m.group(2))));
    }

    /** "fiz 3 provas e tirei 6, 7,5 e 9, qual a média": the first number counts the others. */
    private static Answer grades(String t, List<BigDecimal> all) {
        Matcher m = all.size() < 3 || !has(t, "media") || has(t, "pesos?|preciso|passar") ? null : find(t, "\\b(\\d+) (?:provas?|notas?|trabalhos?|simulados?|partidas?|jogos?|quedas?|treinos?|dias?|corridas?)\\b[^\\d]*\\b(?:tir(?:ei|ou)|foram|de|fiz|fez|marqu?(?:ei|ou)|deram|com|notas)\\b[ ,:]*(\\d.*)");
        if (m == null || !all.get(0).equals(bd(m.group(1))) || all.get(0).intValue() != all.size() - 1) return null;
        BigDecimal sum = BigDecimal.ZERO; StringBuilder how = new StringBuilder();
        for (BigDecimal x : all.subList(1, all.size())) { sum = sum.add(x); how.append(how.length() == 0 ? "(" : " + ").append(f(x)); }
        return say("A média é ", sum.divide(all.get(0), MathContext.DECIMAL128), "", how + ") ÷ " + m.group(1));
    }

    private static final Pattern ANIMAL = Pattern.compile("(\\d+) (?:(galinhas?|frangos?|patos?|perus?|avestruz(?:es)?|passaros?|passarinhos?|pessoas?)|(porcos?|vacas?|bois?|cavalos?|egua?s?|cabras?|bodes?|ovelhas?|cachorros?|caes|gatos?|coelhos?|bezerros?|burros?|jumentos?)|(aranhas?)|(formigas?|abelhas?|insetos?))\\b");
    /** "15 galinhas e 6 porcos, quantas patas ao todo". */
    private static Answer legs(String t, List<BigDecimal> all) {
        if (!has(t, "quant[oa]s (?:patas|pernas|pes)")) return null;
        Matcher m = ANIMAL.matcher(t); BigDecimal sum = BigDecimal.ZERO; StringBuilder how = new StringBuilder(); int used = 0;
        while (m.find()) {
            int legs = m.group(2) != null ? 2 : m.group(3) != null ? 4 : m.group(4) != null ? 8 : 6;
            sum = sum.add(bd(m.group(1)).multiply(BigDecimal.valueOf(legs))); used++;
            how.append(how.length() == 0 ? "" : " + ").append(m.group(1)).append(" × ").append(legs);
        }
        return used == 0 || used != all.size() ? null : say("São ", sum, "", how.toString());
    }

    /** "honorários de 20% sobre uma condenação de R$ 48.500,00". */
    private static Answer fee(String t, List<BigDecimal> all) {
        Matcher m = all.size() != 2 || has(t, "desconto|juros|aument\\w+|ao mes|a mais") ? null : find(t, N + " ?% (?:sobre|em cima de|de|do|da|dos|das) (?:(?!\\d)[a-z]+ ){0,5}?" + N);
        return m == null || !has(t, "honorarios?|comissao|multa|corretagem|dizimo|gorjeta|parte|porcentagem|valor") ? null
            : money(bd(m.group(1)).multiply(bd(m.group(2))).divide(HUNDRED), m.group(1) + "% de " + MathSolver.money(bd(m.group(2))));
    }

    private static final Pattern MOVE = Pattern.compile("\\b(?:(tinha|tenho|comecei com|havia|ficaram com)|(ganhei|comprei|recebi|achei|chegaram|entraram|nasceram|coloquei|botei|peguei)|(dei|perdi|gastei|vendi|usei|comi|emprestei|morreram|sairam|quebraram|quebrei|tirei|doei|paguei))(?: (?:mais|so|outros|outras|de volta))? " + N);

    /** "tinha 50 figurinhas, dei 13 e ganhei 8, fiquei com quantas". */
    private static Answer stock(String t, List<BigDecimal> all) {
        if (!has(t, "(?:fiquei|fico|tenho agora|ficou|ficaram)") || !has(t, "quant[oa]s?|qual") || all.size() < 3) return null;
        Matcher m = MOVE.matcher(t);
        BigDecimal v = null; StringBuilder how = new StringBuilder(); int used = 0;
        while (m.find()) {
            BigDecimal n = bd(m.group(4));
            if (m.group(1) != null) { if (v != null) return null; v = n; how.append(f(n)); }
            else if (v == null) return null;
            else { boolean in = m.group(2) != null; v = in ? v.add(n) : v.subtract(n); how.append(in ? " + " : " − ").append(f(n)); }
            used++;
        }
        return v == null || used != all.size() || v.signum() < 0 ? null : say("Fica com ", v, "", how.toString());
    }
}
