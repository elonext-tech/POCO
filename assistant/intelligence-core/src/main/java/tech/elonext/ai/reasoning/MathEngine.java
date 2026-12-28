package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.math.*;
import java.util.*;

/**
 * Exact arithmetic (MASTER §12: deterministic tools are more reliable than the model). Parses
 * Portuguese phrasing ("quanto é 15 por cento de 300", "raiz quadrada de 2", "2 elevado a 10")
 * and symbolic expressions with correct precedence, using BigDecimal with 34 significant digits.
 */
public final class MathEngine {
    private static final MathContext MC = MathContext.DECIMAL128;

    public static final class Result {
        public final BigDecimal value; public final String expression;
        Result(BigDecimal v, String e) { value = v; expression = e; }
        public String formatted() { return format(value); }
    }

    /** Turns a normalized Portuguese question into a symbolic expression, or null if it has no arithmetic. */
    public static String toExpression(String normalized) {
        // "por cento" first: Entities.digits would read "cento" as 100.
        String t = " " + Entities.digits(normalized.replaceAll("\\bpor ?cento\\b", "%")) + " ";
        t = Entities.plainNumbers(t.replaceAll("(\\d+) virgula (\\d+)", "$1,$2"));   // "1.500,75" → 1500.75
        t = t.replaceAll(" uma? (?=(?:mais|menos|vezes|dividido|divido|sobre) )", " 1 ").replaceAll("(?<= (?:mais|menos|vezes|por)) uma? (?=$|mais|menos|vezes|dividido)", " 1 ");
        t = t.replaceAll("^ (?:(?:me|diz|diga|fala|sabe|dizer|voce|pode|quero|saber|por favor|qual|e|o|a) )+(?=(?:quanto|raiz|dobro|triplo|metade|quadrado|cubo|fatorial|resultado) )", " ")
            .replaceAll(" (?:da|e|fica|sao) quanto(?: (?:para mim|por favor))? $", " ").replaceAll(" (?:para mim|por favor) $", " ");
        t = t.replaceAll("^ (?:me )?divid[ae]r? (\\d\\S*) (?:por|para|entre) (\\d\\S*) $", " $1 / $2 ").replaceAll("^ (?:me )?multipli(?:ca|que|car) (\\d\\S*) (?:por|com|e) (\\d\\S*) $", " $1 * $2 ")
            .replaceAll("^ (?:me )?som[ae]r? (\\d\\S*) (?:com|mais|e) (\\d\\S*) $", " $1 + $2 ").replaceAll("^ (?:subtrai|subtraia|subtrair|tira|tire) (\\d\\S*) de (\\d\\S*) $", " $2 - $1 ");
        t = t.replaceAll(" (?:ola |oi |ei )?(quanto e|quanto da|quanto sao|quanto que e|calcule|calcular|calcula|resolva|resultado de|qual o resultado de|qual e|me diz|diga) ", " ");
        t = t.replaceAll(" (\\d+(?:\\.\\d+)?) ?% de ", " $1 % ");
        t = t.replaceAll(" (?:o )?dobro de ", " 2 * ").replaceAll(" (?:o )?triplo de ", " 3 * ").replaceAll(" (?:a )?metade de (\\d+(?:\\.\\d+)?) ", " $1 / 2 ");
        t = t.replaceAll(" raiz quadrada de ", " sqrt ").replaceAll(" (?:a )?raiz (?:quadrada )?d[eo] ", " sqrt ").replaceAll(" raiz cubica de ", " cbrt ");
        t = t.replaceAll(" (?:o )?quadrado de (\\d+(?:\\.\\d+)?) ", " $1 ^ 2 ").replaceAll(" (?:o )?cubo de (\\d+(?:\\.\\d+)?) ", " $1 ^ 3 ").replaceAll(" (?:a )?raiz (quarta|quinta) de (\\d+) ", " $2 ^ $1 ").replace("^ quarta", "^ (1/4)").replace("^ quinta", "^ (1/5)");
        t = t.replaceAll(" elevado ao quadrado ", " ^ 2 ").replaceAll(" ao quadrado ", " ^ 2 ").replaceAll(" ao cubo ", " ^ 3 ");
        t = t.replaceAll(" elevado a(?: potencia)? ", " ^ ").replaceAll(" elevado ", " ^ ");
        t = t.replaceAll(" (mais|somado a|somado com) ", " + ").replaceAll(" (menos|subtraido de) ", " - ");
        t = t.replaceAll(" (vezes|multiplicado por|x) ", " * ").replaceAll(" (dividido por|divido por|sobre) ", " / ");
        t = t.replaceAll(" fatorial de (\\d+) ", " fact $1 ").replaceAll(" (\\d+) fatorial ", " fact $1 ");
        t = t.replaceAll("[?=]", " ").trim();
        if (!t.matches(".*\\d.*") || !t.matches("[0-9.+\\-*/^%() sqrtcbfa]+")) return null;
        if (!t.matches(".*([+\\-*/^%]|sqrt|cbrt|fact).*")) return null;
        return t.replaceAll("\\s+", " ");
    }

