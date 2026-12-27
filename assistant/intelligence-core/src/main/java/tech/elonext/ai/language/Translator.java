package tech.elonext.ai.language;

import tech.elonext.ai.context.PromptBuilder;
import java.util.*;
import java.util.regex.*;

/**
 * Offline translation request (T55): the code reads the target language and the exact text from what the owner said
 * ("traduz para o inglês: bom dia", "como se diz obrigado em francês"); the local model only translates that text,
 * with a short instruction, no conversation history, no memories, and a grammar that allows a single line. Measured in
 * TranslationIT: through the general chat path the models answered with greetings and comments instead of translating.
 * A request that points to something else ("traduz isso", "traduz o documento") is not a job: it keeps the chat path.
 */
public final class Translator {
    private Translator() {}

    public static final class Job {
        /** Target language as the owner reads it ("inglês"). */
        public final String language;
        /** The text to translate, as written (quotes removed). */
        public final String text;
        Job(String language, String text) { this.language = language; this.text = text; }
    }

    private static final String LANG = "ingl[eê]s|espanhol|castelhano|franc[eê]s|italiano|alem[aã]o|portugu[eê]s|japon[eê]s|chin[eê]s|mandarim|russo|[aá]rabe"
        + "|holand[eê]s|coreano|crioulo(?: haitiano)?|latim|grego|hebraico|turco|polon[eê]s|hindi|sueco|ucraniano|guarani";
    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL;
    /** "traduz (para) o inglês: texto" */
    private static final Pattern TARGET_FIRST = Pattern.compile(
        "^\\s*(?:traduz(?:a|ir|e)?|tradu[çc][aã]o)\\s+(?:(?:isso|isto|o texto|a frase|essa frase|esta frase|de)\\s+)?(?:para|pro|pra|em)\\s+(?:o\\s+|a\\s+)?(" + LANG + ")\\s*[:\\-–,]?\\s+(.+?)\\s*$", F);
    /** "traduz texto para o inglês" */
    private static final Pattern TARGET_LAST = Pattern.compile(
        "^\\s*traduz(?:a|ir|e)?\\s*:?\\s+(.+?)\\s+(?:para|pro|pra|em)\\s+(?:o\\s+|a\\s+)?(" + LANG + ")\\s*[.!?]?\\s*$", F);
    /** "como se diz texto em inglês?" */
    private static final Pattern HOW_TO_SAY = Pattern.compile(
        "^\\s*como\\s+(?:(?:é que\\s+)?se\\s+diz|se\\s+fala|se\\s+escreve|(?:eu\\s+)?(?:digo|falo|escrevo)|fala|diz|escreve)\\s+(.+?)\\s+em\\s+(" + LANG + ")\\s*\\??\\s*$", F);
    /** Words that point to something already said or stored: the chat path (with history) handles those. */
    private static final Pattern REFERENCE = Pattern.compile(
        "^(?:isso|isto|isso a[ií]|o texto|a frase|essa frase|esta frase|a mensagem|essa mensagem|o documento|o arquivo|a resposta|a [uú]ltima resposta|o que voc[eê] disse|tudo)$", F);

    public static Job parse(String original) {
        if (original == null) return null;
        String s = original.trim();
        Matcher m = TARGET_FIRST.matcher(s);
        if (m.matches()) return job(m.group(1), m.group(2));
        m = HOW_TO_SAY.matcher(s);
        if (m.matches()) return job(m.group(2), m.group(1));
        m = TARGET_LAST.matcher(s);
        if (m.matches()) return job(m.group(2), m.group(1));
        return null;
    }

    private static Job job(String lang, String text) {
        String t = unquote(text.trim());
        if (t.isEmpty() || t.length() > 600 || REFERENCE.matcher(t).matches()) return null;
        return new Job(canonical(lang), t);
    }

    /** Language as written in the instruction, with accents ("ingles" → "inglês"). */
    static String canonical(String lang) {
        String l = lang.toLowerCase(Locale.ROOT).trim();
        switch (l.replaceAll("[êé]", "e").replaceAll("[ãá]", "a")) {
            case "ingles": return "inglês";
            case "frances": return "francês";
            case "alemao": return "alemão";
            case "portugues": return "português";
            case "japones": return "japonês";
            case "chines": case "mandarim": return "chinês";
            case "arabe": return "árabe";
            case "holandes": return "holandês";
            case "polones": return "polonês";
            case "castelhano": return "espanhol";
            case "crioulo": return "crioulo haitiano";
            default: return l;
        }
    }

    static String unquote(String t) {
        String s = t;
        while (s.length() >= 2 && "\"'“”«»‘’".indexOf(s.charAt(0)) >= 0 && "\"'“”«»‘’".indexOf(s.charAt(s.length() - 1)) >= 0)
            s = s.substring(1, s.length() - 1).trim();
        return s;
    }

    /** Format examples, none from the measurement set. A third language in the examples (French, in the first
     *  version) leaked into the answers, so they only show the two directions the owner uses most. */
    static final String[][] SHOTS = {
        {"Traduza para o inglês:\nMeu irmão comprou uma bicicleta nova.", "My brother bought a new bicycle."},
        {"Traduza para o português:\nThe cat is sleeping on the sofa.", "O gato está dormindo no sofá."},
    };
    /** One line of output, nothing else. */
    public static final String GRAMMAR = "root ::= [^\\n]+";

    public static String prompt(Job j, PromptBuilder.Template template) {
        PromptBuilder pb = new PromptBuilder(template);
        pb.system("Você é um tradutor. Traduza fielmente o texto pedido para o " + j.language + ". "
            + "Responda só com a tradução em " + j.language + ", numa linha, sem comentários, sem explicações e sem aspas.");
        for (String[] s : SHOTS) { pb.turn("user", s[0]); pb.turn("assistant", s[1]); }
        pb.turn("user", "Traduza para o " + j.language + ":\n" + j.text);
        return pb.open(false);
    }

    /** Tokens to allow: about three per word of the source, at least 24, at most the request's limit. */
    public static int maxTokens(Job j, int limit) {
        int words = j.text.trim().split("\\s+").length;
        return Math.max(24, Math.min(limit, 16 + words * 3));
    }

    /** The model's line, without labels or quotes it may still add. */
    public static String clean(String out) {
        String s = PromptBuilder.stopCleanup(out == null ? "" : out).trim();
        int nl = s.indexOf('\n');
        if (nl >= 0) s = s.substring(0, nl).trim();
        s = s.replaceFirst("(?i)^(?:tradu[çc][aã]o|translation|traducci[oó]n)\\s*:\\s*", "");
        return unquote(s);
    }
}
