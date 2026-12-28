package tech.elonext.ai.voice;

import tech.elonext.ai.util.Text;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Semantic end-of-turn hint for pt-BR: a turn whose last word is a connective, article, preposition or
 * an open verb frame ("quero", "pode") is most likely unfinished, so the endpointer waits longer before
 * answering. A complete-looking turn keeps the owner's normal pause. This is a cheap rule on the partial
 * transcript; it never cuts a turn short, it only lengthens the wait.
 */
public final class TurnCompleteness {
    private TurnCompleteness() {}

    private static final Set<String> OPEN = new HashSet<>(Arrays.asList(
            "e", "ou", "mas", "que", "porque", "pois", "quando", "se", "entao", "como", "onde", "qual", "quais",
            "o", "a", "os", "as", "um", "uma", "uns", "umas", "de", "do", "da", "dos", "das", "em", "no", "na",
            "nos", "nas", "para", "pra", "pro", "por", "pelo", "pela", "com", "sem", "sobre", "ate", "meu", "minha",
            "seu", "sua", "quero", "queria", "pode", "poderia", "preciso", "vou", "vai", "tipo", "assim", "eh", "hum",
            "ahn", "tambem", "depois", "antes", "entre", "and", "the", "to", "of"));

    /**
     * True when the text so far ends in a word that rarely ends a request, or trails off ("..."). A final
     * question mark from the recognizer (it heard a finished question) counts as complete.
     */
    public static boolean isOpen(String partial) {
        String t = partial == null ? "" : partial.trim();
        if (t.endsWith("?")) return false;
        if (t.endsWith("...") || t.endsWith("\u2026")) return true;
        List<String> w = Text.words(Text.fold(t));
        if (w.isEmpty()) return false;
        return OPEN.contains(w.get(w.size() - 1));
    }
}
