package tech.elonext.ai.util;

import java.text.Normalizer;
import java.util.*;

/** Language-neutral text helpers: folding (lowercase, no accents), tokenization and similarity. */
public final class Text {
    private Text() {}
    private static final java.util.regex.Pattern WORD_END = java.util.regex.Pattern.compile("(?<=\\p{L})[.,:]+(?=\\s|$)"), END = java.util.regex.Pattern.compile("[.,:]+$");

    /** Lowercase, accents removed, punctuation turned into spaces, spaces collapsed. "Você, Ação!" → "voce acao". */
    public static String fold(String s) {
        if (s == null) return "";
        String d = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(d.length());
        boolean space = true;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetterOrDigit(c) || c == '%' || c == '+' || c == '-' || c == '*' || c == '/' || c == '^' || c == '.' || c == ',' || c == '(' || c == ')' || c == '=' || c == ':' || c == '@' || c == '#') {
                b.append(c); space = false;
            } else if (!space) { b.append(' '); space = true; }
        }
        int n = b.length();
        while (n > 0 && b.charAt(n - 1) == ' ') n--;
        String out = b.substring(0, n);
        // Sentence punctuation at word ends is not part of the word ("hoje." → "hoje"), decimals stay ("2.5").
        if (out.indexOf('.') < 0 && out.indexOf(',') < 0 && out.indexOf(':') < 0) return out;
        return END.matcher(WORD_END.matcher(out).replaceAll("")).replaceAll("");
    }

    /** Word tokens of the folded text (letters and digits only). */
    public static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        String f = fold(s);
        for (int i = 0; i <= f.length(); i++) {
            char c = i < f.length() ? f.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c)) b.append(c);
            else if (b.length() > 0) { out.add(b.toString()); b.setLength(0); }
        }
        return out;
    }

    /** Damerau-free Levenshtein distance, bounded: returns max+1 as soon as it is exceeded. */
    public static int distance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) return max + 1;
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            int rowMin = cur[0];
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, cur[j]);
            }
            if (rowMin > max) return max + 1;
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** Rough token estimate for budgeting prompts (≈ 3.6 chars per token for Portuguese with Qwen/Gemma vocabularies). */
    public static int estimateTokens(String s) { return s == null ? 0 : (int) Math.ceil(s.length() / 3.6); }

    public static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(0, max - 1)) + "…";
    }

    public static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * Same-length folding: each char becomes its lowercase base letter ("Á" → "a"); everything else is
     * kept. Regexes run on this view and their offsets cut the original text, so values keep accents and case.
     */
    public static String foldSameLength(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String d = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
            char base = d.isEmpty() ? c : d.charAt(0);
            b.append(Character.toLowerCase(base));
        }
        return b.toString();
    }

    /** Folded key for structured lookups: words only, plural "s" dropped. */
    public static String key(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : words(s)) {
            if (b.length() > 0) b.append(' ');
            b.append(singular(w));
        }
        return b.toString();
    }

    /** Light Portuguese plural folding for keys: "cores" → "cor", "luzes" → "luz", "casas" → "casa". */
    static String singular(String w) {
        if (w.length() > 4 && w.matches(".*[rzsl]es")) return w.substring(0, w.length() - 2);
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) return w.substring(0, w.length() - 1);
        return w;
    }
}
