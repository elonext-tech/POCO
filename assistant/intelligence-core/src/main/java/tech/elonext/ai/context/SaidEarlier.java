package tech.elonext.ai.context;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Pattern;

/**
 * "Onde eu pus a chave?" after "guardei a chave na gaveta": what the owner said earlier in this conversation, quoted
 * back. No model takes part, so nothing is changed or invented; without a sentence that covers the question, null.
 */
public final class SaidEarlier {
    private SaidEarlier() {}

    private static final Pattern ASKS = Pattern.compile("^(?:(?:e|entao|mas|ei|me (?:diz|fala|lembra)) )*(?:(?:em|a|de|com|para|por|no|na) )?(?:que|qual|quais|quem|onde|aonde|quando|quanto|quantos|quantas|como (?:e|era|se chama)|o que)\\b.*");
    private static final Pattern TOLD = Pattern.compile("\\beu (?:te |lhe )?(?:disse|falei|contei|comentei|mencionei|citei)\\b|\\b(?:falei|disse|contei) (?:para|pra) voce\\b");
    private static final Pattern MINE = Pattern.compile("\\b(?:eu|meu|minha|meus|minhas|a gente|nosso|nossa)\\b");
    private static final Pattern OUR_SUBJECT = Pattern.compile("^(?:e )?(?:quem (?!e |foi |era |sao |foram |inventou |descobriu |criou |escreveu |pintou |fundou )|qual d[aeo]s? |que dia (?:e|era|vai ser|cai|foi) [oa] |a que horas )");
    /** Words of the question itself: they never have to be in the sentence found. */
    private static final Set<String> ASKING = new HashSet<>(Arrays.asList(("que qual quais quem onde aonde quando quanto quantos quantas como e era foi eram sao ser esta estao estava eu meu minha meus minhas mim me voce te lhe disse falei contei comentei mencionei citei "
        + "o a os as um uma de do da dos das em no na nos nas para pra por com ao aos mesmo agora ai hora horas dia lugar coisa nome vem vai tem se ja nao mais posso pode vou gente nosso nossa chama ontem hoje amanha ou isso aquilo").split(" ")));
    private static final String[][] SAME = {{"pus", "guard", "botei", "deix", "coloq", "estac", "parei", "ponh"}, {"tomar", "comer", "alerg"}, {"remed", "dipir", "parac", "ibupr", "aspir", "amoxi", "penic", "novalg", "tylen"}, {"consu", "medic", "cardi", "dentis"}, {"mater", "estud", "aula", "prova"}};

    /** The earlier sentence that answers, or null. {@code said}: the owner's earlier turns, oldest first. */
    public static String find(String question, String norm, List<String> said) {
        if (said.isEmpty() || !ASKS.matcher(norm).matches()) return null;
        boolean told = TOLD.matcher(norm).find(), mine = MINE.matcher(norm).find();
        // "Quem foi Getúlio Vargas?" asks about the world even after "estudei Getúlio Vargas".
        if (!told && !mine && !OUR_SUBJECT.matcher(norm).find()) return null;
        List<String> need = new ArrayList<>();
        for (String w : norm.split("[^a-z0-9]+")) if (w.length() > 1 && !ASKING.contains(w)) need.add(w);
        if (need.isEmpty()) return null;
        String best = null; int most = 0; boolean tie = false;
        for (String s : said) {
            String f = Text.fold(s);
            if (s.trim().endsWith("?") && !f.trim().matches(".*\\b(?:viu|ne|ta|ok|hein|certo|sabe|entendeu)[? ]*") || s.length() > 220 || ASKS.matcher(f).matches() || f.split(" ").length < 3) continue;
            // An order to remember is a memory (it may have been corrected since), and a correction speaks of something else.
            if (f.matches("(?:nao|na verdade|corrige|alias|(?:elonext |it |ei )?(?:lembr\\w*|guarde?|anot[ae]|memoriz\\w*|registr[ae]|salv[ae]))\\b.*")) continue;
            Set<String> have = new HashSet<>(Arrays.asList(f.split("[^a-z0-9]+")));
            int hit = 0; boolean direct = false;
            for (String w : need) { int k = match(w, have); if (k > 0) hit++; if (k == 2) direct = true; }
            // Everything asked is there; "que eu disse" already points at the owner's words, so one word may be missing.
            boolean enough = hit == need.size() && (direct || mine) || told && hit > 0 && hit * 2 >= need.size() && (direct || hit >= 2);
            if (!enough) continue;
            if (hit > most) { best = s; most = hit; tie = false; } else if (hit == most) { tie = !Text.fold(best).equals(f); best = mine || told ? s : best; }
        }
        // Someone else's subject ("quem vem na sexta?") needs a single candidate; a fact of the world is not a memory.
        return best == null || tie && !mine && !told ? null : best.trim();
    }

    /** 2: the same word or stem; 1: a word used for the same thing. */
    private static int match(String w, Set<String> have) {
        String stem = w.length() <= 4 ? w : w.substring(0, Math.min(w.length() - 1, 6));
        for (String h : have) if (h.equals(w) || h.length() >= 4 && w.length() > 4 && h.startsWith(stem) || w.length() >= 4 && h.length() == w.length() + 1 && h.startsWith(w) || h.length() >= 4 && w.length() == h.length() + 1 && w.startsWith(h)) return 2;
        for (String[] g : SAME) if (in(w, g)) for (String h : have) if (in(h, g)) return 1;
        return 0;
    }
    private static boolean in(String w, String[] g) { for (String x : g) if (w.startsWith(x)) return true; return false; }
}
