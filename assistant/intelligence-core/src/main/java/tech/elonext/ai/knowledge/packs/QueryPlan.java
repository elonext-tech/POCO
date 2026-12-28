package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Other ways to look for the same thing (IA PRO, módulo 07), tried in order only when the question as asked finds
 * nothing: spelling corrected against the words the packs know, everyday synonyms, and a comparison split in its two
 * sides. Deterministic and bounded (at most {@link #MAX} extra searches); what was tried is reported for Diagnóstico.
 */
public final class QueryPlan {
    private QueryPlan() {}

    static final int MAX = 5;

    private static final String[][] GROUPS = {
        {"celular", "telefone", "smartphone"}, {"carro", "automovel", "veiculo"}, {"remedio", "medicamento"}, {"derrame", "avc"},
        {"infarto", "enfarte"}, {"hipertensao", "pressao alta"}, {"consertar", "arrumar", "reparar"}, {"desentupir", "entupida", "entupido"},
        {"roubaram", "roubado", "furtado"}, {"emprego", "trabalho", "vaga"}, {"salario", "remuneracao"}, {"empresa", "negocio"},
        {"comecar", "iniciar", "abrir"}, {"fazer", "preparar"}, {"cozinhar", "cozido"}, {"boia", "flutua"}, {"voa", "voar", "cai"},
        {"internet", "wi-fi", "wifi"}, {"lento", "lenta", "devagar", "travando"}, {"computador", "pc", "notebook"}, {"senha", "palavra-passe"},
        {"gordura", "oleo"}, {"crianca", "bebe"}, {"guerra", "conflito"}, {"comprar", "compra"}, {"devolver", "trocar", "arrependimento", "desistir", "desistencia"},
        {"bater", "tocar"}, {"dor", "doi", "doendo"}, {"causa", "motivo", "razao", "causar", "causam", "provoca", "provocar", "provocam"}, {"sintoma", "sinal"}, {"grana", "dinheiro"},
        {"inventou", "criou"}, {"tamanho", "comprimento"}, {"idade", "anos"}, {"ambulancia", "samu"}, {"visto", "autorizacao de viagem"},
        // T64: popular and technical names of the same disease, and everyday names of legal terms (Legislação federal pack).
        {"catapora", "varicela"}, {"caxumba", "parotidite"}, {"gripe", "influenza"}, {"cefaleia", "dor de cabeca"},
        {"constituicao", "carta magna"}, {"demitido", "dispensado"}, {"pela internet", "online", "a distancia", "fora do estabelecimento"},
        {"bebe", "nene", "nenem", "recem-nascido"}, {"bicho", "animal"}, {"inicio", "comeco", "comecar", "comecou"}, {"perna", "pata"}, {"maximo", "limite"},
    };
    private static final Map<String, List<String>> SYNONYMS = new HashMap<>();
    static {
        for (String[] g : GROUPS) for (String w : g) {
            List<String> l = SYNONYMS.computeIfAbsent(stem(w), k -> new ArrayList<>());
            for (String o : g) if (!o.equals(w) && !l.contains(o)) l.add(o);
        }
    }

    public static List<String> synonyms(String word) { return SYNONYMS.getOrDefault(stem(Text.fold(word)), Collections.<String>emptyList()); }

    /** Comparison key of a word: plural and the last vowel dropped, so "sintomas/sintoma" and "pequeno/pequena" meet. */
    static String stem(String w) {
        String s = Text.key(w);
        if (s.indexOf(' ') >= 0) return s;
        if (s.endsWith("oes") || s.endsWith("aes")) s = s.substring(0, s.length() - 3) + "ao";
        if (s.length() > 4 && "aeo".indexOf(s.charAt(s.length() - 1)) >= 0) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** The word itself when the vocabulary has it, else its closest entry (one slip in 5+ letters, two in 9+), or null. */
    static String correct(String word, Collection<String> vocabulary) {
        if (word.length() < 5 || vocabulary.contains(word)) return word;
        if (tech.elonext.ai.learning.RealWords.contains(word)) return word;   // "dólar" is not a misspelt "solar"
        String key = stem(word);
        int max = word.length() >= 9 ? 2 : 1, best = max + 1;
        String found = null;
        boolean tie = false;
        for (String v : vocabulary) {
            if (stem(v).equals(key)) return word;   // an inflection, not a slip
            if (v.length() < 5) continue;
            int d = Text.distance(word, v, max);
            if (d < best) { best = d; found = v; tie = false; } else if (d == best && d <= max && !v.equals(found)) tie = !stem(v).equals(stem(found));
        }
        return tie ? null : found;
    }

    private static final Pattern COMPARE = Pattern.compile("^(?:.*\\b(?:diferenca|diferencas|comparacao)\\b (?:entre|de|do|da) |(?:me )?(?:compar[ae]|comparar) )(.{2,60}?) (?:e|com|versus|vs|x) (.{2,60})$");

    /** The two sides of "diferença entre A e B" / "compare A com B", or null. */
    public static String[] sides(String question) {
        Matcher m = COMPARE.matcher(Text.fold(question));
        if (!m.matches()) return null;
        return new String[] {m.group(1).replaceAll("^(?:o|a|os|as|um|uma) ", ""), m.group(2).replaceAll("^(?:o|a|os|as|um|uma) ", "")};
    }

    /** Alternative searches for the question, best first; never the question itself. */
    public static List<String> alternatives(String question, Collection<String> vocabulary) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        List<String> words = Text.words(question);
        StringBuilder fixed = new StringBuilder();
        for (String w : words) { String c = correct(w, vocabulary); fixed.append(fixed.length() == 0 ? "" : " ").append(c == null ? w : c); }
        String base = fixed.toString();
        out.add(base);
        // Phrases of a group (e.g. "pela internet" / "fora do estabelecimento"): swapped as a whole, before any single word.
        for (String[] g : GROUPS) for (String w : g) {
            if (w.indexOf(' ') < 0 || !(" " + base + " ").contains(" " + w + " ")) continue;
            for (String o : g) if (!o.equals(w)) out.add((" " + base + " ").replace(" " + w + " ", " " + o + " ").trim());
        }
        List<String> content = new ArrayList<>(Text.words(base));
        for (int i = 0; i < content.size(); i++)
            for (String s : synonyms(content.get(i))) {
                List<String> v = new ArrayList<>(content);
                v.set(i, s);
                out.add(String.join(" ", v));
            }
        out.remove(String.join(" ", words));
        List<String> l = new ArrayList<>(out);
        return l.size() > MAX ? new ArrayList<>(l.subList(0, MAX)) : l;
    }
}
