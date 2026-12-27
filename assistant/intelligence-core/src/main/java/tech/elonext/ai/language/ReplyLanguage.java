package tech.elonext.ai.language;

import java.util.*;
import java.util.regex.*;

/**
 * The language the owner wants the free conversation in: asked for ("responde em inglês", "volta para o português") or
 * noticed from what they wrote. Commands, sums, dates and memories are always answered in Portuguese. Only Portuguese
 * was evaluated in this project ({@link #EVALUATED}); the others are recognized and passed to the model as they are.
 */
public final class ReplyLanguage {
    private ReplyLanguage() {}

    /** Languages whose answers this project measured. English, Spanish, French and Haitian Creole are detected only. */
    public static final Set<String> EVALUATED = Collections.singleton("pt");

    private static final Map<String, String> NAMES = new LinkedHashMap<>();
    static { NAMES.put("pt", "português"); NAMES.put("en", "inglês"); NAMES.put("es", "espanhol"); NAMES.put("fr", "francês"); NAMES.put("ht", "crioulo haitiano"); }

    public static String name(String code) { return NAMES.get(code); }

    private static final Pattern ASK = Pattern.compile("^(?:(?:por favor|agora|voce|pode|elonext|it) )*(?:me )?(?:responde|responda|responder|fala|fale|falar|escreve|escreva|escrever|conversa|converse|conversar)(?: comigo| so| sempre| apenas)* em (portugues|ingles|espanhol|frances|crioulo(?: haitiano)?)(?: (?:agora|por favor|daqui para frente|a partir de agora|comigo))?$"
        + "|^(?:volta|volte|voltar|muda|mude|troca|troque)(?: a falar)?(?: para| em| ao)?(?: o)? (?:idioma para (?:o )?)?(portugues|ingles|espanhol|frances|crioulo(?: haitiano)?)$|^(?:answer|speak|reply)(?: to me)? in (english)$");

    /** The language code asked for from now on, or null. */
    public static String asked(String norm) {
        Matcher m = ASK.matcher(norm);
        if (!m.matches()) return null;
        String w = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
        return w.startsWith("p") ? "pt" : w.startsWith("i") || w.startsWith("eng") ? "en" : w.startsWith("es") ? "es" : w.startsWith("f") ? "fr" : "ht";
    }

    private static final LanguageDetector DETECTOR = new LanguageDetector();

    /** The language of a message long enough to tell, when it is surely not Portuguese; otherwise null. */
    public static String noticed(String original) {
        if (tech.elonext.ai.util.Text.words(original).size() < 3) return null;
        LanguageDetector.Result r = DETECTOR.detect(original);
        return r.confidence >= 0.7 && !"pt".equals(r.language) && NAMES.containsKey(r.language) ? r.language : null;
    }
}
