package tech.elonext.ai.voice;

import tech.elonext.ai.util.Text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Wake word confirmed on the recognizer's own transcript of a short segment (second stage of a two-stage
 * detector: the first is the voice detector, which keeps recognition off while there is no speech).
 * Recognizers spell a made-up name in many ways ("Elonext", "Elo next", "Elon Next", "ilonex"), so the
 * match runs on a pt-BR phonetic key of one to three joined words and tolerates a bounded edit distance.
 * Returns the command spoken after the name, if any, so "Elonext, que horas são" is one turn. Several names may be
 * accepted; the shorter the name, the less it tolerates, and "IT" has its own rule ({@link ShortIt}).
 */
public final class WakeWord {
    public static final class Match {
        public final boolean found;
        public final String command;   // text after the wake word (original words), may be empty
        public final double score;     // 1 = exact phonetic match
        Match(boolean found, String command, double score) { this.found = found; this.command = command; this.score = score; }
        @Override public String toString() { return found ? "wake(" + String.format(Locale.ROOT, "%.2f", score) + "):" + command : "no-wake"; }
    }

    /** The names the assistant answers to unless the owner chose others. */
    public static final String DEFAULT_NAMES = "Elonext, IT, Jarvis, Javis";

    /** One accepted name with the tolerance its length allows. */
    private static final class Name {
        final String key; final int maxDistance;
        /** A short name must be one spoken word near the start: "já vi" is not "Javis". */
        final boolean oneWord, afterGreetingOnly;
        /** How many words the owner wrote it with: "Seu Zé" is short and still two. */
        final int words;
        /** One or two sounds ("Zé" sounds like "se" in the key): only the name as it is written. Null for the others. */
        final String exact;
        Name(String name, String key, double rel) {
            this.key = key;
            List<String> w = Text.words(name);
            words = w.size();
            exact = key.length() <= 2 ? String.join("", w) : null;
            oneWord = key.length() < 6;
            maxDistance = oneWord ? (key.length() == 5 ? 1 : 0) : (int) Math.floor(key.length() * rel);
            afterGreetingOnly = key.length() < 7;
        }
    }

