package tech.elonext.ai.voice;

import tech.elonext.ai.util.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The two-letter name "IT". No edit distance is possible on two letters, so it is recognized by the spellings that
 * recognizers return for it ("it", "aiti", "I.T.", "ei ti", "e ti"), only at the start of the utterance or right after
 * a greeting. A spelling that is also ordinary speech ("e ti", "ET") counts only when it is called: followed by a
 * pause and by a request. English after it ("it is") or a noun use ("IT da empresa") is not a call.
 */
final class ShortIt {
    static final String NAME = "it";

    static final class Hit {
        final int end; final double score;
        Hit(int end, double score) { this.end = end; this.score = score; }
    }

    private ShortIt() {}

    private static Set<String> set(String s) { return new HashSet<>(Arrays.asList(s.split("\\|"))); }

    private static final Set<String> GREETING = set("ei|hey|oi|ola|ok|okay|alo|opa|e|ai|bom|boa|dia|tarde|noite");
    /** Not words of Portuguese: only the name gives them. */
    private static final Set<String> SURE = set("it|aiti|aity|aithi|aite|eiti|eity|ity|itie|ait");
    private static final Set<String> UNSURE = set("iti|i t|ai ti|ei ti|i ti|hey t|ai t|ei t");
    /** Also ordinary words: need a pause and a request after them. */
    private static final Set<String> ORDINARY = set("e ti|i te|et|eighty|hit|ite");
    /** Heard for the name in measurements, but words of their own: the name only before a whole order. */
    private static final Set<String> MISSPELT = set("haiti|aeti|e t|e te|e tes|a te|a t|i ch");
    private static final Set<String> NOT_A_CALL = set("is|s|was|will|has|had|can|could|would|should|does|did|looks|seems|takes|may|might|also|ll|d|girl|girls|boy|bag|bags"
        + "|da|do|de|das|dos|e|foi|era|ou|no|na");
    private static final Set<String> REQUEST = set("abre|abrir|abra|fecha|feche|fechar|liga|ligue|ligar|desliga|desligue|toca|toque|tocar|para|pare|parar|pausa|pause|continua|continue|continuar"
        + "|olha|olhe|ve|veja|ver|mostra|mostre|pesquisa|pesquise|pesquisar|procura|procure|procurar|busca|busque|buscar|lembra|lembre|lembrar|anota|anote|cria|crie|criar|coloca|coloque"
        + "|bota|aumenta|aumente|diminui|diminua|abaixa|abaixe|manda|mande|envia|envie|escreve|escreva|le|leia|ler|fala|fale|diz|diga|conta|conte|traduz|traduza|resume|resuma|explica|explique"
        + "|calcula|calcule|faz|faca|ajuda|ajude|volta|volte|vai|inicia|inicie|comeca|comece|grava|grave|tira|tire|marca|marque|apaga|apague|repete|repita|cancela|cancele|ativa|ative|desativa|desative"
        + "|que|qual|quais|quanto|quanta|quantos|quantas|quando|onde|quem|me|preciso|quero|pode|consegue");

    /** True when every word before {@code s} is a greeting ("ei", "oi", "bom dia"). */
    static boolean greeting(List<String> words, int s) {
        for (int i = 0; i < s; i++) if (!GREETING.contains(words.get(i))) return false;
        return true;
    }

    /** Index of the last word of a misspelt name at the start; -1 when there is none. The caller checks the order after it. */
    static int misspelt(String transcript) {
        List<String> w = Text.words(transcript == null ? "" : transcript);
        for (int s = 0; s < w.size() && s <= 2 && greeting(w, s); s++) {
            if (s + 1 < w.size() && MISSPELT.contains(w.get(s) + " " + w.get(s + 1))) return s + 1;
            if (MISSPELT.contains(w.get(s))) return s;
        }
        return -1;
    }

    static Hit find(String transcript) {
        if (transcript == null || transcript.isEmpty()) return null;
        List<String> w = new ArrayList<>();
        List<Boolean> pause = new ArrayList<>(), acute = new ArrayList<>();
        for (String raw : transcript.trim().split("\\s+")) {
            List<String> parts = Text.words(raw);
            boolean end = raw.matches(".*[,.!?:;…]$");
            for (int i = 0; i < parts.size(); i++) {
                w.add(parts.get(i));
                pause.add(end && i == parts.size() - 1);
                acute.add(raw.indexOf('é') >= 0 || raw.indexOf('É') >= 0);
            }
        }
        for (int s = 0; s < w.size() && s <= 2 && greeting(w, s); s++) {
            Hit h = at(w, pause, acute, s);
            if (h != null) return h;
        }
        return null;
    }

    private static Hit at(List<String> w, List<Boolean> pause, List<Boolean> acute, int s) {
        String one = w.get(s), two = s + 1 < w.size() ? one + " " + w.get(s + 1) : "";
        boolean sure = SURE.contains(one);
        boolean pair = !sure && (UNSURE.contains(two) || ORDINARY.contains(two));
        if (!sure && !pair && !UNSURE.contains(one) && !ORDINARY.contains(one)) return null;
        int end = pair ? s + 1 : s;
        // "Ei, ti..." and "aí, te...": the two halves of the name are said without a pause between them.
        if (pair && pause.get(s) && !w.get(s).equals("i")) return null;
        String next = end + 1 < w.size() ? w.get(end + 1) : null;
        boolean paused = pause.get(end), asked = next != null && REQUEST.contains(next);
        if (sure) return paused || next == null || !NOT_A_CALL.contains(next) ? new Hit(end, 1.0) : null;
        if (ORDINARY.contains(pair ? two : one) || acute.get(s)) return paused && asked ? new Hit(end, 0.9) : null;
        return paused || asked || next == null ? new Hit(end, 0.9) : null;
    }
}
