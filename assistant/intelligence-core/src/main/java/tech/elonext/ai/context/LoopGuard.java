package tech.elonext.ai.context;

import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Stops degenerate repetition while a small local model is still generating (§23: no repetitive answers, which are
 * worst when spoken). A loop is the same sentence for the third time, or the text ending in the same span three times
 * in a row. The caller cancels the generation and keeps {@link #trim(String)}: each sentence once, no dangling repeat.
 * Ordinary lists and short repeated words ("sim, sim") are not loops: sentences under 12 characters never count.
 */
public final class LoopGuard {
    static final int MIN_SENTENCE = 12, TIMES = 3, MIN_SPAN = 12, MAX_SPAN = 120, WINDOW = 3 * MAX_SPAN;
    private final Map<String, Integer> seen = new HashMap<>();
    private int scanned;
    private boolean looping;

    public boolean looping() { return looping; }

    /** Feeds the whole text so far; returns true once a loop is found (and stays true). */
    public boolean feed(CharSequence text) {
        if (looping) return true;
        String s = text.toString();
        int end;
        while ((end = nextEnd(s, scanned)) >= 0) {
            String sentence = key(s.substring(scanned, end + 1));
            scanned = end + 1;
            if (sentence.length() >= MIN_SENTENCE && seen.merge(sentence, 1, Integer::sum) >= TIMES) return looping = true;
        }
        return looping = tailRepeats(s);
    }

    /** True when the text ends with the same span (12–120 characters) three times in a row. */
    static boolean tailRepeats(String s) {
        int n = s.length();
        for (int span = MIN_SPAN; span <= MAX_SPAN && span * TIMES <= n; span++) {
            String last = s.substring(n - span);
            if (last.trim().length() < MIN_SPAN) continue;
            boolean all = true;
            for (int k = 2; k <= TIMES && all; k++) all = s.regionMatches(n - k * span, last, 0, span);
            if (all) return true;
        }
        return false;
    }

    /** Keeps each sentence once and drops a trailing repeated fragment. */
    public static String trim(String text) {
        StringBuilder out = new StringBuilder();
        Set<String> kept = new HashSet<>();
        int start = 0, end;
        while ((end = nextEnd(text, start)) >= 0) {
            String raw = text.substring(start, end + 1), k = key(raw);
            if (k.length() < MIN_SENTENCE || kept.add(k)) out.append(raw);
            start = end + 1;
        }
        String rest = text.substring(start);
        if (!rest.trim().isEmpty() && !tailRepeats(rest)) {
            boolean echo = false;
            for (String k : kept) echo |= !key(rest).isEmpty() && k.startsWith(key(rest));
            if (!echo) out.append(rest);
        }
        return out.toString().trim();
    }

    private static int nextEnd(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' || ((c == '.' || c == '!' || c == '?') && (i + 1 == s.length() || Character.isWhitespace(s.charAt(i + 1))))) return i;
        }
        return -1;
    }

    private static String key(String sentence) { return Text.fold(sentence).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim(); }
}
