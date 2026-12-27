package tech.elonext.ai.knowledge;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic faithfulness check of a generated answer against the passages the model was given (T35, objectives
 * 28–30). The checkable claims are numbers and proper names: a number (above 10, or with decimals) and a capitalized
 * word that does not start a sentence must appear in a passage or in the question. Nothing else is judged: a
 * paraphrase is not a claim this check can verify, so it is never flagged. No model runs here.
 *
 * <p>Policy, fixed before any measurement (no dataset was used to choose it): nothing unsupported keeps the answer;
 * one or more unsupported claims add a note that names them; at least two unsupported claims that are also more than
 * half of the checked ones replace the answer by the cited passage.
 */
public final class Grounding {
    private Grounding() {}

    public static final class Report {
        /** Claims checked (numbers and names, each counted once). */
        public final int checked;
        /** Claims found in no passage and not in the question, as written in the answer, in order of appearance. */
        public final List<String> unsupported;
        Report(int checked, List<String> unsupported) { this.checked = checked; this.unsupported = Collections.unmodifiableList(unsupported); }
        /** At least two unsupported claims, and more than half of those checked. */
        public boolean mostlyUnsupported() { return unsupported.size() >= 2 && unsupported.size() * 2 > checked; }
        @Override public String toString() { return (checked - unsupported.size()) + "/" + checked + " com apoio" + (unsupported.isEmpty() ? "" : "; sem apoio: " + unsupported); }
    }

