package tech.elonext.ai.voice;

import tech.elonext.ai.language.SaidOrders;
import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * What to do with a short sentence the recognizer may have written wrong. The recognizer is multilingual and has no
 * confidence figure, so doubt comes from the text itself: it is not something the assistant understands, and it sounds
 * like an order it does ("kontinua" → "continua"). The same sounds are taken as that order; similar ones are only asked
 * about, never run. "sim", "confirmo" and what makes a call, sends or deletes are not in the list, so a badly heard
 * sentence can never become one of them. Stateless; what the owner confirmed lives in the vocabulary (Lexicon).
 */
public final class HeardRepair {
    private HeardRepair() {}

    /** Closeness from which it is worth asking, and how much better than the second order it must be. */
    static final double ASK = 0.70, MARGIN = 0.08;
    private static final int MAX_WORDS = 6;
    private static final Set<String> FILLER = new HashSet<>(Arrays.asList("uh", "uhm", "hum", "hm", "hmm", "mm", "mmm", "mhm", "ahn", "ah", "oh", "eh", "han", "yeah", "yep", "ooh", "aah", "huh"));
    private static final Map<String, String> KEYS = new LinkedHashMap<>();
    static {
        for (Map.Entry<String, String> e : SaidOrders.forms().entrySet()) KEYS.putIfAbsent(sound(e.getKey()), e.getValue());
    }

    public static final class Guess {
        public final String order; public final boolean sure; public final double closeness;
        Guess(String order, boolean sure, double closeness) { this.order = order; this.sure = sure; this.closeness = closeness; }
    }

    /** Only a breath, a click or a hesitation: nothing was said. */
    public static boolean noise(String heard) {
        List<String> w = Text.words(heard == null ? "" : heard);
        for (String x : w) if (x.length() > 1 && !FILLER.contains(x) || x.length() == 1 && Character.isDigit(x.charAt(0))) return false;
        return true;
    }

    private static final Set<String> FOREIGN = new HashSet<>(Arrays.asList(("the you your are is this that what with can get he she we they there here have has was will would things thing five wife finally "
        + "hello please thank thanks yes and but not all my his her how why who when where et les des est une dans avec depuis pas vous nous und der das ist nicht ich ein eine il lo los las una pero muy usted gracias").split(" ")));
    private static final Set<String> SHORT_PT = new HashSet<>(Arrays.asList(("o a os as e de do da dos das que um uma no na nos nas em eu me se te ele ela eles elas por pra pro com sem mais ja la ai ali sim nao ou ao aos meu teu seu sua tua "
        + "ver ler dar ir vai vou foi ser era sou tem ta to tu voce qual quem faz fiz diz som zap voz").split(" ")));

    /**
     * A short sentence written entirely in another language ("Can you get it so?" for "Que horas são?"): the recognizer is
     * multilingual and falls into another one when the voice is weak or noisy. Any Portuguese word in it answers no.
     */
    public static boolean otherLanguage(String heard) {
        List<String> w = Text.words(heard == null ? "" : heard);
        if (w.isEmpty() || w.size() > MAX_WORDS) return false;
        boolean foreign = false;
        for (String x : w) {
            if (FOREIGN.contains(x) && !SHORT_PT.contains(x)) { foreign = true; continue; }
            if (SHORT_PT.contains(x) && x.length() > 1 || x.length() >= 4 && tech.elonext.ai.learning.RealWords.contains(x)) return false;
        }
        return foreign;
    }

    /** Without the hesitations around it: "Uh. Que dia é hoje?" → "Que dia é hoje?". */
    public static String trimmed(String heard) {
        String[] raw = heard.trim().split("\\s+");
        int a = 0, b = raw.length;
        while (a < b && filler(raw[a])) a++;
        while (b > a && filler(raw[b - 1])) b--;
        return a == b ? "" : String.join(" ", Arrays.copyOfRange(raw, a, b));
    }

    private static boolean filler(String word) { List<String> w = Text.words(word); return w.isEmpty() || w.size() == 1 && FILLER.contains(w.get(0)); }

    /** The order a sentence nobody understood sounds like, or null. */
    public static Guess guess(String heard) {
        List<String> w = Text.words(heard == null ? "" : heard);
        if (w.isEmpty() || w.size() > MAX_WORDS) return null;
        String k = sound(heard);
        if (k.length() < 4) return null;
        String same = KEYS.get(k);
        if (same != null) return new Guess(same, true, 1);
        if (w.contains("nao") || w.contains("nunca") || w.contains("sem")) return null;   // the opposite must not become the order
        String best = null; double top = 0, second = 0;
        for (Map.Entry<String, String> e : KEYS.entrySet()) {
            String f = e.getKey();
            if (f.length() < 5) continue;                     // a short word is near too many others
            int longest = Math.max(k.length(), f.length()), max = (int) Math.floor(longest * (1 - ASK) + 1e-9);
            int d = Text.distance(k, f, max);
            if (d > max) continue;
            double c = 1 - (double) d / longest;
            if (e.getValue().equals(best)) top = Math.max(top, c);
            else if (c > top) { second = top; top = c; best = e.getValue(); }
            else second = Math.max(second, c);
        }
        return best == null || top - second < MARGIN ? null : new Guess(best, false, top);
    }

    /** Whether two tries could be the same everyday order, the second one understood. */
    public static boolean alike(String missed, String order) {
        if (!SaidOrders.forms().containsValue(order)) return false;
        String a = sound(missed), b = sound(order);
        int longest = Math.max(a.length(), b.length()), max = longest / 2;
        return a.length() >= 3 && Text.distance(a, b, max) <= max;
    }

    /** How much two readings of the same audio sound alike, 0 to 1. */
    public static double closeness(String a, String b) {
        String x = sound(a), y = sound(b);
        int longest = Math.max(x.length(), y.length());
        return longest == 0 ? 0 : 1 - (double) Text.distance(x, y, longest) / longest;
    }

    static String sound(String s) { return WakeWord.key(String.join("", Text.words(s))); }
}
