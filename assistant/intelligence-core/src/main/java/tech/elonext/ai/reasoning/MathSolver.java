package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.math.*;
import java.util.*;
import java.util.regex.*;

/**
 * School and everyday mathematics solved by rules, never by the model: fractions, successive percentages, equations,
 * 2×2 systems, geometry, interest and instalments, rule of three, divisors. Each solver accepts a request only when it
 * uses every number in it, so a word problem with more in it than the rule knows is left to the next step instead of
 * being answered half way. The first line is the result; the next ones are the steps and the check that was really made.
 */
public final class MathSolver {
    private MathSolver() {}

    public static final class Answer {
        public final String kind, text;
        /** The result as one number, for "e o dobro disso?"; null when it is not a single number. */
        public final BigDecimal value;
        Answer(String kind, String text, BigDecimal value) { this.kind = kind; this.text = text; this.value = value; }
        Answer with(String more) { return new Answer(kind, text + more, value); }
    }

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal PI = new BigDecimal("3.14159265358979323846264338327950288"), HUNDRED = BigDecimal.valueOf(100);
    private static final String NUM = "(\\d+(?:\\.\\d+)?)";
    private static final Pattern ANY = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?");

    /** Symbols that folding would drop, written so they survive it ("x²" → "x^2", "½" → "1/2", "R$" out). */
    public static String readable(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?i)R\\$\\s*", " ").replaceAll("(?i)\\ba\\.\\s?m\\.?", "ao mês ").replaceAll("(?i)\\ba\\.\\s?a\\.?(?!\\p{L})", "ao ano ");
        String[][] m = {{"²", "^2"}, {"³", "^3"}, {"½", " 1/2"}, {"¼", " 1/4"}, {"¾", " 3/4"}, {"⅓", " 1/3"}, {"⅔", " 2/3"}, {"×", " * "}, {"·", " * "}, {"÷", " / "},
            {"−", "-"}, {"–", "-"}, {"√", " raiz quadrada de "}, {"π", " pi "}};
        for (String[] p : m) s = s.replace(p[0], p[1]);
        return s;
    }

    private static final Pattern HALF_YEAR = Pattern.compile("\\b(\\d+|um) anos? e meio\\b");
    /** "um ano e meio" beside an amount per month is 18 months; anywhere else, 1.5 years. */
    private static String halfYears(String t) {
        boolean months = Pattern.compile("\\b(?:por|ao|a cada|no|todo) mes\\b|\\bmensa(?:l|is|lmente)\\b").matcher(t).find();
        Matcher m = HALF_YEAR.matcher(t); StringBuffer b = new StringBuffer();
        while (m.find()) { int n = m.group(1).equals("um") ? 1 : m.group(1).length() > 3 ? 0 : Integer.parseInt(m.group(1)); m.appendReplacement(b, n == 0 ? "$0" : months ? n * 12 + 6 + " meses" : n + ".5 anos"); }
        return m.appendTail(b).toString();
    }

    /** Digits, dotted decimals, "%" and one space between words, from normalized text. */
    static String prepare(String normalized) {
        if (normalized.indexOf('=') >= 0 || normalized.contains("igual a")) normalized = normalized.replaceAll("(?<=[\\p{L}\\d])[,;] (?=[^,;]*(?:=|igual a))", " e ");   // two equations
        String t = Entities.digits(normalized.replaceAll("\\bpor ?cento\\b", "%").replace(" virgula ", " , ").replaceAll("(?<=\\D),(?=\\s)", " ; "));
        t = t.replaceAll("(\\d) (?:;|,) ((?:0 )*\\d+)(?= ?%| [a-z]|$)", "$1 , $2");
        Matcher d = Pattern.compile("(\\d+) , ((?:0 )*\\d+)").matcher(t);
        StringBuffer b = new StringBuffer();
        while (d.find()) d.appendReplacement(b, d.group(1) + "." + d.group(2).replace(" ", ""));
        t = Entities.plainNumbers(d.appendTail(b).toString());
        t = t.replaceAll("(?<!\\bas |\\ba )\\b(\\d+) (horas?|dias?|semanas?|minutos?|quilos?|kg|litros?|metros?|km|quilometros?|toneladas?|xicaras?|copos?|duzias?|pacotes?) e mei[ao]\\b", "$1.5 $2");
        if (HALF_YEAR.matcher(t).find()) t = halfYears(t);
        // "…= 31, x vale quanto" asks; left there, the "x" would become a factor of the 31.
        if (t.indexOf('=') >= 0) t = t.replaceAll("[?!;]", " ").trim().replaceAll("[ ,]+(?:(?:e|entao|ai|o|valor|de|do) )*[xy] (?:vale|e|da|fica|sera|seria)(?: igual a)? (?:quanto|que valor|qual)(?: (?:mesmo|entao|por favor|para mim|mano|ai))*$", "");
        if (t.indexOf('=') >= 0) t = t.replaceAll("[ ,]+(?:(?:e|entao) )*(?:quanto|qual) (?:e|vale|da|fica|seria) (?:o )?(?:valor d[eo] )?[xy]$", "");
        return t.replaceAll("[?!;]", " ").replaceAll("(\\d)[.,](?= |$)", "$1 ").replaceAll("(\\d)%", "$1 %").replaceAll("\\s+", " ").trim().replaceAll("(?: (?:para mim|por favor|por gentileza|agora|ai))+$", "").replaceAll(" (?:da|e|fica|vale|sao) quanto$", "");
    }

    /** The answer, or null when no rule covers the whole request. Never throws for bad input. */
    public static Answer solve(String normalized) {
        if (normalized == null || normalized.length() > 600) return null;
        Answer chance = Chances.solve(normalized);
        return chance != null ? chance : whole(normalized);
    }

    /** School physics from the sentence as typed, because the units (m/s², Ω) do not survive the normalization. */
    public static Answer physics(String typed) {
        return typed == null || typed.length() > 300 ? null : PhysicsMath.solve(java.text.Normalizer.normalize(typed, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", ""));
    }

    /** "resolve aí: 3x + 7 = 34", "raiz de 1764, tô sem calculadora": clauses with no number and no question around the sum, in the text as typed. Null when there is none. */
    public static String withoutChatter(String typed) {
        String n = typed.toLowerCase(Locale.ROOT);
        String[] c = n.split("\\s*(?:[,;](?!\\s*\\d)|:(?!\\d)|\\.(?!\\d)|[!])\\s*");
        if (c.length < 2) return null;
        StringBuilder b = new StringBuilder();
        for (String s : c) if (s.matches(".*(?:\\d|\\b(?:quant[oa]s?|qnt[oa]?s?|qto|qual|que|q|um|uma|dois|duas|tr[eê]s|quatro|cinco|seis|sete|oito|nove|dez|cem|mil|meia|metade|mais|menos|n[aã]o|desconto|juros|raiz)\\b).*")) b.append(b.length() == 0 ? "" : ", ").append(s);
        return b.length() == 0 || b.length() + 3 > n.length() ? null : b.toString();
    }

    private static Answer whole(String normalized) {
        String t = prepare(normalized);
        try {
            Answer a;
            // "… quanto em decimal" asks for the form that the answer already shows.
            String plain = t.replaceAll("(?: (?:da|e|fica|sao))?(?: quanto)? (?:em|na forma) (?:numero )?decimal$", "");
            if (!plain.equals(t) && t.contains("quanto") && !plain.matches(".*[a-z] \\d+/\\d+$") && (a = fractions(plain)) != null) return a;
            if ((a = equations(t)) != null || (a = divisors(t)) != null || (a = geometry(t)) != null || (a = interest(t)) != null
                || (a = percent(t)) != null || (a = proportion(t)) != null || (a = comparison(t)) != null || (a = fractions(t)) != null || (a = statistics(t)) != null || (a = EverydayMath.solve(t)) != null || (a = QuantityMath.solve(normalized.matches(".*\\b(?:da|e|fica|vale|sao) quanto\\W*") ? t + " da quanto" : t)) != null || (a = LedgerMath.solve(normalized.matches(".*\\b(?:da|e|fica|vale|sao) quanto\\W*") ? t + " da quanto" : t)) != null) return a;
        } catch (ArithmeticException | NumberFormatException e) {
            return null;
        }
        return null;
    }

    private static List<BigDecimal> numbers(String t) {
        List<BigDecimal> l = new ArrayList<>();
        for (Matcher m = ANY.matcher(t); m.find(); ) l.add(new BigDecimal(m.group()));
        return l;
    }

    static String fmt(BigDecimal v) { return MathEngine.format(v.setScale(4, RoundingMode.HALF_EVEN).stripTrailingZeros()); }
    private static boolean exact(BigDecimal v) { return v.compareTo(v.setScale(4, RoundingMode.HALF_EVEN)) == 0; }
    private static String approx(BigDecimal v) { return (exact(v) ? "" : "cerca de ") + fmt(v); }
    static String money(BigDecimal v) {
        String[] p = v.setScale(2, RoundingMode.HALF_UP).toPlainString().split("\\.");
        return "R$ " + MathEngine.format(new BigDecimal(p[0])) + "," + p[1];
    }
    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    /** Words for operators, only used on text already known to be about numbers. */
    private static String operators(String t) {
        return (" " + t + " ").replaceAll(" ao quadrado(?= )", " ^2").replaceAll(" ao cubo(?= )", " ^3").replaceAll(" elevado a(?: potencia)?(?= )", " ^").replace(" elevado ", " ")
            .replaceAll(" (?:mais|somado a|somado com)(?= )", " +").replaceAll(" menos(?= )", " -").replaceAll(" (?:vezes|multiplicado por)(?= )", " *")
            .replaceAll(" (?:dividido por|divido por|sobre)(?= )", " /").trim();
    }

    private static final String LEAD = "^(?:(?:oi|por favor|me|voce|sabe|quanto|quanta|qual|que|e|o|a|da|de|sao|calcule|calcula|calcular|resolva|resolve|resolver|resultado|valor|diga|diz|dizer|fala|faz|faca|conta|a conta|ajuda|quero|saber|vale|fica|ficou|ficam|da|dao|vai|ser|seria|mim)\\s+)+";

    // ------------------------------------------------------------------------------------------ fractions

    private static final String[] PARTS = {"meio", "terco", "quarto", "quinto", "sexto", "setimo", "oitavo", "nono", "decimo"};

    private static final Pattern PART = Pattern.compile("\\b(\\d+|um|uma) (meio|terco|quarto|quinto|sexto|setimo|oitavo|nono|decimo|centesimo|milesimo)s?\\b");

    static Answer fractions(String t) {
        if (t.matches(".*\\b(?:dia|data|horas?|semana|janeiro|fevereiro|marco|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro)\\b.*")) return null;
        String s = t.replaceAll("\\b(\\d+) (\\d+) avos\\b", "($1/$2)").replaceAll("\\b(\\d+) sobre (\\d+)\\b", "$1/$2");
        Matcher m = PART.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int d = Arrays.asList(PARTS).indexOf(m.group(2)) + 2;
            if (m.group(2).equals("centesimo")) d = 100; else if (m.group(2).equals("milesimo")) d = 1000;
            m.appendReplacement(b, "(" + (m.group(1).startsWith("u") ? "1" : m.group(1)) + "/" + d + ")");
        }
        s = m.appendTail(b).toString();
        boolean pair = s.matches(".*\\b(?:soma|some|somar|subtracao|diferenca|produto|maior|menor|entre|multiplica|multiplique)\\b.*");
        if (!pair) s = s.replaceAll("\\b(\\d+) e (?:meio|meia)\\b", "($1+1/2)").replaceAll("\\b(\\d+) e \\((\\d+/\\d+)\\)", "($1+$2)").replaceAll("^((?:.* )?)meio(?= )", "$1(1/2)");
        boolean words = !s.equals(t) || s.matches(".*\\d+/\\d+ d[eo] \\d.*");
        String F = "\\(?(\\d+(?:\\.\\d+)?(?:/\\d+)?)\\)?";
        Matcher q;
        if ((q = Pattern.compile(".*\\b(?:simplifi\\w*|reduz\\w*|irredutivel|forma mais simples)\\b.*?(\\d+)/(\\d+)\\D*$").matcher(s)).matches()) {
            Rational r = Rational.evaluate(q.group(1) + "/" + q.group(2));
            BigInteger g = new BigInteger(q.group(1)).gcd(new BigInteger(q.group(2)));
            return new Answer("fração", q.group(1) + "/" + q.group(2) + " = " + r + "." + (g.equals(BigInteger.ONE) ? "\nJá está na forma mais simples." : "\nPasso a passo: dividi os dois por " + g + "."), r.decimal());
        }
        if ((q = Pattern.compile(".*?" + F + " (?:em|para|como) (decimal|numero decimal|porcentagem|percentual)$").matcher(s)).matches() && numbers(s).size() <= 2) {
            Rational r = Rational.evaluate(q.group(1));
            boolean pc = q.group(2).startsWith("p");
            BigDecimal v = pc ? r.decimal().multiply(HUNDRED, MC) : r.decimal();
            return new Answer("fração", r + (exact(v) ? " = " : " ≈ ") + fmt(v) + (pc ? "%" : "") + ".\nPasso a passo: " + q.group(1).replace("/", " ÷ ") + (pc ? " × 100" : "") + ".", v);
        }
        if ((q = Pattern.compile(".*?" + NUM + " (?:em|para|como) (?:uma )?(?:fracao|forma de fracao)$").matcher(s)).matches() && numbers(s).size() == 1) {
            Rational r = Rational.of(q.group(1));
            return new Answer("fração", MathEngine.format(bd(q.group(1))) + " = " + r + ".\nConferindo: " + r.num + " ÷ " + r.den + " = " + MathEngine.format(bd(q.group(1))) + ".", r.decimal());
        }
        if (s.contains("/") && (q = Pattern.compile(".*\\b(maior|menor)\\b[^\\d(]*" + F + " ?(?:ou|e|,|que|do que) ?" + F + "$").matcher(s)).matches()) {
            Rational x = Rational.evaluate(q.group(2)), y = Rational.evaluate(q.group(3));
            int c = x.compareTo(y);
            if (c == 0) return new Answer("fração", q.group(2) + " e " + q.group(3) + " são iguais.\nPasso a passo: as duas valem " + approx(x.decimal()) + ".", null);
            boolean big = q.group(1).equals("maior");
            String win = (c > 0) == big ? q.group(2) : q.group(3), lose = win.equals(q.group(2)) ? q.group(3) : q.group(2);
            return new Answer("fração", "O " + q.group(1) + " é " + win + ".\nPasso a passo: " + win + " é " + approx(Rational.evaluate(win).decimal()) + " e " + lose + " é " + approx(Rational.evaluate(lose).decimal()) + ".", null);
        }
        if ((q = Pattern.compile(".*\\b(soma|some|somar|diferenca|produto|multiplica|multiplique)\\b[^\\d(]*" + F + " (?:e|com|por|mais) " + F + "$").matcher(s)).matches() && s.contains("/"))
            s = "(" + q.group(2) + ")" + (q.group(1).startsWith("so") ? "+" : q.group(1).startsWith("d") ? "-" : "*") + "(" + q.group(3) + ")";
        s = operators(s.replaceAll(LEAD, "")).replaceAll("([)\\d]) d[eoa] (?=[(\\d])", "$1 * ").replaceAll(" (?:e|da|=|igual a)$", "").replaceAll(" =$", "").replace(" ", "");
        int literal = 0;
        for (Matcher l = Pattern.compile("\\d/\\d").matcher(s); l.find(); ) literal++;
        if (literal == 0 || !words && literal < 2 || !s.matches("[0-9.+\\-*/^()]+") || !s.matches(".*[+\\-*^].*|.*\\)/.*")) return null;
        // "3/4/2" has no words and is a plain division; "3/4+1/6" is a sum of fractions.
        Rational r = Rational.evaluate(s);
        String shown = s.replaceAll("\\((\\d+/\\d+)\\)", "$1").replaceAll("([+\\-*])", " $1 ").replace("*", "×").replaceAll("(?<=\\))/(?=\\()", " ÷ ").replaceAll("(?<=\\d/\\d{1,6})/", " ÷ ");
        StringBuilder a = new StringBuilder(shown).append(" = ").append(r);
        if (!r.isInteger()) a.append(exact(r.decimal()) ? " (" : " (cerca de ").append(fmt(r.decimal())).append(")");
        a.append(".");
        Matcher two = Pattern.compile("\\(?(\\d+)/(\\d+)\\)?([+\\-*])\\(?(\\d+)/(\\d+)\\)?").matcher(s);
        if (two.matches()) {
            BigInteger n1 = new BigInteger(two.group(1)), d1 = new BigInteger(two.group(2)), n2 = new BigInteger(two.group(4)), d2 = new BigInteger(two.group(5));
            if (two.group(3).equals("*")) a.append("\nPasso a passo: numeradores ").append(n1.multiply(n2)).append(", denominadores ").append(d1.multiply(d2)).append(", e simplifiquei.");
            else {
                BigInteger l = d1.divide(d1.gcd(d2)).multiply(d2);
                a.append("\nPasso a passo: com denominador ").append(l).append(", fica ").append(n1.multiply(l.divide(d1))).append("/").append(l).append(" ").append(two.group(3)).append(" ")
                    .append(n2.multiply(l.divide(d2))).append("/").append(l).append(".");
            }
        }
        return new Answer("fração", a.toString(), r.decimal());
    }

    // ------------------------------------------------------------------------------------------ percentages

    private static final String DOWN = "desconto|cashback|descontos|queda|baixa|reducao|caiu|cai|baixou|diminuiu|diminui|perdeu|desvalorizou|abatimento", UP = "aumento|aumentos|acrescimo|reajuste|alta|subiu|sobe|aumentou|aumenta|gorjeta|valorizou|valorizacao|cresceu|taxa|multa";

    static Answer percent(String t) {
        if (!t.contains("%") && !t.matches(".*\\b(?:porcentagem|percentual)\\b.*")) return null;
        t = t.replaceAll("% (?:off|a menos)\\b", "% de desconto").replaceAll("% (?:do|da|de|para o|para a) (?:garcom|garconete|servico|taxa de servico|gorjeta)\\b", "% de gorjeta");
        int count = numbers(t).size();
        Matcher m;
        if (count == 2 && (m = Pattern.compile(".*?\\b" + NUM + "(?: [a-z]+)? (?:e|representa|equivale a|corresponde a) (?:quantos?|que|qual) (?:%|porcentagem|percentual) (?:de|do|da) " + NUM + "\\b.*").matcher(t)).matches()) return share(m.group(1), m.group(2));
        if (count == 2 && (m = Pattern.compile(".*?(?:quantos?|que|qual(?: e)?(?: a| o)?) (?:%|porcentagem|percentual)(?: que)? (?:de|do|da) " + NUM + "(?: [a-z]+)? (?:e|sao|representa|da|corresponde a) " + NUM + "\\b.*").matcher(t)).matches()) return share(m.group(2), m.group(1));
        if (count == 2 && (m = Pattern.compile(".*?(?:quantos?|que|qual(?: e)?(?: a| o)?) (?:%|porcentagem|percentual)(?: que)? " + NUM + "(?: [a-z]+)? (?:e|sao|representa|equivale a|corresponde a) (?:de|do|da|em relacao a) " + NUM + "\\b.*").matcher(t)).matches()) return share(m.group(1), m.group(2));
        // "passou de 80 para 100, quantos por cento aumentou"
        if (count == 2 && !t.matches(".*\\d %.*") && t.matches(".*\\b(?:quantos?|qual|que|em)\\b.*(?:%|porcentagem|percentual).*")
            && (m = Pattern.compile(".*?\\b(?:de|custava|era|valia) " + NUM + "(?: reais)?(?: e)?(?: passou)?(?: a custar| a valer)? (?:para|pra|foi para|foi pra|a) " + NUM + "\\b.*|.*?\\b(?:custava|era|valia) " + NUM + "(?: [a-z]+){1,6} " + NUM + "\\b.*").matcher(t)).matches()) {
            BigDecimal a = bd(m.group(1) != null ? m.group(1) : m.group(3)), b = bd(m.group(2) != null ? m.group(2) : m.group(4));
            if (a.signum() == 0) return null;
            BigDecimal v = b.subtract(a).multiply(HUNDRED).divide(a, MC);
            return new Answer("porcentagem", (v.signum() >= 0 ? "Aumentou " : "Diminuiu ") + approx(v.abs()) + "%.\nPasso a passo: a diferença é " + fmt(b.subtract(a).abs()) + ", e " + fmt(b.subtract(a).abs()) + " ÷ " + fmt(a) + " = " + fmt(v.abs().divide(HUNDRED, MC)) + ".", v.abs());
        }
        if (count == 2 && (m = Pattern.compile(".*?" + NUM + "(?: [a-z]+)? (?:e|sao|corresponde a|equivale a|representa) " + NUM + " % (?:de|do) (?:quanto|que (?:numero|valor)|qual (?:numero|valor)|um (?:numero|valor)).*").matcher(t)).matches()) {
            BigDecimal v = bd(m.group(1)).multiply(HUNDRED).divide(bd(m.group(2)), MC);
            return new Answer("porcentagem", "É " + approx(v) + ".\nPasso a passo: " + fmt(bd(m.group(1))) + " ÷ " + fmt(bd(m.group(2)).divide(HUNDRED, MC)) + ". Conferindo: " + fmt(bd(m.group(2))) + "% de " + fmt(v) + " = " + fmt(bd(m.group(1))) + ".", v);
        }
        String plain = operators(t.replaceAll(LEAD, ""));
        if ((m = Pattern.compile(NUM + " ?([+-]) ?" + NUM + " ?%(?: =| e)?").matcher(plain)).matches())
            return steps(bd(m.group(1)), Collections.singletonList(m.group(2).equals("-") ? bd(m.group(3)).negate() : bd(m.group(3))), t);

        // Successive changes over one base: "200 reais com 10% de desconto e depois mais 5%".
        List<BigDecimal> changes = new ArrayList<>();
        Matcher p = Pattern.compile("(?:(\\d+) (?:descontos|aumentos|reajustes) (?:seguidos |sucessivos )?de )?" + NUM + " %(?: (?:de|em) (" + DOWN + "|" + UP + ")\\b)?").matcher(t);
        int last = 0, used = 0, sign = 0;
        while (p.find()) {
            String before = t.substring(last, p.end()), after = p.group(3);
            int s = after != null ? (after.matches(DOWN) ? -1 : 1) : direction(before);
            if (s == 0) s = sign;
            if (s == 0) return null;
            sign = s;
            int times = p.group(1) == null ? 1 : Integer.parseInt(p.group(1));
            if (times > 12 || changes.size() + times > 12) return null;
            for (int i = 0; i < times; i++) changes.add(s > 0 ? bd(p.group(2)) : bd(p.group(2)).negate());
            used += p.group(1) == null ? 1 : 2;
            last = p.end();
        }
        if (changes.isEmpty() || t.matches(".*\\b(?:juros|parcelas?|vezes|cada)\\b.*")) return null;
        String rest = p.replaceAll(" ");
        List<BigDecimal> others = numbers(rest);
        if (others.size() == 1 && used + 1 == count) return steps(others.get(0), changes, t);
        if (others.isEmpty() && changes.size() > 1 && used == count) {
            BigDecimal f = factor(changes), v = f.subtract(BigDecimal.ONE).multiply(HUNDRED, MC);
            return new Answer("porcentagem", "No total é " + (v.signum() < 0 ? "um desconto de " : v.signum() == 0 ? "uma variação de " : "um aumento de ") + fmt(v.abs()) + "%.\nPasso a passo: " + product(changes) + " = " + fmt(f) + ". As porcentagens não se somam, porque cada uma incide sobre o valor já alterado.", v.abs());
        }
        return null;
    }

    private static int direction(String s) {
        int down = -1, up = -1;
        for (Matcher m = Pattern.compile("\\b(?:" + DOWN + ")\\b").matcher(s); m.find(); ) down = m.start();
        for (Matcher m = Pattern.compile("\\b(?:" + UP + ")\\b").matcher(s); m.find(); ) up = m.start();
        return down == up ? 0 : down > up ? -1 : 1;
    }

    private static BigDecimal rate(BigDecimal pct) { return BigDecimal.ONE.add(pct.divide(HUNDRED, MC)); }
    private static BigDecimal factor(List<BigDecimal> c) { BigDecimal f = BigDecimal.ONE; for (BigDecimal x : c) f = f.multiply(rate(x), MC); return f; }
    private static String product(List<BigDecimal> c) { StringBuilder b = new StringBuilder(); for (BigDecimal x : c) b.append(b.length() == 0 ? "" : " × ").append(fmt(rate(x))); return b.toString(); }

    private static Answer steps(BigDecimal base, List<BigDecimal> changes, String t) {
        for (BigDecimal c : changes) if (c.compareTo(HUNDRED.negate()) < 0) return null;   // more than everything off
        // The old price is what is asked, not what is given: "sem desconto custa 100, com 10%…" goes the usual way.
        String before = "(?<!\\d )\\b(?:original|antes d[oae]|antigo|sem (?:o )?desconto|custava antes|(?:preco|valor) (?:cheio|normal|inteiro|de tabela|da etiqueta)|cheio)\\b(?! (?:(?:e|era|de|custa|custava|foi) )*\\d).*";
        if (!t.matches(".*\\b(?:final|novo)\\b.*") && t.matches(".*" + before) && (!t.matches(".*\\b(?:quanto|qual)\\b.*") || t.matches(".*\\b(?:quanto|qual)\\b[^%]*" + before)) || t.matches(".*\\bquanto (?:ele |ela |isso )?custava\\b(?! \\d).*")) {
            BigDecimal f = factor(changes);
            if (f.signum() == 0) return null;
            BigDecimal v = base.divide(f, MC);
            return new Answer("porcentagem", "O valor original era " + approx(v) + ".\nPasso a passo: " + fmt(base) + " ÷ " + fmt(f) + ". Conferindo: " + fmt(v) + " × " + product(changes) + " = " + fmt(v.multiply(f, MC)) + ".", v);
        }
        StringBuilder b = new StringBuilder();
        BigDecimal v = base;
        for (BigDecimal c : changes) {
            BigDecimal n = v.multiply(rate(c), MC);
            b.append(b.length() == 0 ? "" : "; ").append(fmt(v)).append(" × ").append(fmt(rate(c))).append(" = ").append(fmt(n));
            v = n;
        }
        BigDecimal diff = v.subtract(base).abs();
        boolean asksDiff = t.matches(".*\\b(?:quanto|qual)(?: [a-z]+){0,3} (?:o |do |de )?(?:valor do |valor da )?(?:desconto|aumento|acrescimo|gorjeta|economiz\\w*)$") && !t.matches(".*\\b(?:com|depois|apos)\\b [^?]*$");
        String what = v.compareTo(base) < 0 ? "desconto" : "aumento";
        if (asksDiff) return new Answer("porcentagem", "O " + what + " é de " + approx(diff) + ".\nPasso a passo: " + b + ".", diff);
        return new Answer("porcentagem", "Fica " + approx(v) + ".\nPasso a passo: " + b + " (" + what + " total de " + fmt(diff) + ").", v);
    }

    private static Answer share(String part, String whole) {
        BigDecimal v = bd(part).multiply(HUNDRED).divide(bd(whole), MC);
        return new Answer("porcentagem", fmt(bd(part)) + " é " + approx(v) + "% de " + fmt(bd(whole)) + ".\nPasso a passo: " + fmt(bd(part)) + " ÷ " + fmt(bd(whole)) + " × 100.", v);
    }

    // ------------------------------------------------------------------------------------------ equations

    static Answer equations(String t) {
        String s = " " + t.replaceAll("\\bxis\\b", "x").replaceAll("\\b(?:ipsilon|ipsilone)\\b", "y") + " ";
        s = s.replaceFirst("^ (?:[a-z]+ )*?(?:descobr[ae]|descubra|ach[ae]|calcul[ae]|encontr[ae]|determine|qual(?: e)?|quanto e) (?:o )?(?:valor d[eo] )?x(?: (?:em|na|de|se|quando))? ?:? ?(?=\\d|\\()", " ");   // "descobre o x: 7x + 3 = 24"
        // "3x + 7 = 31, x vale quanto": what comes after the last number asks, it is not another factor of the equation.
        Matcher tail = Pattern.compile("^(.*=\\s*-?\\d+(?:\\.\\d+)?|.*=.*[+\\-] ?\\d+(?:\\.\\d+)?),? ((?:[a-z]+[ ,]*)+)$").matcher(s.trim());
        if (tail.matches() && !tail.group(2).matches(".*\\b(?:mais|menos|vezes|dividido|sobre|ao|elevado|por|e [a-z])\\b.*") && !tail.group(2).trim().matches("[xy]")) s = " " + tail.group(1) + " ";
        boolean spoken = false;
        Matcher sd = Pattern.compile(" (?:a )?soma de 2 numeros e (?:igual a )?" + NUM + "\\b.*? diferenca(?: entre eles| deles)? e (?:igual a )?" + NUM + "\\b.*").matcher(s);
        if (sd.find() && numbers(s).size() == 3) return system("x+y=" + sd.group(1), "x-y=" + sd.group(2));
        if (s.matches(".* um numero .*") && !s.matches(".* [xy] .*")) {
            s = s.replaceAll(" o dobro de um numero ", " 2 x ").replaceAll(" o triplo de um numero ", " 3 x ").replaceAll(" a metade de um numero ", " x / 2 ").replaceAll(" um numero ", " x ")
                .replaceAll(" (?:qual|quanto|que numero)\\b.*$", " ").replaceAll(" (?:da|resulta em|vale|e) (?=\\d)", " = ");
            spoken = true;
        }
        s = s.replaceAll(" (?:e |que e )?igual a(?= )", " =").replaceAll(" (?:resulta em|da)(?= -?\\d)", " =");
        if (!s.contains("=") || !s.matches(".*(?:\\b|\\d)[xy]\\b.*")) return null;
        s = operators(s.trim()).replaceAll("(?<=\\d) ?x ?(?=\\d)", "*");
        s = s.replaceAll("^.*?\\b(?:valor|valores) de (?:x|y|x e y|x e de y)(?: e y)? (?:em|na|no|quando|se|para|que resolve|para que)\\b", " ").replaceAll("^(?:quanto|quando) vale x (?:em|na|quando|se|para)\\b", " ")
            .replaceAll("[ ,]*(?:,|e|entao)? ?(?:quanto|qual|quais|ache|encontre|determine|calcule)\\b[^=]*$", " ");
        s = (" " + s + " ").replaceAll(" (?:resolve|resolva|resolver|calcule|calcula|ache|acha|achar|encontre|encontra|determine|solucao|raizes|raiz|equacao|equacoes|sistema|qual|quais|que|quero|por favor|para mim|para|me|ajuda|se|os|o|as|a|da|do|de|na|no|em|sao|numeros?|seguinte|primeiro|segundo|grau|oi|pode|voce|resolvendo|sabendo|:|quando|valor)(?= )", " ");
        s = s.replaceAll(" (?:resolve|resolva|resolver|calcule|calcula|ache|acha|encontre|determine|solucao|raizes|equacao|equacoes|sistema|qual|quais|que|para|me|se|o|as|a|da|do|de|na|no|em|sao|numeros?|valor)(?= )", " ").replaceAll("\\s+", " ").trim().replaceAll("^e ", "").replaceAll(" e$", "");
        String[] eq = s.split("(?: e |,|:| ; )");
        List<String> list = new ArrayList<>();
        for (String e : eq) if (!e.trim().isEmpty()) list.add(e.replace(" ", ""));
        for (String e : list) if (!e.matches("[0-9xy.+\\-*/^()]+=[0-9xy.+\\-*/^()]+")) return null;
        if (list.size() == 2) return system(list.get(0), list.get(1));
        if (list.size() != 1 || list.get(0).contains("y") && list.get(0).contains("x")) return null;
        return single(list.get(0).replace('y', 'x'), list.get(0).contains("y") ? "y" : spoken ? "o número" : "x");
    }

    private static Answer single(String eq, String name) {
        String[] side = eq.split("=");
        Map<Integer, Rational> l = new Poly(side[0]).read(), r = new Poly(side[1]).read(), p = Poly.add(l, r, -1);
        Rational a = Poly.at(p, 20), b = Poly.at(p, 10), c = Poly.at(p, 0);
        for (Integer k : p.keySet()) if (k > 20 || k % 10 != 0) return null;
        String var = name.length() > 1 ? "x" : name;
        if (a.signum() == 0 && b.signum() == 0)
            return new Answer("equação", c.signum() == 0 ? "Vale para qualquer valor de " + var + ": os dois lados são sempre iguais." : "Não tem solução: os dois lados nunca ficam iguais.", null);
        if (a.signum() == 0) {
            Rational x = c.negate().divide(b);
            Rational check = Poly.value(l, x, Rational.ZERO);
            if (!check.equals(Poly.value(r, x, Rational.ZERO))) return null;
            return new Answer("equação", name.equals("o número") ? "O número é " + value(x) + "." : var + " = " + value(x) + ".",
                x.decimal()).with("\nPasso a passo: juntando os termos fica " + Poly.show(b, var) + " = " + c.negate().shown() + "; divido por " + b.shown() + ".\nConferindo: com " + var + " = " + x.shown() + ", os dois lados dão " + check.shown() + ".");
        }
        Rational delta = b.multiply(b).subtract(Rational.of(4).multiply(a).multiply(c));
        String head = "\nPasso a passo: Δ = b² − 4ac = " + delta.shown();
        if (delta.signum() < 0) return new Answer("equação", "Não tem solução nos números reais." + head + ", que é negativo, então não existe raiz quadrada real.", null);
        Rational two = a.multiply(Rational.of(2)), root = delta.sqrt();
        if (root != null) {
            Rational x1 = b.negate().add(root).divide(two), x2 = b.negate().subtract(root).divide(two);
            for (Rational x : new Rational[] {x1, x2}) if (Poly.value(p, x, Rational.ZERO).signum() != 0) return null;
            if (x1.equals(x2)) return new Answer("equação", var + " = " + value(x1) + " (raiz dupla).", x1.decimal()).with(head + ", então há uma só raiz: −b ÷ 2a.\nConferindo: com " + var + " = " + x1.shown() + ", os dois lados dão " + Poly.value(l, x1, Rational.ZERO).shown() + ".");
            Rational lo = x1.compareTo(x2) < 0 ? x1 : x2, hi = lo == x1 ? x2 : x1;
            return new Answer("equação", var + " = " + value(lo) + " ou " + var + " = " + value(hi) + ".", null).with(head + "; " + var + " = (" + b.negate().shown() + " ± " + root.shown() + ") ÷ " + two.shown()
                + ".\nConferindo: com " + lo.shown() + " os dois lados dão " + Poly.value(l, lo, Rational.ZERO).shown() + "; com " + hi.shown() + ", " + Poly.value(l, hi, Rational.ZERO).shown() + ".");
        }
        BigDecimal rt = MathEngine.sqrt(delta.decimal()), d2 = two.decimal(), nb = b.negate().decimal();
        BigDecimal x1 = nb.subtract(rt, MC).divide(d2, MC), x2 = nb.add(rt, MC).divide(d2, MC);
        BigDecimal err = a.decimal().multiply(x1, MC).add(b.decimal(), MC).multiply(x1, MC).add(c.decimal(), MC).abs();
        if (err.compareTo(new BigDecimal("1e-9").multiply(BigDecimal.ONE.add(c.decimal().abs()))) > 0) return null;
        BigDecimal lo = x1.min(x2), hi = x1.max(x2);
        return new Answer("equação", var + " ≈ " + fmt(lo) + " ou " + var + " ≈ " + fmt(hi) + ".", null).with(head + "; " + var + " = (" + b.negate().shown() + " ± √" + delta.shown() + ") ÷ " + two.shown() + ".\nConferindo: substituindo, a diferença entre os lados é zero, fora o arredondamento.");
    }

    private static String value(Rational r) {
        BigDecimal d = r.decimal();
        return r.isInteger() || exact(d) ? fmt(d) : r + " (cerca de " + fmt(d) + ")";
    }

    private static Answer system(String e1, String e2) {
        Rational[][] m = new Rational[2][];
        String[] eq = {e1, e2};
        List<Map<Integer, Rational>> left = new ArrayList<>(), right = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String[] side = eq[i].split("=");
            Map<Integer, Rational> l = new Poly(side[0]).read(), r = new Poly(side[1]).read(), p = Poly.add(l, r, -1);
            for (Integer k : p.keySet()) if (k != 0 && k != 1 && k != 10) return null;
            m[i] = new Rational[] {Poly.at(p, 10), Poly.at(p, 1), Poly.at(p, 0).negate()};
            left.add(l); right.add(r);
        }
        Rational det = m[0][0].multiply(m[1][1]).subtract(m[0][1].multiply(m[1][0]));
        Rational dx = m[0][2].multiply(m[1][1]).subtract(m[0][1].multiply(m[1][2])), dy = m[0][0].multiply(m[1][2]).subtract(m[0][2].multiply(m[1][0]));
        if (det.signum() == 0)
            return new Answer("sistema", dx.signum() == 0 && dy.signum() == 0 ? "O sistema tem infinitas soluções: as duas equações dizem a mesma coisa." : "O sistema não tem solução: as duas equações se contradizem.", null);
        Rational x = dx.divide(det), y = dy.divide(det);
        StringBuilder check = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            Rational a = Poly.value(left.get(i), x, y);
            if (!a.equals(Poly.value(right.get(i), x, y))) return null;
            check.append(i == 0 ? "" : " e ").append("na ").append(i == 0 ? "primeira" : "segunda").append(" os dois lados dão ").append(a.shown());
        }
        return new Answer("sistema", "x = " + value(x) + " e y = " + value(y) + ".", null).with("\nConferindo: " + check + ".");
    }

    /** Polynomials in x and y with exact coefficients; the key is 10 × degree in x + degree in y, total degree up to 4. */
    private static final class Poly {
        final String s; int i, depth;
        Poly(String e) { s = e; if (s.length() > 200) throw new ArithmeticException("equação longa demais"); }
        static Rational at(Map<Integer, Rational> p, int k) { Rational r = p.get(k); return r == null ? Rational.ZERO : r; }
        static Map<Integer, Rational> add(Map<Integer, Rational> a, Map<Integer, Rational> b, int sign) {
            Map<Integer, Rational> r = new TreeMap<>(a);
            for (Map.Entry<Integer, Rational> e : b.entrySet()) {
                Rational v = at(r, e.getKey()).add(sign < 0 ? e.getValue().negate() : e.getValue());
                if (v.signum() == 0) r.remove(e.getKey()); else r.put(e.getKey(), v);
            }
            return r;
        }
        static Map<Integer, Rational> times(Map<Integer, Rational> a, Map<Integer, Rational> b) {
            Map<Integer, Rational> r = new TreeMap<>();
            for (Map.Entry<Integer, Rational> x : a.entrySet()) for (Map.Entry<Integer, Rational> y : b.entrySet()) {
                int k = x.getKey() + y.getKey();
                if (k / 10 + k % 10 > 4) throw new ArithmeticException("grau alto demais");
                r = add(r, Collections.singletonMap(k, x.getValue().multiply(y.getValue())), 1);
            }
            return r;
        }
        static Rational value(Map<Integer, Rational> p, Rational x, Rational y) {
            Rational v = Rational.ZERO;
            for (Map.Entry<Integer, Rational> e : p.entrySet()) v = v.add(e.getValue().multiply(x.pow(e.getKey() / 10)).multiply(y.pow(e.getKey() % 10)));
            return v;
        }
        static String show(Rational c, String var) { return (c.equals(Rational.ONE) ? "" : c.equals(Rational.ONE.negate()) ? "−" : c.isInteger() ? c.shown() : "(" + c.shown() + ")") + var; }

        Map<Integer, Rational> read() {
            Map<Integer, Rational> v = sum();
            if (i != s.length()) throw new ArithmeticException("equação inválida");
            return v;
        }
        boolean eat(char c) { if (i < s.length() && s.charAt(i) == c) { i++; return true; } return false; }
        Map<Integer, Rational> sum() {
            if (++depth > 20) throw new ArithmeticException("equação profunda demais");
            Map<Integer, Rational> v = product();
            while (true) {
                if (eat('+')) v = add(v, product(), 1);
                else if (eat('-')) v = add(v, product(), -1);
                else { depth--; return v; }
            }
        }
        Map<Integer, Rational> product() {
            Map<Integer, Rational> v = power();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (eat('*')) v = times(v, power());
                else if (eat('/')) {
                    Map<Integer, Rational> d = power();
                    if (d.size() != 1 || !d.containsKey(0)) throw new ArithmeticException("divisão por incógnita");
                    v = times(v, Collections.singletonMap(0, Rational.ONE.divide(d.get(0))));
                } else if (c == 'x' || c == 'y' || c == '(') v = times(v, power());
                else break;
            }
            return v;
        }
        Map<Integer, Rational> power() {
            if (eat('-')) return times(Collections.singletonMap(0, Rational.of(-1)), power());
            if (eat('+')) return power();
            Map<Integer, Rational> b;
            if (eat('(')) { b = sum(); if (!eat(')')) throw new ArithmeticException("parêntese não fechado"); }
            else if (eat('x')) b = Collections.singletonMap(10, Rational.ONE);
            else if (eat('y')) b = Collections.singletonMap(1, Rational.ONE);
            else {
                int a = i;
                while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                if (a == i) throw new ArithmeticException("número esperado");
                Rational r = Rational.of(s.substring(a, i));
                b = r.signum() == 0 ? Collections.<Integer, Rational>emptyMap() : Collections.singletonMap(0, r);
            }
            if (!eat('^')) return b;
            int a = i;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            int n = Integer.parseInt(s.substring(a, i));
            if (n > 4 && !(b.size() <= 1 && b.containsKey(0)) || n > 60) throw new ArithmeticException("grau alto demais");
            Map<Integer, Rational> r = Collections.singletonMap(0, Rational.ONE);
            for (int k = 0; k < n; k++) r = times(r, b);
            return r;
        }
    }

    // ------------------------------------------------------------------------------------------ divisors

    static Answer divisors(String t) {
        Matcher m;
        if ((m = Pattern.compile(".*\\b(mmc|minimo multiplo comum|mdc|maximo divisor comum|maior divisor comum|menor multiplo comum)\\b(.*)$").matcher(t)).matches()) {
            List<BigDecimal> l = numbers(m.group(2));
            if (l.size() < 2 || l.size() > 10 || !m.group(2).matches("[^a-z]*(?:(?:de|entre|dos|numeros|os|e|do|a|com)\\b[^a-z]*)*")) return null;
            boolean lcm = m.group(1).matches("mmc|m[ie]n.*");
            BigInteger r = l.get(0).toBigIntegerExact();
            StringBuilder shown = new StringBuilder();
            for (BigDecimal x : l) {
                BigInteger v = x.toBigIntegerExact();
                if (v.signum() <= 0) return null;
                shown.append(shown.length() == 0 ? "" : ", ").append(v);
                r = lcm ? r.divide(r.gcd(v)).multiply(v) : r.gcd(v);
            }
            StringBuilder check = new StringBuilder();
            for (BigDecimal x : l) check.append(check.length() == 0 ? "" : "; ").append(lcm ? r + " ÷ " + x + " = " + r.divide(x.toBigIntegerExact()) : x + " ÷ " + r + " = " + x.toBigIntegerExact().divide(r));
            return new Answer("divisores", "O " + (lcm ? "MMC" : "MDC") + " de " + shown + " é " + MathEngine.format(new BigDecimal(r)) + ".\nConferindo: " + check + ", todas exatas.", new BigDecimal(r));
        }
        if (numbers(t).size() != 1) return null;
        if ((m = Pattern.compile("(?:.* )?(\\d{1,12}) (?:e|eh) (?:um )?(?:numero )?primo.*|.*\\bnumero (\\d{1,12}) e primo.*").matcher(t)).matches()) {
            long n = Long.parseLong(m.group(1) != null ? m.group(1) : m.group(2));
            List<Long> f = factor(n);
            return f.size() == 1 && n > 1 ? new Answer("divisores", "Sim, " + n + " é primo.\nPasso a passo: não é divisível por nenhum número até a raiz quadrada dele.", null)
                : new Answer("divisores", "Não, " + n + " não é primo." + (n < 2 ? "" : "\nPasso a passo: " + n + " = " + join(f) + "."), null);
        }
        if ((m = Pattern.compile(".*\\b(?:fatores primos|fatora|fatore|fatorar|fatoracao|decomponha|decompoe|decomposicao)\\b.*").matcher(t)).matches()) {
            long n = numbers(t).get(0).longValueExact();
            if (n < 2 || n > 1_000_000_000_000L) return null;
            return new Answer("divisores", n + " = " + join(factor(n)) + ".", null);
        }
        if (t.matches(".*\\bdivisores (?:de|do|do numero)\\b.*")) {
            long n = numbers(t).get(0).longValueExact();
            if (n < 1 || n > 1_000_000) return null;
            List<Long> d = new ArrayList<>();
            for (long k = 1; k <= n; k++) if (n % k == 0) d.add(k);
            StringBuilder b = new StringBuilder();
            for (long k : d) b.append(b.length() == 0 ? "" : ", ").append(k);
            return new Answer("divisores", "Os divisores de " + n + " são " + b + " (" + d.size() + " ao todo).", BigDecimal.valueOf(d.size()));
        }
        return null;
    }

    private static List<Long> factor(long n) {
        List<Long> f = new ArrayList<>();
        for (long k = 2; k * k <= n; k++) while (n % k == 0) { f.add(k); n /= k; }
        if (n > 1) f.add(n);
        return f;
    }
    private static String join(List<Long> f) { StringBuilder b = new StringBuilder(); for (long k : f) b.append(b.length() == 0 ? "" : " × ").append(k); return b.toString(); }

    // ------------------------------------------------------------------------------------------ geometry

    private static final String LEN = "(mm|cm|km|m|metros?|centimetros?|milimetros?|quilometros?|polegadas?|pes)";

    private static BigDecimal take(Map<String, BigDecimal> v, String k) { return v.get(k); }

    static Answer geometry(String t) {
        Matcher m = Pattern.compile("\\b(quadrado|quadrada|retangulo|retangular|triangulo|circulo|circunferencia|circular|triangular|trapezio|losango|paralelogramo|cubo|paralelepipedo|caixa|cilindro|cone|esfera|bola|pizza|hipotenusa|cateto|catetos)\\b").matcher(t);
        if (!m.find()) return null;
        String shape = m.group(1);
        if (shape.equals("triangular")) shape = "triangulo";
        BigDecimal PI = MathSolver.PI;
        Matcher own = Pattern.compile("(?: (?:usando|considerando|com|use|considere|sendo|adotando|e))? (?:o )?(?:valor de )?pi (?:=|igual a|como|de|valendo|e|vale)? ?(3(?:\\.1\\d*)?)(?= |$)").matcher(t);
        if (own.find()) { PI = bd(own.group(1)); t = t.substring(0, own.start()) + t.substring(own.end()); }   // the value of π the question asks for
        // "5 ao quadrado", "9 metros quadrados" are not shapes.
        if (t.contains("ao quadrado") || t.contains("ao cubo") || t.contains("raiz")) return null;
        if (t.matches(".*\\btriangulo\\b.*") && !shape.startsWith("h") && t.matches(".*\\b(?:hipotenusa|cateto|catetos)\\b.*")) shape = "hipotenusa";
        if (shape.startsWith("cateto")) shape = "hipotenusa";
        boolean area = t.matches(".*\\barea\\b.*"), perimeter = t.matches(".*\\b(?:perimetro|comprimento da circunferencia|comprimento de uma circunferencia|contorno|volta)\\b.*") || shape.equals("circunferencia") && !area && t.contains("comprimento");
        boolean volume = t.matches(".*\\b(?:volume|capacidade)\\b.*"), diagonal = t.matches(".*\\bdiagonal\\b(?! m).*");
        List<BigDecimal> all = numbers(t);
        if (all.isEmpty() || all.size() > 3) return null;
        Set<String> units = new TreeSet<>();
        for (Matcher u = Pattern.compile("\\d ?" + LEN + "\\b").matcher(t); u.find(); ) units.add(unit(u.group(1)));
        if (units.size() > 1) return null;
        String u1 = units.isEmpty() ? "" : " " + units.iterator().next(), u2 = u1.isEmpty() ? "" : u1 + "²", u3 = u1.isEmpty() ? "" : u1 + "³";
        Map<String, BigDecimal> v = labels(t);
        BigDecimal a = all.get(0), b = all.size() > 1 ? all.get(1) : null, c = all.size() > 2 ? all.get(2) : null;
        BigDecimal two = BigDecimal.valueOf(2);
        switch (shape) {
            case "hipotenusa": {
                if (all.size() != 2) return null;
                BigDecimal h = take(v, "hipotenusa");
                boolean asksCateto = h != null && t.matches(".*\\b(?:outro cateto|cateto)\\b.*");
                if (area) return h != null ? null : done("A área é ", a.multiply(b).divide(two), u2, fmt(a) + " × " + fmt(b) + " ÷ 2");
                if (asksCateto) {
                    BigDecimal o = h.compareTo(a) == 0 ? b : a;
                    if (h.compareTo(o) <= 0) return new Answer("geometria", "Isso não forma um triângulo retângulo: a hipotenusa tem de ser o maior lado.", null);
                    return done("O outro cateto mede ", MathEngine.sqrt(h.multiply(h).subtract(o.multiply(o))), u1, "Pitágoras, " + fmt(h) + "² − " + fmt(o) + "² = " + fmt(h.multiply(h).subtract(o.multiply(o))) + ", e tirei a raiz quadrada");
                }
                BigDecimal sq = a.multiply(a).add(b.multiply(b));
                return done("A hipotenusa mede ", MathEngine.sqrt(sq), u1, "Pitágoras, " + fmt(a) + "² + " + fmt(b) + "² = " + fmt(sq) + ", e tirei a raiz quadrada");
            }
            case "quadrado": case "quadrada": {
                if (all.size() != 1) return null;
                if (t.matches(".*\\b(?:lado|lados|mede cada)\\b.*") && (area || perimeter) && v.get("lado") == null)
                    return perimeter ? done("Cada lado mede ", a.divide(BigDecimal.valueOf(4), MC), u1, fmt(a) + " ÷ 4 lados") : done("Cada lado mede ", MathEngine.sqrt(a), u1, "a raiz quadrada de " + fmt(a));
                if (area) return done("A área é ", a.multiply(a), u2, fmt(a) + " × " + fmt(a));
                if (perimeter) return done("O perímetro é ", a.multiply(BigDecimal.valueOf(4)), u1, "4 × " + fmt(a));
                return diagonal ? done("A diagonal mede ", a.multiply(MathEngine.sqrt(two), MC), u1, fmt(a) + " × √2") : null;
            }
            case "retangulo": case "retangular": case "paralelogramo": {
                if (all.size() != 2) return null;
                if (area && t.matches(".*\\bareas? (?:de |e |= ?|igual a )+\\d.*")) return null;
                if (area) return done("A área é ", a.multiply(b), u2, fmt(a) + " × " + fmt(b));
                if (perimeter) return done("O perímetro é ", a.add(b).multiply(two), u1, "2 × (" + fmt(a) + " + " + fmt(b) + ")");
                return diagonal && shape.startsWith("r") ? done("A diagonal mede ", MathEngine.sqrt(a.multiply(a).add(b.multiply(b))), u1, "a raiz quadrada de " + fmt(a) + "² + " + fmt(b) + "²") : null;
            }
            case "triangulo": {
                if (area && all.size() == 2) return done("A área é ", a.multiply(b).divide(two), u2, "base × altura ÷ 2 = " + fmt(a) + " × " + fmt(b) + " ÷ 2");
                if (all.size() == 1 && perimeter && t.contains("equilatero")) return done("O perímetro é ", a.multiply(BigDecimal.valueOf(3)), u1, "3 × " + fmt(a));
                if (all.size() != 3 || !(area || perimeter)) return null;
                BigDecimal p = a.add(b).add(c), max = a.max(b).max(c);
                if (max.multiply(two).compareTo(p) >= 0) return new Answer("geometria", "Esses lados não formam um triângulo: o maior precisa ser menor que a soma dos outros dois.", null);
                if (perimeter) return done("O perímetro é ", p, u1, fmt(a) + " + " + fmt(b) + " + " + fmt(c));
                BigDecimal h = p.divide(two);
                return done("A área é ", MathEngine.sqrt(h.multiply(h.subtract(a)).multiply(h.subtract(b)).multiply(h.subtract(c))), u2, "fórmula de Heron, com meio perímetro " + fmt(h));
            }
            case "circulo": case "circunferencia": case "circular": case "pizza": {
                if (all.size() != 1 || !(area || perimeter)) return null;
                boolean d = t.contains("diametro");
                if (!d && !t.contains("raio")) return null;
                if (t.matches(".*\\b(?:qual|quanto) (?:e |mede )?(?:o )?(?:raio|diametro)\\b.*")) return null;
                BigDecimal r = d ? a.divide(two) : a;
                String half = d ? "o raio é " + fmt(r) + "; " : "";
                return area ? done("A área é ", PI.multiply(r).multiply(r), u2, half + "π × " + fmt(r) + "²") : done("O comprimento é ", PI.multiply(two).multiply(r), u1, half + "2 × π × " + fmt(r));
            }
            case "trapezio": {
                BigDecimal h = take(v, "altura");
                if (!area || all.size() != 3 || h == null) return null;
                BigDecimal sum = a.add(b).add(c).subtract(h);
                return done("A área é ", sum.multiply(h).divide(two), u2, "soma das bases × altura ÷ 2 = " + fmt(sum) + " × " + fmt(h) + " ÷ 2");
            }
            case "losango":
                return area && all.size() == 2 && t.contains("diagona") ? done("A área é ", a.multiply(b).divide(two), u2, fmt(a) + " × " + fmt(b) + " ÷ 2") : null;
            case "cubo":
                if (all.size() != 1) return null;
                return volume ? done("O volume é ", a.pow(3), u3, fmt(a) + "³") : area ? done("A área total é ", a.multiply(a).multiply(BigDecimal.valueOf(6)), u2, "6 faces × " + fmt(a) + "²") : null;
            case "paralelepipedo": case "caixa":
                return volume && all.size() == 3 ? done("O volume é ", a.multiply(b).multiply(c), u3, fmt(a) + " × " + fmt(b) + " × " + fmt(c)) : null;
            case "cilindro": case "cone": {
                BigDecimal h = take(v, "altura"), r = take(v, "raio"), d = take(v, "diametro");
                if (r == null && d != null) r = d.divide(two);
                if (!volume || all.size() != 2 || h == null || r == null) return null;
                BigDecimal full = PI.multiply(r).multiply(r).multiply(h);
                return shape.equals("cone") ? done("O volume é ", full.divide(BigDecimal.valueOf(3), MC), u3, "π × " + fmt(r) + "² × " + fmt(h) + " ÷ 3") : done("O volume é ", full, u3, "π × " + fmt(r) + "² × " + fmt(h));
            }
            default: {   // esfera, bola
                if (!volume || all.size() != 1 || !t.matches(".*\\b(?:raio|diametro)\\b.*")) return null;
                BigDecimal r = t.contains("diametro") ? a.divide(two) : a;
                return done("O volume é ", PI.multiply(r.pow(3)).multiply(BigDecimal.valueOf(4)).divide(BigDecimal.valueOf(3), MC), u3, "4 ÷ 3 × π × " + fmt(r) + "³");
            }
        }
    }

    private static Answer done(String lead, BigDecimal v, String unit, String how) { return new Answer("geometria", lead + approx(v) + unit + ".\nPasso a passo: " + how + ".", v); }

    private static String unit(String u) { return u.startsWith("metro") ? "m" : u.startsWith("cent") ? "cm" : u.startsWith("mili") ? "mm" : u.startsWith("quilo") ? "km" : u.startsWith("pol") ? "polegadas" : u; }

    /** "altura de 5 cm", "5 cm de altura": the measure each word names. */
    private static Map<String, BigDecimal> labels(String t) {
        String name = "(lado|base|altura|raio|diametro|aresta|comprimento|largura|hipotenusa|cateto)";
        Map<String, BigDecimal> out = new HashMap<>();
        List<BigDecimal> all = numbers(t);
        Matcher after = Pattern.compile("\\b" + NUM + "(?: ?" + LEN + ")? de " + name + "\\b").matcher(t), before = Pattern.compile("\\b" + name + "(?: (?:de|e|igual a|=|mede|medindo|vale|com|tem))* " + NUM + "\\b").matcher(t);
        while (after.find()) out.putIfAbsent(after.group(3), pickSame(all, after.group(1)));
        if (out.isEmpty()) while (before.find()) out.putIfAbsent(before.group(1), pickSame(all, before.group(2)));
        return out;
    }
    private static BigDecimal pickSame(List<BigDecimal> all, String s) { for (BigDecimal b : all) if (b.compareTo(new BigDecimal(s)) == 0) return b; return null; }

    // ------------------------------------------------------------------------------------------ interest

    private static final Pattern RATE = Pattern.compile("\\b" + NUM + " %(?: de juros?)?(?: (?:compostos|simples))? (?:ao|a|por|no|de juros? ao) (mes|ano|dia)\\b"), PERIOD = Pattern.compile("(?<!% ao )(?<!% )\\b(\\d+) (dias?|mes|meses|anos?)\\b");

    static Answer interest(String t) {
        boolean instalments = t.matches(".*\\b(?:parcelas?|parcelar|parcelado|parcelada|prestacao|prestacoes|financi\\w*|price|\\d+ (?:vezes|x))\\b.*");
        boolean interest = t.matches(".*\\b(?:juros?|montante|rende\\w*|rendimento|aplic\\w*|invest\\w*|emprest\\w*|divida|compost[oa]s?)\\b.*");
        if (!instalments && !interest) return null;
        Matcher r = RATE.matcher(t);
        List<BigDecimal> all = numbers(t);
        if (!r.find()) {
            Matcher k = Pattern.compile("\\b(\\d+) (?:vezes|parcelas|prestacoes|x)\\b").matcher(t);
            if (all.size() != 2 || !t.contains("sem juros") || !k.find()) return null;
            BigDecimal n = bd(k.group(1)), total = all.get(0).compareTo(n) == 0 ? all.get(1) : all.get(0);
            if (n.signum() == 0) return null;
            BigDecimal v = total.divide(n, MC);
            return new Answer("parcelas", "Cada parcela fica em " + money(v) + ".\nPasso a passo: " + money(total) + " ÷ " + fmt(n) + ", sem juros.", v);
        }
        BigDecimal i = bd(r.group(1)).divide(HUNDRED, MC);
        String per = r.group(2), rest = t.substring(0, r.start()) + " " + t.substring(r.end());
        Matcher n = instalments ? Pattern.compile("\\b(\\d+) (vezes|parcelas|prestacoes|x|meses|mes|anos?)\\b").matcher(rest) : PERIOD.matcher(rest);
        if (all.size() != 3 || !n.find() || i.signum() <= 0) return null;
        List<BigDecimal> others = numbers(rest.substring(0, n.start()) + " " + rest.substring(n.end()));
        if (others.size() != 1) return null;
        BigDecimal c = others.get(0);
        int count = Integer.parseInt(n.group(1));
        if (count < 1 || count > 1200) return null;
        String unit = n.group(2).startsWith("mes") ? "mes" : n.group(2).startsWith("ano") ? "ano" : n.group(2).startsWith("dia") ? "dia" : "mes";
        if (instalments) {
            if (!per.equals("mes")) return null;
            if (unit.equals("ano")) count *= 12;
            BigDecimal f = BigDecimal.ONE.add(i).pow(count, MC);
            BigDecimal pay = c.multiply(i, MC).multiply(f, MC).divide(f.subtract(BigDecimal.ONE), MC), balance = c;
            for (int k = 0; k < count; k++) balance = balance.multiply(BigDecimal.ONE.add(i), MC).subtract(pay, MC);   // the real schedule, month by month
            if (balance.abs().compareTo(new BigDecimal("0.01")) > 0) return null;
            return new Answer("parcelas", "Cada parcela fica em " + money(pay) + ", pela tabela Price.\nPasso a passo: em " + count + " meses você paga " + money(pay.multiply(BigDecimal.valueOf(count))) + ", sendo " + money(pay.multiply(BigDecimal.valueOf(count)).subtract(c))
                + " de juros.\nConferindo: pagando mês a mês, o saldo chega a zero na última parcela. Tarifas e seguros do contrato ficam de fora.", pay);
        }
        boolean simple = t.contains("simples");
        BigDecimal periods = BigDecimal.valueOf(count);
        if (!unit.equals(per)) {
            if (per.equals("dia") || unit.equals("dia")) return null;
            periods = per.equals("mes") ? periods.multiply(BigDecimal.valueOf(12)) : periods.divide(BigDecimal.valueOf(12), MC);
        }
        BigDecimal total;
        String how;
        if (simple) {
            total = c.multiply(BigDecimal.ONE.add(i.multiply(periods, MC)), MC);
            how = money(c) + " × " + fmt(i.multiply(HUNDRED)) + "% × " + fmt(periods);
        } else {
            boolean whole = periods.stripTrailingZeros().scale() <= 0;
            BigDecimal f = whole ? BigDecimal.ONE.add(i).pow(periods.intValueExact(), MC) : new BigDecimal(Math.pow(1 + i.doubleValue(), periods.doubleValue()), MC);
            total = c.multiply(f, MC);
            how = money(c) + " × " + MathEngine.format(BigDecimal.ONE.add(i)) + " elevado a " + fmt(periods) + " = " + money(total) + ".\nConferindo: o fator é " + f.setScale(6, RoundingMode.HALF_EVEN).toPlainString().replace('.', ',') + ", e " + money(total) + " ÷ esse fator volta a " + money(total.divide(f, MC));
        }
        BigDecimal gain = total.subtract(c);
        return new Answer("juros", "Total de " + money(total) + ", sendo " + money(gain) + " de juros " + (simple ? "simples" : "compostos") + ".\nPasso a passo: " + how + "."
            + (simple || t.contains("composto") ? "" : " Usei juros compostos, que é o comum."), total);
    }

    // ------------------------------------------------------------------------------------------ rule of three

    private static final String LINK = "(?:para cada|a cada|correspondem? a|equivalem? a|andam?|andou|rodam?|rodou|cobrem?|imprimem?|cabem?|custam?|custaram|custou|pesam?|gastam?|fazem|faz|rendem?|produzem?|percorrem?|valem?|sao|dao|da|bebem?|comem?|precisam? de|usam?|levam?|constroem?|pintam?|terminam?|enchem?|por|para|e)";

    static Answer proportion(String t) {
        List<BigDecimal> all = numbers(t);
        Matcher m;
        if (all.size() == 3 && (m = Pattern.compile(".*?" + NUM + " esta (?:para|pra) " + NUM + " (?:assim como|como|igual a|=) " + NUM + " esta (?:para|pra) (?:x|quanto|que|qual).*").matcher(t)).matches()) return cross(bd(m.group(1)), bd(m.group(2)), bd(m.group(3)), "", false);
        String s = (" " + t + " ").replaceAll(" (?:por hora)(?= )", "/h").replaceAll("[,.] ", " ");
        Matcher head = Pattern.compile("(?:^|.*? )" + NUM + " ([a-z/]+)((?: [a-z]+){0,5}?) " + LINK + "((?: [a-z]+){0,4}?) " + NUM + "(?: ([a-z/]+))?(.*)$").matcher(s.trim());
        if (!head.matches()) return null;
        // "O tanque tem 50 litros e o carro faz 12 km com 1 litro": after "e" a new clause starts, so the first
        // quantity is not the subject of the link and this is not a rule of three of those two numbers (T65).
        if (s.trim().substring(head.end(1), head.start(5)).matches(" [a-z/]+ e (?:o|a|os|as|ele|ela|eles|elas|eu|voce|nos) .*")) return null;
        BigDecimal a = bd(head.group(1)), b = bd(head.group(5));
        String ua = one(head.group(2)), ub = head.group(6) == null ? "" : one(head.group(6)), tail = " " + head.group(7).trim() + " ";
        if (ub.matches("quant[oa]s?")) { tail = " " + head.group(6) + tail; ub = ""; }   // "custam 2,40, quanto custam 10"
        tail = tail.replaceAll(" uma? (?=" + Pattern.quote(ua) + ")", " 1 ");
        if (!tail.matches(".* (?:quanto|quantos|quantas) .*") || a.signum() == 0 || b.signum() == 0) return null;
        List<BigDecimal> third = numbers(tail);
        if (third.size() != 1 || numbers(s).size() > 3) return null;
        Matcher cm = Pattern.compile("\\d(?: (?:desses|dessas|destes|destas))? ([a-z/]+)").matcher(tail);
        String uc = cm.find() ? one(cm.group(1)) : "";
        if (ua.matches("hoje|ontem|amanha|agora|ja|e|de|do|da|que") || ub.matches("hoje|ontem|amanha|agora|ja|e|de|do|da|que") || has3(tail)) return null;   // no unit, no rule of three
        BigDecimal c = third.get(0);
        boolean workers = ua.matches("pedreiro|trabalhador|operario|maquina|torneira|pintor|impressora|funcionario|homen|homem|costureira|km/h|pessoa|caminhao|caminhoe|agricultor") && ub.matches("dia|hora|minuto|mes|semana");
        if (workers && !uc.isEmpty() && uc.equals(ua)) return cross(a, b, c, ub, true);
        if (workers) return null;
        if (!uc.isEmpty() && uc.equals(ua)) return cross(a, b, c, ub, false);
        if (!uc.isEmpty() && uc.equals(ub)) return cross(b, a, c, ua, false);
        if (uc.isEmpty() && ub.matches("reai|real|") && tail.matches(".* (?:quanto|quantos) (?:custam?|sai|saem|fica|ficam|da|dao|e|sao)(?: [a-z]+)? \\d+(?:\\.\\d+)? ")) return cross(a, b, c, ub, false);   // "3 pães custam 2,40, quanto custam 10"
        return null;
    }

    /** "ganhei 260 e gastei 48 e 22, sobrou quanto" is a subtraction. */
    private static boolean has3(String tail) { return tail.matches(".* (?:sobr(?:a|ou|am|aram)|rest(?:a|ou|am)|falt(?:a|ou|am)|troco) .*"); }

    private static String one(String w) { return w.length() > 3 && w.endsWith("s") ? w.replaceAll("(?<=[rzl])es$|s$", "") : w; }

    private static Answer cross(BigDecimal a, BigDecimal b, BigDecimal c, String unit, boolean inverse) {
        if (a.signum() == 0 || c.signum() == 0) return null;
        BigDecimal v = inverse ? a.multiply(b).divide(c, MC) : b.multiply(c).divide(a, MC);
        String u = unit.isEmpty() ? "" : unit.matches("reai|real") ? " reais" : unit.matches("km/h|kg|g|m|km|cm|l|ml") ? " " + unit : v.compareTo(BigDecimal.ONE) == 0 ? " " + accent(unit) : " " + plural(unit);
        return new Answer("regra de três", "Dá " + approx(v) + u + ".\nPasso a passo: " + (inverse ? "regra de três inversa, quando um aumenta o outro diminui: " + fmt(a) + " × " + fmt(b) + " ÷ " + fmt(c) : "regra de três: " + fmt(b) + " × " + fmt(c) + " ÷ " + fmt(a))
            + ". Conferindo: " + (inverse ? fmt(a) + " × " + fmt(b) + " = " + fmt(c) + " × " + fmt(v) : fmt(b) + " ÷ " + fmt(a) + " = " + fmt(v) + " ÷ " + fmt(c)) + ".", v);
    }
    private static String accent(String u) { return u.equals("mes") ? "mês" : u.equals("xicara") ? "xícara" : u; }
    private static String plural(String u) { return u.equals("mes") ? "meses" : u.matches(".*[rzl]") ? u : accent(u) + "s"; }

    // ------------------------------------------------------------------------------------------ comparison and statistics

    static Answer comparison(String t) {
        Matcher m = Pattern.compile(".*\\b(?:qual|quem|que|o que|quanto)\\b.*\\b(maior|menor|mais pesado|mais leve|mais longo|mais comprido|mais curto|mais)\\b(?: [a-z]+)?[ :]+" + NUM + "(?: ([a-z/0-9]+))? ou " + NUM + "(?: ([a-z/0-9]+))?$").matcher(t);
        if (!m.matches() || numbers(t).size() != 2) return null;
        BigDecimal a = bd(m.group(2)), b = bd(m.group(4)), b2 = b;
        String ua = m.group(3) == null ? "" : m.group(3), ub = m.group(5) == null ? "" : m.group(5);
        if (ua.isEmpty()) ua = ub;
        if (!ua.equals(ub)) {
            UnitConverter.Result r = UnitConverter.convert(m.group(4) + " " + ub + " em " + ua);
            if (r == null) return null;
            b2 = r.value;
        }
        boolean big = m.group(1).matches("maior|mais|mais pesado|mais longo|mais comprido");
        int c = a.compareTo(b2);
        String x = MathEngine.format(a) + (ua.isEmpty() ? "" : " " + ua), y = MathEngine.format(b) + (ub.isEmpty() ? "" : " " + ub);
        if (c == 0) return new Answer("comparação", "São iguais: " + x + " e " + y + ".", null);
        String how = ua.equals(ub) ? "a diferença é " + fmt(a.subtract(b).abs()) : y + " são " + fmt(b2) + " " + ua;
        return new Answer("comparação", "O " + m.group(1) + " é " + ((c > 0) == big ? x : y) + ".\nPasso a passo: " + how + ".", null);
    }

    static Answer statistics(String t) {
        Matcher m;
        if (t.matches(".*\\bmedia ponderada\\b.*")) {
            BigDecimal sum = BigDecimal.ZERO, w = BigDecimal.ZERO;
            int used = 0;
            for (m = Pattern.compile(NUM + " (?:com|de) peso " + NUM).matcher(t); m.find(); used += 2) { sum = sum.add(bd(m.group(1)).multiply(bd(m.group(2)))); w = w.add(bd(m.group(2))); }
            if (used < 4 || used != numbers(t).size() || w.signum() == 0) return null;
            BigDecimal v = sum.divide(w, MC);
            return new Answer("estatística", "A média ponderada é " + approx(v) + ".\nPasso a passo: soma dos valores × pesos = " + fmt(sum) + ", dividida pela soma dos pesos, " + fmt(w) + ".", v);
        }
        if ((m = Pattern.compile(".*\\bsoma (?:de todos )?(?:os |dos )?(?:numeros )?(?:inteiros |naturais )?(?:de )?(\\d{1,9}) (?:a|ate) (\\d{1,9})$").matcher(t)).matches()) {
            BigDecimal a = bd(m.group(1)), b = bd(m.group(2)), n = b.subtract(a).add(BigDecimal.ONE);
            if (n.signum() <= 0) return null;
            BigDecimal v = a.add(b).multiply(n).divide(BigDecimal.valueOf(2));
            return new Answer("estatística", "A soma é " + fmt(v) + ".\nPasso a passo: são " + fmt(n) + " números; (" + fmt(a) + " + " + fmt(b) + ") × " + fmt(n) + " ÷ 2.", v);
        }
        return null;
    }
}