    private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}\\d])\\d+(?:[.,]\\d+)*");
    private static final Pattern NAME = Pattern.compile("(?<![\\p{L}\\d])\\p{Lu}\\p{Ll}{2,}(?![\\p{L}\\d])");

    public static Report check(String answer, List<String> passages, String question) {
        StringBuilder all = new StringBuilder();
        for (String p : passages) if (p != null) all.append(' ').append(p);
        if (question != null) all.append(' ').append(question);
        Set<String> knownNumbers = numbers(all.toString());
        String knownWords = " " + words(all.toString()) + " ";

        LinkedHashMap<String, Boolean> claims = new LinkedHashMap<>();   // claim as written → supported
        Set<String> seen = new HashSet<>();
        Matcher n = NUMBER.matcher(answer);
        while (n.find()) {
            String key = normalizeNumber(n.group());
            if (!checkable(n.group(), key) || !seen.add("n:" + key)) continue;
            claims.put(n.group(), knownNumbers.contains(key));
        }
        Matcher w = NAME.matcher(answer);
        while (w.find()) {
            if (startsSentence(answer, w.start())) continue;
            String key = words(w.group());
            if (!seen.add("w:" + key)) continue;
            claims.put(w.group(), knownWords.contains(" " + key + " "));
        }
        // Report in order of appearance in the answer.
        List<Map.Entry<String, Integer>> order = new ArrayList<>();
        for (String c : claims.keySet()) order.add(new AbstractMap.SimpleEntry<>(c, answer.indexOf(c)));
        order.sort(Comparator.comparingInt(Map.Entry::getValue));
        List<String> unsupported = new ArrayList<>();
        for (Map.Entry<String, Integer> e : order) if (!claims.get(e.getKey())) unsupported.add(e.getKey());
        return new Report(claims.size(), unsupported);
    }

    // ------------------------------------------------------------------ sentences (T53)

    /** Sentence-level support: how many sentences were judged and which ones share too few terms with the sources. */
    public static final class Sentences {
        public final int checked;
        public final List<String> unsupported;
        Sentences(int checked, List<String> unsupported) { this.checked = checked; this.unsupported = Collections.unmodifiableList(unsupported); }
        @Override public String toString() { return (checked - unsupported.size()) + "/" + checked + " frases com apoio"; }
    }

    /** A sentence is judged only with at least this many content words: short ones say too little to judge. */
    public static final int MIN_TERMS = 4;
    /** Supported when at least a third of its content words (by stem) appear in the passages or the question. */
    public static final double MIN_OVERLAP = 1.0 / 3;

    static final Set<String> STOP = new HashSet<>(Arrays.asList(
        "para", "pelo", "pela", "pelos", "pelas", "como", "mais", "menos", "muito", "muita", "muitos", "muitas", "sobre", "entre", "quando",
        "onde", "porque", "pois", "isso", "isto", "esse", "essa", "esses", "essas", "este", "esta", "estes", "estas", "aquele", "aquela",
        "seja", "sera", "sao", "estao", "esta", "foram", "sido", "sendo", "ser", "tem", "temos", "tinha", "havia", "pode", "podem", "deve",
        "devem", "voce", "voces", "dele", "dela", "deles", "delas", "nosso", "nossa", "seus", "suas", "mesmo", "mesma", "outro", "outra",
        "outros", "outras", "cada", "todo", "toda", "todos", "todas", "algum", "alguma", "nada", "tambem", "ainda", "apenas", "somente",
        "assim", "entao", "depois", "antes", "aqui", "agora", "sempre", "nunca", "qual", "quais", "quem", "fonte", "fontes", "trecho",
        "segundo", "acordo", "informacao", "informacoes", "texto", "documento", "resposta", "confira", "geral", "forma", "maneira",
        "coisa", "coisas", "parte", "partes", "exemplo", "caso", "casos", "fazer", "feito", "existe", "existem", "possui", "possuem"));

    /**
     * Term overlap per sentence (T53): the sentences of the answer whose content words (accents folded, stopwords out,
     * compared by a 5-letter stem) are mostly absent from the passages and the question. Deterministic; the thresholds were not
     * tuned on any data; a paraphrase with new words can be flagged, so the result only adds a note, never replaces.
     */
    public static Sentences checkSentences(String answer, List<String> passages, String question) {
        StringBuilder all = new StringBuilder();
        for (String p : passages) if (p != null) all.append(' ').append(p);
        if (question != null) all.append(' ').append(question);
        Set<String> known = new HashSet<>();
        for (String w : words(all.toString()).split(" ")) if (!w.isEmpty()) known.add(stem(w));
        int checked = 0;
        List<String> out = new ArrayList<>();
        for (String sentence : answer.split("(?<=[.!?])\\s+|\\n+")) {
            String t = sentence.trim();
            if (t.isEmpty() || t.startsWith("(")) continue;   // the ELONEXT's own notes
            List<String> terms = new ArrayList<>();
            for (String w : words(t).split(" ")) if (w.length() >= 4 && !STOP.contains(w) && !w.matches("\\d+")) terms.add(stem(w));
            if (terms.size() < MIN_TERMS) continue;
            checked++;
            int hit = 0;
            for (String term : terms) if (known.contains(term)) hit++;
            if (hit < MIN_OVERLAP * terms.size()) out.add(t.length() > 90 ? t.substring(0, 87) + "…" : t);
        }
        return new Sentences(checked, out);
    }

    /** First five letters of a folded word without a plural -s: "garantias", "garantido" and "garantia" meet. */
    static String stem(String w) {
        String x = w.endsWith("s") && w.length() > 4 ? w.substring(0, w.length() - 1) : w;
        return x.length() > 5 ? x.substring(0, 5) : x;
    }

    /** "1.500,00", "1500" and "1.500" are the same number; "2,5" stays "2.5". */
    static String normalizeNumber(String s) {
        String t = s.replaceAll("\\.(?=\\d{3}(?!\\d))", "").replace(',', '.');
        if (t.matches("\\d+\\.0+")) t = t.substring(0, t.indexOf('.'));
        return t.replaceFirst("^0+(?=\\d)", "");
    }

    /** Small integers are list markers, hours or words written as digits: too common to be a claim. */
    private static boolean checkable(String raw, String key) {
        if (key.contains(".")) return true;
        return key.length() > 2 || Integer.parseInt(key) > 10;
    }

    static Set<String> numbers(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) out.add(normalizeNumber(m.group()));
        return out;
    }

    /** Start of the text, of a line, or after a sentence end or a list marker ("1. Ela"). */
    private static boolean startsSentence(String text, int at) {
        int i = at - 1;
        while (i >= 0 && text.charAt(i) == ' ') i--;
        if (i < 0) return true;
        char c = text.charAt(i);
        return c == '\n' || c == '.' || c == '!' || c == '?' || c == ':' || c == '"' || c == '“' || c == '(' || c == '-' || c == '•';
    }

    /** Lowercase, accents removed, everything but letters and digits as single spaces. */
    static String words(String s) {
        String d = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(d.length());
        boolean space = true;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetterOrDigit(c)) { b.append(c); space = false; }
            else if (!space) { b.append(' '); space = true; }
        }
        return b.toString().trim();
    }
}
