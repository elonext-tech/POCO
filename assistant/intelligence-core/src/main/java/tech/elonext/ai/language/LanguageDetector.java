package tech.elonext.ai.language;

import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Stop-word language identification for pt, en, es, fr and ht (Haitian Creole). Cheap and deterministic;
 * returns "und" when the evidence is too weak, so the caller keeps the user's preferred language
 * instead of guessing. Accuracy is reported in the language test set, not assumed.
 */
public final class LanguageDetector {
    private static final Map<String, Set<String>> STOP = new LinkedHashMap<>();
    static {
        STOP.put("pt", set("o a os as de do da dos das um uma que e em no na nos nas para por com nao voce eu meu minha seu sua isso esse essa como qual quando onde porque tambem muito mais ja esta sao foi ser ter tem fazer pode me te lhe ele ela eles hoje amanha obrigado sim"));
        STOP.put("en", set("the a an of to and in is are was were be been it this that what which who when where why how you your i my me we our they their he she his her not do does did have has had can could will would should with for on at from please thanks yes no"));
        STOP.put("es", set("el la los las un una y que es en por para con no se de del al como pero mas muy esta estoy donde cuando quien hola gracias usted ustedes tu yo mi me lo hoy tengo tiene puedo puede quiero hacer cual cuanto cuantos hay si nosotros ellos ella"));
        STOP.put("fr", set("le la les de du des un une et est sont en dans pour par avec ne pas vous tu je mon ma mes ton ta nous ils elle il ce cette qui que quoi comment pourquoi quand ou oui non merci bonjour tres aussi"));
        STOP.put("ht", set("mwen ou li nou yo se pa ki sa nan ak pou kijan poukisa kote kile bonjou mesi wi non tanpri kounye a gen fe ale vin konnen bezwen te ap pral m w l anpil tou"));
    }

    private static Set<String> set(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }

    public static final class Result {
        public final String language; public final double confidence;
        Result(String l, double c) { language = l; confidence = c; }
        @Override public String toString() { return language + " " + String.format(Locale.ROOT, "%.2f", confidence); }
    }

    public Result detect(String text) {
        List<String> words = Text.words(text);
        if (words.isEmpty()) return new Result("und", 0);
        Map<String, Integer> score = new LinkedHashMap<>();
        for (String lang : STOP.keySet()) score.put(lang, 0);
        for (String w : words) for (Map.Entry<String, Set<String>> e : STOP.entrySet()) if (e.getValue().contains(w)) score.merge(e.getKey(), 1, Integer::sum);
        // Diacritics that only one of the languages uses are strong hints.
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches("(?s).*[ãõ].*") || lower.contains("ção")) score.merge("pt", 2, Integer::sum);
        if (lower.matches("(?s).*[èùœ].*") || lower.contains("ç") && !lower.contains("ção") && !lower.contains("ça")) score.merge("fr", 1, Integer::sum);
        if (lower.matches("(?s).*[ñ¿¡].*")) score.merge("es", 2, Integer::sum);
        String best = "und"; int top = 0, second = 0, total = 0;
        for (Map.Entry<String, Integer> e : score.entrySet()) {
            total += e.getValue();
            if (e.getValue() > top) { second = top; top = e.getValue(); best = e.getKey(); }
            else if (e.getValue() > second) second = e.getValue();
        }
        // Portuguese shares many short words with Spanish: a tie between the two is read as Portuguese.
        if (top > 0 && top == second && score.get("pt") == top) return new Result("pt", 0.5);
        if (top == 0 || top == second) return new Result("und", 0);
        double conf = (top - second) / (double) Math.max(total, 1) * Math.min(1.0, top / 2.0);
        return new Result(best, Math.min(1.0, 0.5 + conf));
    }
}
