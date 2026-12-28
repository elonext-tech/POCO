package tech.elonext.ai.language;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * The question inside the talk: "tô numa discussão aqui, o Mario é de qual empresa", "o que é PIB, resumo pra prova".
 * A clause is left out only when it is recognizably about the people talking (who asked, what it is for, courtesy);
 * a clause that may narrow the question ("a de futsal") keeps the whole question as it is. Used after the full text
 * found nothing, and only to look things up: orders, memories and sums read the text as it was said.
 */
public final class CoreQuestion {
    private CoreQuestion() {}

    private static final String ASK = "(?:o que|oque|oq|que|q|quem|qual|quais|quando|qnd|onde|como|por que|porque|pq|quant[oa]s?|qnt[oa]?s?|qt[oa]?s|em que|em qual|de que|de qual|de quem|para que|pra que|pra q|por qual|pode|posso)";
    private static final Pattern ASKS = Pattern.compile("(?:^|.* )" + ASK + "(?: .*|$)");
    /** Who is talking, to whom, what for, how: none of it is what is being asked. */
    private static final Pattern CHATTER = Pattern.compile("(?:^|.* )(?:eu|me|meu|minha|meus|minhas|estou|to|tou|tava|estava|vou|preciso|quero|queria|explica|explicar|explicando|resumo|resume|resumid[oa]|definicao|rapidinho|rapidao|rapido|por favor|pfv|mesmo|msm|aula|prova|vestibular|concurso|trabalho|cartaz|atividade|redacao|discussao|teima|cliente|paciente|colega|compadre|gente|pessoal|marido|mulher|filh[oa]|net[oa]|vizinh[oa]|prof|professora?|ajuda|kk+|tipo|parceiro|chefe|mano|mana|cara|bro|amig[oa]|afinal|obrigad[oa]|valeu|palavras|simples|crianca|turma|alun[oa]|bem|ne|isso|esqueci|fugiu|lembrar|curiosidade|duvida|pergunta|pergunto|plantao)(?: .*|$)");
    private static final Pattern LEAD = Pattern.compile("^(?:(?:mano|mana|cara|bro|vei|velho|tipo|gente|pessoal|galera|chefe|parceiro|parca|amig[oa]|prof|professora?|moc[oa]|entao|ai|ah|oi|ola|bom|olha|escuta|ei|opa|e|mas|elonext|it|jarvis|por favor|me (?:diz|diga|fala|fale|explica|explique|lembra|ajuda|conta|responde)(?: (?:ai|uma coisa|aqui))?|(?:voce |vc )?sabe(?: me dizer)?|(?:quero|queria|preciso|gostaria de) (?:saber|entender|lembrar)|(?:ela|ele|minha filha|meu filho|meu marido|minha mulher|minha mae|meu pai|um cliente|um aluno|o povo) (?:quer saber|perguntou|pergunta))[ ,]+)+");
    private static final Pattern TAIL = Pattern.compile("(?:[ ,]+(?:mesmo|msm|afinal|ne|por favor|pfv|ai|aqui|hein|rapidinho|kk+|risos|resume|resumo|resumido|me (?:ajuda|explica|diz|fala)|para mim|pra mim|pra eu entender|devagarinho|em poucas palavras|que todo mundo (?:fala|diz)|que (?:o pessoal|a gente|o povo|a vizinha|meu [a-z]+|minha [a-z]+) .*|tipo .*))+$");
    private static final Pattern POINTS = Pattern.compile("(?:o que|oque|oq|que|q) (?:e|eh|significa|quer dizer|seria|vem a ser) (?:isso|isto|esse negocio|essa coisa)(?: .*)?|(?:isso|esse|essa)(?: [a-z]+)? (?:e|eh|significa) (?:o que|oque|oq|que)");
    private static final Pattern NAMED = Pattern.compile("^.*\\b(?:em|sobre|chamad[oa]|palavra|sigla|termo|tal de|falou de|falaram de|ouvi|li)\\s+([\\p{L}\\d][\\p{L}\\d -]{2,40})$");

    /** Shorter forms of the question, best first; empty when there is nothing safe to leave out. */
    public static List<String> of(String original) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (original == null || original.length() > 260) return new ArrayList<>();
        List<String> kept = new ArrayList<>();
        boolean cut = false;
        String before = null;
        for (String c : original.split("(?:[,;:!?…]|\\.(?!\\d))+(?!\\d)\\s*")) {
            String clause = c.trim();
            if (clause.isEmpty()) continue;
            String f = Text.foldSameLength(clause);
            if (POINTS.matcher(f.trim()).matches() && before != null) {
                Matcher n = NAMED.matcher(before);
                if (n.matches()) { out.add("o que é " + n.group(1).trim()); return new ArrayList<>(out); }
            }
            boolean asks = ASKS.matcher(f).matches();
            if (!asks && CHATTER.matcher(f).matches() || asks && kept.size() > 0 && CHATTER.matcher(f).matches() && !f.matches("(?:e )?" + ASK + " .*")) cut = true;
            else kept.add(clause);
            before = clause;
        }
        if (kept.size() == 1 || !cut && kept.size() > 1) {
            String q = kept.size() == 1 ? kept.get(0) : String.join(", ", kept), s = trim(q);
            if (cut) out.add(q);
            if (!s.equals(q) || cut) out.add(s);
        } else if (cut) for (String k : kept) if (ASKS.matcher(Text.foldSameLength(k)).matches()) { out.add(trim(k)); break; }
        out.removeIf(q -> Text.words(q).size() < 2 || q.equalsIgnoreCase(original.trim()));
        return new ArrayList<>(out);
    }

    private static String trim(String q) {
        String f = Text.foldSameLength(q);
        Matcher l = LEAD.matcher(f);
        if (l.find() && l.end() < q.length()) { q = q.substring(l.end()); f = Text.foldSameLength(q); }
        Matcher t = TAIL.matcher(f);
        if (t.find() && t.start() > 5) q = q.substring(0, t.start());
        return q.trim();
    }
}