    public static Result evaluate(String expression) {
        Parser p = new Parser(expression.replace("**", "^"));   // models often write powers as in Python
        BigDecimal v = p.expr();
        p.skip();
        if (p.i != p.s.length()) throw new ArithmeticException("expressão inválida perto de '" + p.s.substring(p.i) + "'");
        return new Result(v, expression);
    }

    /** Evaluates a Portuguese question; null when it contains no arithmetic. */
    public static Result solve(String normalized) {
        String e = toExpression(normalized);
        return e == null ? null : evaluate(e);
    }

    public static String format(BigDecimal v) {
        BigDecimal r = v.round(new MathContext(12, RoundingMode.HALF_EVEN)).stripTrailingZeros();
        if (r.scale() < 0) r = r.setScale(0);
        String s = r.toPlainString();
        if (s.contains(".")) {
            String[] parts = s.split("\\.");
            return group(parts[0]) + "," + parts[1];
        }
        return group(s);
    }

    private static String group(String integer) {
        boolean neg = integer.startsWith("-");
        String d = neg ? integer.substring(1) : integer;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d.length(); i++) {
            if (i > 0 && (d.length() - i) % 3 == 0) b.append('.');
            b.append(d.charAt(i));
        }
        return (neg ? "-" : "") + b;
    }

    private static final class Parser {
        final String s; int i;
        Parser(String s) { this.s = s; }
        void skip() { while (i < s.length() && s.charAt(i) == ' ') i++; }
        boolean eat(String tok) { skip(); if (s.startsWith(tok, i)) { i += tok.length(); return true; } return false; }

        BigDecimal expr() {
            BigDecimal v = term();
            while (true) {
                if (eat("+")) v = v.add(term(), MC);
                else if (eat("-")) v = v.subtract(term(), MC);
                else return v;
            }
        }
        BigDecimal term() {
            BigDecimal v = factor();
            while (true) {
                if (eat("*")) v = v.multiply(factor(), MC);
                else if (eat("/")) {
                    BigDecimal d = factor();
                    if (d.signum() == 0) throw new ArithmeticException("divisão por zero");
                    v = v.divide(d, MC);
                } else if (eat("%")) v = v.multiply(factor(), MC).divide(BigDecimal.valueOf(100), MC);  // "a % b" = a percent of b
                else return v;
            }
        }
        BigDecimal factor() {
            BigDecimal base = unary();
            if (eat("^")) {
                BigDecimal e = factor();  // right associative
                if (e.stripTrailingZeros().scale() <= 0 && e.abs().compareTo(BigDecimal.valueOf(10000)) <= 0) {
                    int n = e.intValueExact();
                    return n >= 0 ? base.pow(n, MC) : BigDecimal.ONE.divide(base.pow(-n, MC), MC);
                }
                double d = Math.pow(base.doubleValue(), e.doubleValue());
                if (Double.isNaN(d) || Double.isInfinite(d)) throw new ArithmeticException("potência fora do domínio");
                return new BigDecimal(d, MC);
            }
            return base;
        }
        BigDecimal unary() {
            if (eat("-")) return unary().negate();
            if (eat("+")) return unary();
            if (eat("sqrt")) {
                BigDecimal x = unary();
                if (x.signum() < 0) throw new ArithmeticException("raiz de número negativo");
                return sqrt(x);
            }
            if (eat("cbrt")) return new BigDecimal(Math.cbrt(unary().doubleValue()), MC);
            if (eat("fact")) {
                BigDecimal x = unary();
                if (x.signum() < 0 || x.stripTrailingZeros().scale() > 0 || x.compareTo(BigDecimal.valueOf(1000)) > 0) throw new ArithmeticException("fatorial só de inteiros de 0 a 1000");
                BigDecimal r = BigDecimal.ONE;
                for (int k = 2; k <= x.intValue(); k++) r = r.multiply(BigDecimal.valueOf(k));
                return r;
            }
            if (eat("(")) {
                BigDecimal v = expr();
                if (!eat(")")) throw new ArithmeticException("parêntese não fechado");
                return v;
            }
            skip();
            int start = i;
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            if (start == i) throw new ArithmeticException("número esperado");
            return new BigDecimal(s.substring(start, i));
        }
    }

    /** Newton's method in BigDecimal (BigDecimal.sqrt is Java 9+, absent on Android 8). */
    static BigDecimal sqrt(BigDecimal x) {
        if (x.signum() == 0) return BigDecimal.ZERO;
        BigDecimal g = new BigDecimal(Math.sqrt(x.doubleValue()), MC);
        if (g.signum() == 0) g = BigDecimal.ONE;
        BigDecimal two = BigDecimal.valueOf(2);
        for (int i = 0; i < 60; i++) {
            BigDecimal n = g.add(x.divide(g, MC), MC).divide(two, MC);
            if (n.compareTo(g) == 0) break;
            g = n;
        }
        return g;
    }
}