    private static final String ELONEXT = key("Elonext");
    private static final java.util.regex.Pattern EU_NESTE = java.util.regex.Pattern.compile(
        "^\\W*(?:(?:ei|oi|olá|ola|hey)\\W+)?(?:(?:eunest[ei]?|pelo honeste?)\\b|eu (?:nest[ei]?|honest[eo])(?=\\s*,))", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    private final List<Name> names = new ArrayList<>();
    private boolean it;
    private final int maxStartWord;
    /** Words joined when looking for a name: three (recognizers split "Elo next"), or as many as the longest one has. */
    private final int joined;

    /** @param names the wake phrase and accepted variants; maxStartWord = how many leading words may precede it ("ei", "olá"). */
    public WakeWord(List<String> names, double maxRelDistance, int maxStartWord) {
        for (String n : names) {
            if (ShortIt.NAME.equals(String.join("", Text.words(n)))) { it = true; continue; }
            String k = key(n.replace(" ", ""));
            if (!k.isEmpty()) this.names.add(new Name(n, k, maxRelDistance));
        }
        if (this.names.isEmpty() && !it) throw new IllegalArgumentException("wake word: no names");
        this.maxStartWord = maxStartWord;
        int most = 3;
        for (Name n : this.names) most = Math.max(most, n.words);
        joined = most;
    }

    public static WakeWord defaults() { return new WakeWord(Collections.singletonList("Elonext"), 0.25, 2); }

    /** From the stored preference: names separated by commas (a single name, as older versions stored, still works). */
    public static WakeWord fromList(String csv) {
        try { return new WakeWord(names(csv), 0.25, 2); }
        catch (IllegalArgumentException e) { return new WakeWord(names(DEFAULT_NAMES), 0.25, 2); }   // no name with a sound to look for: the listening opens all the same
    }

    /** The names of a comma-separated list, trimmed and without repetition; the default names when there is none. */
    public static List<String> names(String csv) {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        for (String n : (csv == null ? "" : csv).split("[,;\\n]")) {
            String folded = String.join(" ", Text.words(n));
            if (!folded.isEmpty() && !out.containsKey(folded)) out.put(folded, n.trim());
        }
        return out.isEmpty() ? names(DEFAULT_NAMES) : new ArrayList<>(out.values());
    }

    /** Words from the start that {@link #find} may use (it starts at the third at the latest and joins at least three), with one to spare. */
    int lookedAt() { return 3 + joined; }

    /**
     * Whether the first words could still be the name badly written ("É honesto", "Pelo Neste"). Never enough to answer:
     * it only keeps a turn from being thrown away before the whole of it was heard.
     */
    boolean maybe(String transcript) {
        if (find(transcript).found || it && ShortIt.misspelt(transcript) >= 0) return true;
        List<String> w = Text.words(transcript == null ? "" : transcript);
        if (w.size() < 2) return true;
        for (int s = 0; s < w.size() && s <= maxStartWord; s++) {
            StringBuilder joined = new StringBuilder();
            for (int e = s; e < Math.min(w.size(), s + this.joined); e++) {
                String k = key(joined.append(w.get(e)).toString());
                for (Name n : names) {
                    int far = n.key.length() / 2;
                    if (!k.isEmpty() && Math.abs(k.length() - n.key.length()) <= far && Text.distance(k, n.key, far) <= far) return true;
                }
            }
        }
        return false;
    }

    /**
     * Also accepts what recognizers write for "IT" that is a word of its own ("Haiti", "E T"), only when everything
     * after it is a whole order for {@code order}.
     */
    Match find(String transcript, java.util.function.Predicate<String> order) {
        Match m = find(transcript);
        if (m.found || !it) return m;
        int end = ShortIt.misspelt(transcript);
        if (end < 0) return m;
        String command = tail(transcript, end + 1);
        return !command.isEmpty() && order.test(command) ? new Match(true, command, 0.8) : m;
    }

    public Match find(String transcript) {
        List<String> w = Text.words(transcript == null ? "" : transcript);
        double best = 0; int bestEnd = -1;
        for (int s = 0; s < w.size() && s <= maxStartWord; s++) {
            boolean greeted = ShortIt.greeting(w, s);
            StringBuilder joined = new StringBuilder();
            for (int e = s; e < Math.min(w.size(), s + this.joined); e++) {
                joined.append(w.get(e));
                String k = key(joined.toString());
                if (k.isEmpty()) continue;
                for (Name n : names) {
                    if (n.afterGreetingOnly && !greeted) continue;
                    if (n.exact != null && !n.exact.contentEquals(joined)) continue;
                    if (n.oneWord ? e - s != n.words - 1 || !consonants(k).equals(consonants(n.key)) : n.afterGreetingOnly && e > s && k.charAt(0) != n.key.charAt(0)) continue;
                    int d = Text.distance(k, n.key, n.maxDistance);
                    if (d <= n.maxDistance) {
                        double score = 1.0 - (double) d / Math.max(1, n.key.length());
                        if (score > best) { best = score; bestEnd = e; }
                    }
                }
            }
        }
        if (bestEnd < 0) {
            // In pt-BR the l of "Elo" turns into u. Only the default name, and only where the words mean nothing else:
            // "euneste" and "pelo honest(e)" do not exist, and "eu neste" is a name only when a comma closes it.
            java.util.regex.Matcher m = EU_NESTE.matcher(transcript == null ? "" : transcript);
            boolean ours = false;
            for (Name n : names) ours |= n.key.equals(ELONEXT);
            if (ours && m.find()) { best = 0.75; bestEnd = Text.words(m.group()).size() - 1; }
        }
        if (it && best < 1.0) {
            ShortIt.Hit h = ShortIt.find(transcript);
            if (h != null && h.score > best) { best = h.score; bestEnd = h.end; }
        }
        if (bestEnd < 0) return new Match(false, "", 0);
        return new Match(true, tail(transcript, bestEnd + 1), best);
    }

    private static String consonants(String key) { return key.replaceAll("[aeiou]", ""); }

    /** Words of the original transcript after the first n folded words (keeps case and accents). */
    static String tail(String transcript, int n) {
        String[] raw = transcript.trim().split("\\s+");
        int seen = 0, k = 0;
        while (k < raw.length && seen < n) { if (!Text.words(raw[k]).isEmpty()) seen += Text.words(raw[k]).size(); k++; }
        StringBuilder b = new StringBuilder();
        for (; k < raw.length; k++) { if (b.length() > 0) b.append(' '); b.append(raw[k]); }
        return b.toString().replaceAll("^[\\p{Punct}\\s]+", "").trim();
    }

    /** pt-BR phonetic key: sounds that recognizers confuse map to one symbol, doubled letters collapse. */
    public static String key(String word) {
        String s = Text.fold(word).replaceAll("[^a-z0-9]", "");
        if (s.startsWith("h")) s = s.substring(1);
        s = s.replace("ch", "x").replace("sh", "x").replace("ks", "x").replace("cs", "x").replace("kz", "x")
             .replace("qu", "k").replace("ph", "f").replace("w", "u").replace("y", "i")
             .replace("ss", "s").replace("z", "s").replace("ç", "s");
        s = s.replaceAll("c(?=[aou]|$)", "k").replaceAll("c(?=[ei])", "s").replace("c", "k");
        s = s.replaceAll("(?<=[a-z]{4}[stx])i$", "");   // pt-BR epenthetic final vowel: "Elonéxi", "Elonexti"
        s = s.replaceAll("x(?=[^aeiou]|$)", "s");    // pt-BR: x before a consonant sounds as s ("texto", "next" = "nest")
        s = s.replaceAll("^[ei]", "e");              // "elo" / "ilo"
        s = s.replaceAll("(?<=[a-z])e$", "");        // "nexte" -> "next"
        s = s.replace("m", "n");                     // final nasals: "elom" / "elon"
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (i == 0 || s.charAt(i) != s.charAt(i - 1)) b.append(s.charAt(i));
        return b.toString();
    }
}
