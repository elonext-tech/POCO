package tech.elonext.ai.reasoning;

import tech.elonext.ai.reasoning.MathSolver.Answer;
import java.math.*;
import java.util.regex.*;

/**
 * Counting and chance (module 12): coins, dice, one draw from a group, combinations and orderings, always as an exact
 * fraction first. A sentence with a detail these rules do not know gets no answer.
 */
final class Chances {
    private Chances() {}

    private static final String ASK = "^(?:e )?(?:me (?:diz|fala) )?(?:(?:qual|quais|quanto)(?: e| sao| as?| a)*(?: a| as)? |calcul[ae] a |a )?(?:chances?|probabilidades?) (?:de |que eu tenho de |de eu )?(?:sair |cair |tirar |dar |obter |ter )?(?:um |uma |o |a )?";
    private static final String TIMES = "(?: (?:em )?(\\d{1,2}|uma|duas|tres|quatro|cinco|seis|sete|oito|nove|dez)(?: vezes)?(?: (?:seguidas?|consecutivas?|seguido))?)?";
    private static final Pattern COIN = Pattern.compile(ASK + "(?:(?:so |todas? )?(cara|coroa)s?)(?: (?:na|numa|em uma|no) (?:moeda|cara ou coroa))?" + TIMES + "(?: (?:na|numa|em uma) moeda)?$");
    private static final Pattern DIE = Pattern.compile(ASK + "(numero par|par|numero impar|impar|(?:numero )?(?:maior|menor) que \\d|[1-6])(?: (?:no|num|em um|jogando um|com um) dado)?" + TIMES + "(?: (?:no|num|em um|jogando um) dado)?$");
    private static final Pattern DRAW = Pattern.compile(ASK + "(?:bola |bolinha |ficha |carta )?([a-z]+?)s?,? (?:de|em|numa|num|se|tendo) (?:uma |um )?(?:caixa |saco |urna |sacola )?(?:(?:com|tem|tendo) )?((?:\\d+ (?:bolas? |bolinhas? |fichas? )?[a-z]+(?:,| e|,? mais)? ?){2,5})$");
    private static final Pattern CHOOSE = Pattern.compile("^(?:de )?(?:quantas|quais as) (?:combinacoes|formas|maneiras|grupos|duplas|jeitos)(?: diferentes)?(?: (?:possiveis|existem|ha|tem|da para fazer|posso))*(?: (?:de|com|para))?(?: (?:escolher|formar|montar|sortear))?(?: grupos? de| equipes? de)? (\\d{1,3})(?: [a-z]+)? (?:em|entre|de|dentre|com)(?: um grupo de| total de)? (\\d{1,3})(?: [a-z]+)?$");
    private static final Pattern ORDER = Pattern.compile("^(?:de )?quantas (?:formas|maneiras|ordens|filas|jeitos)(?: diferentes)? (?:posso |da para |podemos |consigo |e possivel )?(?:organizar|arrumar|ordenar|enfileirar|colocar em fila|colocar em ordem|por em ordem) (\\d{1,2})(?: [a-z]+)?(?: (?:em|na|numa|em uma) (?:fila|ordem|linha|prateleira|estante))?$");

    static Answer solve(String norm) {
        String t = norm.replaceAll("[?!.]+$", "").trim();
        Matcher m;
        if ((m = COIN.matcher(t)).matches() && t.matches(".*\\b(?:moeda|vezes|seguid\\w+|cara|coroa)\\b.*")) return repeated(1, 2, times(m.group(2)), m.group(1) + " na moeda");
        if ((m = DIE.matcher(t)).matches() && t.contains("dado")) {
            String w = m.group(1);
            int good = w.contains("impar") || w.contains("par") ? 3 : 1;
            if (w.contains("maior")) good = 6 - (w.charAt(w.length() - 1) - '0');
            else if (w.contains("menor")) good = w.charAt(w.length() - 1) - '0' - 1;
            return good < 1 || good > 5 ? null : repeated(good, 6, times(m.group(2)), w.replace("impar", "ímpar").replace("numero", "número") + " no dado");
        }
        if ((m = DRAW.matcher(t)).matches()) {
            String want = stem(m.group(1));
            long good = 0, all = 0;
            for (Matcher g = Pattern.compile("(\\d+) (?:bolas? |bolinhas? |fichas? )?([a-z]+)").matcher(m.group(2)); g.find(); ) {
                long n = Long.parseLong(g.group(1));
                all += n;
                if (stem(g.group(2)).equals(want)) good += n;
            }
            return good == 0 || all > 1_000_000 ? null : fraction(BigInteger.valueOf(good), BigInteger.valueOf(all), good + " em " + all);
        }
        if ((m = CHOOSE.matcher(t)).matches()) {
            int k = Integer.parseInt(m.group(1)), n = Integer.parseInt(m.group(2));
            if (k > n || n > 200) return null;
            BigInteger c = BigInteger.ONE;
            for (int i = 1; i <= k; i++) c = c.multiply(BigInteger.valueOf(n - k + i)).divide(BigInteger.valueOf(i));
            return new Answer("combinação", "São " + show(c) + " combinações de " + k + " em " + n + ", sem contar a ordem.", new BigDecimal(c));
        }
        if ((m = ORDER.matcher(t)).matches()) {
            int n = Integer.parseInt(m.group(1));
            if (n < 2 || n > 20) return null;
            BigInteger f = BigInteger.ONE;
            StringBuilder how = new StringBuilder();
            for (int i = n; i >= 1; i--) { f = f.multiply(BigInteger.valueOf(i)); if (n <= 8) how.append(how.length() == 0 ? "" : " × ").append(i); }
            return new Answer("permutação", "São " + show(f) + " ordens diferentes" + (how.length() == 0 ? " (fatorial de " + n + ")" : ": " + how) + ".", new BigDecimal(f));
        }
        return null;
    }

    private static int times(String s) {
        if (s == null) return 1;
        int i = java.util.Arrays.asList("", "uma", "duas", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez").indexOf(s);
        return i > 0 ? i : Integer.parseInt(s);
    }

    private static Answer repeated(int good, int all, int times, String what) {
        if (times < 1 || times > 30) return null;
        return fraction(BigInteger.valueOf(good).pow(times), BigInteger.valueOf(all).pow(times), times == 1 ? good + (good == 1 ? " caso" : " casos") + " em " + all : good + "/" + all + " multiplicado por si " + times + " vezes, uma para cada jogada");
    }

    private static Answer fraction(BigInteger a, BigInteger b, String how) {
        BigInteger g = a.gcd(b);
        a = a.divide(g); b = b.divide(g);
        BigDecimal p = new BigDecimal(a).divide(new BigDecimal(b), 12, RoundingMode.HALF_EVEN), pc = p.movePointRight(2);
        int scale = pc.compareTo(BigDecimal.ONE) >= 0 ? 2 : Math.max(2, pc.precision() == 0 ? 2 : pc.scale() - pc.precision() + 2);
        BigDecimal shown = pc.setScale(Math.min(10, scale), RoundingMode.HALF_UP).stripTrailingZeros();
        return new Answer("probabilidade", "A chance é " + show(a) + "/" + show(b) + ", " + (shown.compareTo(pc) == 0 ? "" : "cerca de ") + shown.toPlainString().replace('.', ',') + "%. A conta: " + how + ".", p);
    }

    private static String show(BigInteger v) { return MathEngine.format(new BigDecimal(v)); }
    private static String stem(String w) { return w.replaceAll("([aeou])is$", "$1l").replaceAll("(?:as|os|a|o|es|s|e)$", ""); }
}
