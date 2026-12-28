package tech.elonext.ai.knowledge;

import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import java.util.*;
import java.util.regex.*;

/**
 * What an answer owes to its sources (IA PRO): which passage backs each sentence, and where two sources disagree. All of
 * it is word and number comparison, with no model, so it never decides which source is right: it shows both, with dates.
 */
public final class Sources {
    private Sources() {}

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?…])\\s+(?=[\\p{Lu}\\p{N}\"«])|\\n+");
    private static final Pattern NUMBER = Pattern.compile("(R\\$\\s*)?(?<![\\p{L}\\d.,])(\\d+(?:[.,]\\d+)*)\\s*(%|\\p{L}+)?");
    private static final Pattern NAME = Pattern.compile("(?<![\\p{L}\\d])\\p{Lu}\\p{Ll}{2,}(?![\\p{L}\\d])");
    private static final Pattern NEGATION = Pattern.compile("\\b(nao|nunca|jamais|proibid[oa]s?|vedad[oa]s?)\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(?:1[5-9]|20)\\d\\d\\b");

    /** Two sentences about the same thing that say different values. */
    public static final class Conflict {
        public final Evidence newer, older;
        public final String newerSays, olderSays;
        Conflict(Evidence a, String sa, Evidence b, String sb) {
            boolean swap = date(b).compareTo(date(a)) > 0;
            newer = swap ? b : a; newerSays = swap ? sb : sa; older = swap ? a : b; olderSays = swap ? sa : sb;
        }
    }

    private static String date(Evidence e) { return e.asOf != null ? e.asOf : e.added != null ? e.added : ""; }

    /** "contrato.pdf › Valores, p. 3, na biblioteca desde 04/02/2026", or the pack and its version. */
    public static String dated(Evidence e) {
        String c = e.citation();
        return e.fromPack() ? c : e.added == null ? c : c + ", na biblioteca desde " + e.added.substring(8, 10) + "/" + e.added.substring(5, 7) + "/" + e.added.substring(0, 4);
    }

    /**
     * Disagreements between different sources on what was asked, at most two: the same statement with other numbers of the
     * same unit, denied by one side only, or ending in another name. Sentences about different named subjects or
     * different years are not compared, because both can be true.
     */
    public static List<Conflict> conflicts(String question, List<Evidence> evidence) {
        List<Conflict> out = new ArrayList<>();
        Set<String> q = stems(question);
        for (int i = 0; i < evidence.size() && out.size() < 2; i++)
            for (int j = i + 1; j < evidence.size() && out.size() < 2; j++) {
                Evidence a = evidence.get(i), b = evidence.get(j);
                if (Objects.equals(a.origin, b.origin) && (a.fromPack() || a.title.equals(b.title))) continue;   // articles of one pack have different subjects
                Conflict best = null;
                double score = 0;
                for (String sa : SENTENCE.split(a.text)) for (String sb : SENTENCE.split(b.text)) {
                    double s = disagreement(sa.trim(), sb.trim(), q);
                    if (s > score) { score = s; best = new Conflict(a, sa.trim(), b, sb.trim()); }
                }
                if (best != null) out.add(best);
            }
        return out;
    }

    /** 0 when the sentences agree, or cannot be compared; else how close they are. */
    private static double disagreement(String a, String b, Set<String> q) {
        if (a.length() > 600 || b.length() > 600) return 0;
        Set<String> x = stems(a), y = stems(b), both = new HashSet<>(x), any = new HashSet<>(x);
        both.retainAll(y);
        any.addAll(y);
        Set<String> asked = new HashSet<>(both);
        asked.retainAll(q);
        if (asked.isEmpty() || asked.size() * 2 < Math.min(q.size(), 4)) return 0;
        double close = both.size() / (double) any.size();
        String fa = Grounding.words(a), fb = Grounding.words(b);
        if (otherName(a, b)) return 1;
        Set<String> na = names(a), nb = names(b), extra = new HashSet<>(nb);
        extra.removeAll(na);
        na.removeAll(nb);
        if (!na.isEmpty() && !extra.isEmpty()) return 0;   // about different people or places
        if (both.size() < 2 || close < 0.5) return 0;
        Set<String> ya = years(fa), yb = years(fb);
        boolean onlyYears = true;
        Map<String, Set<String>> ua = numbers(a), ub = numbers(b);
        for (String u : ua.keySet()) onlyYears &= u.equals("ano");
        if (!onlyYears && !ya.isEmpty() && !yb.isEmpty() && !ya.equals(yb)) return 0;   // the value of another year
        for (Map.Entry<String, Set<String>> u : ua.entrySet()) {
            Set<String> other = ub.get(u.getKey());
            if (other != null && Collections.disjoint(u.getValue(), other)) return close;
        }
        return close >= 0.7 && NEGATION.matcher(fa).find() != NEGATION.matcher(fb).find() ? close : 0;
    }

    private static final Pattern IS = Pattern.compile("^(.{6,80}?) (?:é|foi|era|será|chama-se|se chama) (?:o |a )?(\\p{Lu}[^.;,]*)");

    /** "O diretor é Ana Reis" and "O diretor é João Lima". */
    private static boolean otherName(String a, String b) {
        Matcher x = IS.matcher(a), y = IS.matcher(b);
        if (!x.find() || !y.find() || !Grounding.words(x.group(1)).equals(Grounding.words(y.group(1)))) return false;
        Set<String> p = stems(x.group(2)), q = stems(y.group(2));
        return !p.isEmpty() && !q.isEmpty() && Collections.disjoint(p, q);
    }

    private static Set<String> years(String s) { Set<String> o = new HashSet<>(); Matcher m = YEAR.matcher(s); while (m.find()) o.add(m.group()); return o; }

    private static Set<String> names(String s) {
        Set<String> o = new HashSet<>();
        Matcher m = NAME.matcher(s);
        while (m.find()) if (m.start() > 0) o.add(Grounding.words(m.group()));
        return o;
    }

    /** Numbers by unit: "R$ 1.500 em 30 dias" → {r$: [1500], dia: [30]}. */
    private static Map<String, Set<String>> numbers(String s) {
        Map<String, Set<String>> o = new HashMap<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) {
            String n = Grounding.normalizeNumber(m.group(2)), w = m.group(3) == null ? "" : m.group(3);
            String unit = m.group(1) != null || w.equals("reais") ? "r$" : w.equals("%") ? "%" : YEAR.matcher(n).matches() && m.group(2).length() == 4 ? "ano" : w.length() < 3 ? "" : Grounding.stem(Grounding.words(w));
            o.computeIfAbsent(unit, k -> new HashSet<>()).add(n);
        }
        return o;
    }

    private static Set<String> stems(String s) {
        Set<String> o = new HashSet<>();
        for (String w : Grounding.words(s).split(" ")) if (w.length() >= 4 && !Grounding.STOP.contains(w) && !w.matches("\\d.*")) o.add(Grounding.stem(w));
        return o;
    }

    /** The disagreement as the owner reads it: both statements, newest first, and no verdict. */
    public static String describe(List<Conflict> conflicts) {
        StringBuilder b = new StringBuilder("As fontes não concordam sobre isso:");
        Set<String> said = new HashSet<>();
        for (Conflict c : conflicts) {
            if (said.add(c.newerSays)) b.append("\n• «").append(c.newerSays).append("» (").append(dated(c.newer)).append(")");
            if (said.add(c.olderSays)) b.append("\n• «").append(c.olderSays).append("» (").append(dated(c.older)).append(")");
        }
        Conflict c = conflicts.get(0);
        if (!date(c.newer).isEmpty() && date(c.newer).compareTo(date(c.older)) > 0) b.append("\nA mais recente é a primeira, mas confira qual vale.");
        else b.append("\nNão sei qual vale; confira nos originais.");
        return b.toString();
    }

    /**
     * The source of each sentence, as its number in the list, or 0 when no single source backs it: at least half of its
     * content words and all of its numbers must be in that passage.
     */
    public static int[] backing(List<String> sentences, List<String> passages) {
        int[] out = new int[sentences.size()];
        List<Set<String>> known = new ArrayList<>();
        for (String p : passages) known.add(stems(p));
        for (int i = 0; i < out.length; i++) {
            Set<String> s = stems(sentences.get(i));
            if (s.size() < 2) continue;
            double best = 0.499;
            for (int p = 0; p < known.size(); p++) {
                if (!Grounding.numbers(passages.get(p)).containsAll(Grounding.numbers(sentences.get(i)))) continue;
                int hit = 0;
                for (String w : s) if (known.get(p).contains(w)) hit++;
                double r = hit / (double) s.size();
                if (r > best) { best = r; out[i] = p + 1; }
            }
        }
        return out;
    }

    /**
     * The answer with "[1]" after each sentence a source backs, and the numbered sources below. A sentence without a mark
     * came from the model, not from a source. Unchanged when no sentence is backed.
     */
    public static String cite(String answer, List<Evidence> evidence, List<String> passages) {
        List<String> sentences = new ArrayList<>(), gaps = new ArrayList<>();
        Matcher m = SENTENCE.matcher(answer);
        int from = 0;
        while (m.find()) { sentences.add(answer.substring(from, m.start())); gaps.add(m.group()); from = m.end(); }
        sentences.add(answer.substring(from));
        gaps.add("");
        int[] by = backing(sentences, passages);
        Map<Integer, Integer> number = new LinkedHashMap<>();
        for (int s : by) if (s > 0 && !number.containsKey(s)) number.put(s, number.size() + 1);
        if (number.isEmpty()) return answer;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < by.length; i++) {
            b.append(sentences.get(i));
            boolean same = i + 1 < by.length && by[i + 1] == by[i] && gaps.get(i).indexOf('\n') < 0;   // one mark for a run of sentences
            if (by[i] > 0 && !same) b.append(" [").append(number.get(by[i])).append(']');
            b.append(gaps.get(i));
        }
        b.append("\n\nFontes:");
        for (Map.Entry<Integer, Integer> e : number.entrySet()) b.append("\n[").append(e.getValue()).append("] ").append(dated(evidence.get(e.getKey() - 1)));
        return b.toString();
    }

    /**
     * The owner's documents first, then what the built-in knowledge and the encyclopedia add on the same question, one
     * passage of each so that the context stays short; repeated passages are dropped.
     */
    public static List<Evidence> join(List<Evidence> own, List<Evidence> topics, List<Evidence> encyclopedia, int max) {
        List<Evidence> out = new ArrayList<>(own.size() > max - 1 && !(topics.isEmpty() && encyclopedia.isEmpty()) ? own.subList(0, max - 1) : own);
        for (List<Evidence> l : Arrays.asList(topics, encyclopedia)) {
            if (l.isEmpty() || out.size() >= max) continue;
            Evidence e = l.get(0);
            boolean dup = false;
            for (Evidence x : out) dup |= x.text.equals(e.text);
            if (!dup) out.add(e);
        }
        return out;
    }
}
