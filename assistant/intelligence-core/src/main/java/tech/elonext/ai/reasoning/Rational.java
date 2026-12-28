package tech.elonext.ai.reasoning;

import java.math.*;

/** Exact fraction of integers, always reduced with a positive denominator. Sizes are bounded, so a request cannot grow without limit. */
public final class Rational implements Comparable<Rational> {
    public static final Rational ZERO = of(0), ONE = of(1);
    private static final int MAX_BITS = 4096;
    public final BigInteger num, den;

    public Rational(BigInteger n, BigInteger d) {
        if (d.signum() == 0) throw new ArithmeticException("divisão por zero");
        BigInteger g = n.gcd(d);
        if (g.signum() == 0) g = BigInteger.ONE;
        if (d.signum() < 0) g = g.negate();
        num = n.divide(g); den = d.divide(g);
        if (num.bitLength() > MAX_BITS || den.bitLength() > MAX_BITS) throw new ArithmeticException("número grande demais");
    }

    public static Rational of(long n) { return new Rational(BigInteger.valueOf(n), BigInteger.ONE); }
    public static Rational of(BigDecimal v) {
        return v.scale() <= 0 ? new Rational(v.toBigIntegerExact(), BigInteger.ONE) : new Rational(v.unscaledValue(), BigInteger.TEN.pow(v.scale()));
    }
    public static Rational of(String decimal) { return of(new BigDecimal(decimal)); }

    public Rational add(Rational o) { return new Rational(num.multiply(o.den).add(o.num.multiply(den)), den.multiply(o.den)); }
    public Rational subtract(Rational o) { return add(o.negate()); }
    public Rational multiply(Rational o) { return new Rational(num.multiply(o.num), den.multiply(o.den)); }
    public Rational divide(Rational o) { return new Rational(num.multiply(o.den), den.multiply(o.num)); }
    public Rational negate() { return new Rational(num.negate(), den); }
    public Rational pow(int n) {
        if (Math.abs(n) > 100) throw new ArithmeticException("expoente grande demais");
        return n >= 0 ? new Rational(num.pow(n), den.pow(n)) : ONE.divide(pow(-n));
    }
    public int signum() { return num.signum(); }
    public boolean isInteger() { return den.equals(BigInteger.ONE); }
    @Override public int compareTo(Rational o) { return num.multiply(o.den).compareTo(o.num.multiply(den)); }
    @Override public boolean equals(Object o) { return o instanceof Rational && compareTo((Rational) o) == 0; }
    @Override public int hashCode() { return num.hashCode() * 31 + den.hashCode(); }
    public BigDecimal decimal() { return new BigDecimal(num).divide(new BigDecimal(den), MathContext.DECIMAL128); }

    /** The exact square root, or null when it is not a fraction. */
    public Rational sqrt() {
        BigInteger a = root(num), b = root(den);
        return a == null || b == null ? null : new Rational(a, b);
    }
    private static BigInteger root(BigInteger v) {
        if (v.signum() < 0) return null;
        if (v.signum() == 0) return v;
        BigInteger g = BigInteger.ONE.shiftLeft(v.bitLength() / 2 + 1);
        for (int i = 0; i < 2 * MAX_BITS; i++) {
            BigInteger n = g.add(v.divide(g)).shiftRight(1);
            if (n.compareTo(g) >= 0) break;
            g = n;
        }
        return g.multiply(g).equals(v) ? g : null;
    }

    /** "11/12", "3", "-1/2". */
    @Override public String toString() { return isInteger() ? MathEngine.format(new BigDecimal(num)) : num + "/" + den; }

    /** The value as people read it: whole or short decimals as they are, anything else as a fraction. */
    public String shown() {
        BigDecimal d = decimal().stripTrailingZeros();
        return isInteger() || d.scale() <= 4 ? MathEngine.format(d) : toString();
    }

    /** Evaluates + - * / ^ and parentheses over integers and decimals without rounding. */
    public static Rational evaluate(String expression) {
        Parser p = new Parser(expression);
        Rational v = p.sum();
        if (p.i != p.s.length()) throw new ArithmeticException("expressão inválida");
        return v;
    }

    private static final class Parser {
        final String s; int i, depth;
        Parser(String e) { s = e.replace(" ", ""); if (s.length() > 400) throw new ArithmeticException("expressão longa demais"); }
        boolean eat(char c) { if (i < s.length() && s.charAt(i) == c) { i++; return true; } return false; }
        Rational sum() {
            if (++depth > 40) throw new ArithmeticException("expressão profunda demais");
            Rational v = product();
            while (true) {
                if (eat('+')) v = v.add(product());
                else if (eat('-')) v = v.subtract(product());
                else { depth--; return v; }
            }
        }
        Rational product() {
            Rational v = power();
            while (true) {
                if (eat('*')) v = v.multiply(power());
                else if (eat('/')) v = v.divide(power());
                else return v;
            }
        }
        Rational power() {
            if (eat('-')) return power().negate();
            Rational b = atom();
            if (!eat('^')) return b;
            Rational e = atom();
            if (!e.isInteger() || e.num.bitLength() > 16) throw new ArithmeticException("expoente não suportado");
            return b.pow(e.num.intValue());
        }
        Rational atom() {
            if (eat('(')) {
                Rational v = sum();
                if (!eat(')')) throw new ArithmeticException("parêntese não fechado");
                return v;
            }
            int a = i;
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            if (a == i) throw new ArithmeticException("número esperado");
            return of(s.substring(a, i));
        }
    }
}
