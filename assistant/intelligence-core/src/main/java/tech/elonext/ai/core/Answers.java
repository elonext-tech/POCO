package tech.elonext.ai.core;

import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.knowledge.Sources;
import tech.elonext.ai.knowledge.packs.KnowledgePacks;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Pattern;

/**
 * What the person reads when the answer does not come from the language model (IA PRO, módulo 14): an explanation taken
 * from a source, or an honest "I could not" with something useful to do next. Memory, heat, engines and models are never
 * the subject here; those reasons travel in {@link Response#engineStats} and are read in Diagnóstico.
 */
public final class Answers {
    private Answers() {}

    /** Why no answer could be written, for choosing the words (the technical reason goes to the diagnostics). */
    public enum Unable { NO_MODEL, HOT, BUSY, FAILED }

    /** The answer built from the best source: a topic that answers by itself, or the passage closest to the question. */
    public static String fromEvidence(String question, List<Evidence> evidence) {
        Evidence e = evidence.get(0);
        List<Sources.Conflict> conflicts = evidence.size() < 2 ? Collections.<Sources.Conflict>emptyList() : Sources.conflicts(question, evidence);
        if (!conflicts.isEmpty()) return Sources.describe(conflicts);
        if ("pacote:tema".equals(e.via)) {
            if (e.direct) return e.text;
            if (evidence.size() == 2 && "pacote:tema".equals(evidence.get(1).via) && tech.elonext.ai.knowledge.packs.QueryPlan.sides(Text.fold(question)) != null)
                return "Não tenho uma comparação pronta, mas sei dos dois.\n\n" + e.title + ": " + e.text + "\n\n" + evidence.get(1).title + ": " + evidence.get(1).text;
            StringBuilder b = new StringBuilder("Não tenho exatamente isso, mas sei sobre \"").append(e.title).append("\":\n\n").append(e.text);
            for (int i = 1; i < evidence.size() && i < 2; i++)
                if ("pacote:tema".equals(evidence.get(i).via)) b.append("\n\nTambém sei sobre \"").append(evidence.get(i).title).append("\".");
            return b.toString();
        }
        return passage(question, strip(e), 700) + "\n\nFonte: " + e.citation() + ".";
    }

    /** The stored passage without the article title and section that the index puts in front of it. */
    static String strip(Evidence e) {
        return e.fromPack() ? tech.elonext.ai.knowledge.packs.PackBuilder.body(e.title, e.heading, e.text) : e.text;
    }

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?…])\\s+(?=[\\p{Lu}\\p{N}\"«])");

    /**
     * Whole sentences up to max characters. When the passage is longer, the sentences that share more words with the
     * question are kept, in their order, so the relevant part is not cut off.
     */
    public static String passage(String question, String text, int max) {
        String t = text.trim();
        if (t.length() <= max) return t;
        String[] s = SENTENCE.split(t);
        if (s.length < 2) return Text.clip(t, max);
        Set<String> q = new HashSet<>();
        for (String w : KnowledgePacks.queryTerms(question)) q.add(w.replace("*", ""));
        double[] score = new double[s.length];
        Integer[] order = new Integer[s.length];
        for (int i = 0; i < s.length; i++) {
            order[i] = i;
            for (String w : new HashSet<>(Text.words(s[i]))) for (String k : q) if (w.startsWith(k)) { score[i]++; break; }
            if (i == 0) score[i] += 0.5;   // the opening sentence usually says what the subject is
        }
        Arrays.sort(order, (a, b) -> score[a] != score[b] ? Double.compare(score[b], score[a]) : a - b);
        TreeSet<Integer> keep = new TreeSet<>();
        int used = 0;
        for (int i : order) if (used + s[i].length() + 1 <= max) { keep.add(i); used += s[i].length() + 1; }
        if (keep.isEmpty()) return Text.clip(s[order[0]], max);
        StringBuilder b = new StringBuilder();
        int last = -1;
        for (int i : keep) { if (b.length() > 0) b.append(i == last + 1 ? " " : " […] "); b.append(s[i]); last = i; }
        return b.toString();
    }

    private static final String STAYS = " Comandos, contas, lembretes e memórias continuam funcionando no celular.";

    /** A question nothing on the phone answers: what the central has to do with it, and what still works without it. */
    public static String depends(tech.elonext.ai.knowledge.CentralSource.Reach reach) {
        switch (reach) {
            case OFF: return "Essa pergunta depende da NEXUS, a central do ELONEXT. Conecte à NEXUS em Ajustes e pergunte de novo." + STAYS;
            case UNREACHABLE: return "Essa pergunta depende da NEXUS, e não consegui falar com ela agora. Confira a internet e pergunte de novo daqui a pouco." + STAYS;
            case SUSPENDED: return SUSPENDED + STAYS;
            default: return "A NEXUS não encontrou uma resposta confiável para isso. Tente perguntar de outro jeito." + STAYS;
        }
    }

    private static final String SUSPENDED = "O acesso da sua conta à NEXUS está suspenso. Fale com o suporte.";

    /** The same for a request: conversation, translation and writing are done by the central. */
    public static String needs(tech.elonext.ai.knowledge.CentralSource.Reach reach) {
        switch (reach) {
            case OFF: return "Ainda não consigo fazer isso sozinho. Conversa, tradução e textos dependem da NEXUS, a central do ELONEXT. Conecte à NEXUS em Ajustes e peça de novo." + STAYS;
            case UNREACHABLE: return "Isso depende da NEXUS, e não consegui falar com ela agora. Confira a internet e peça de novo daqui a pouco." + STAYS;
            case SUSPENDED: return SUSPENDED + STAYS;
            default: return "A NEXUS não conseguiu fazer isso agora. Peça de outro jeito ou tente de novo daqui a pouco." + STAYS;
        }
    }

    /** The question has a number or a secret of somebody, so it was not sent. */
    public static final String KEPT = "Essa pergunta tem um dado pessoal, então ela não sai do celular, e aqui eu não tenho a resposta. Pergunte de novo sem esse dado.";

    /** An honest "not now", said once, with what works meanwhile. */
    public static String unable(Unable why, boolean question) {
        switch (why) {
            case NO_MODEL:
                return (question ? "Não sei responder isso." : "Ainda não consigo fazer isso.") + STAYS;
            case HOT:
                return "O celular está quente, então prefiro não forçar agora. Pergunte de novo quando ele esfriar um pouco; contas, lembretes e comandos do celular continuam funcionando.";
            case BUSY:
                return (question ? "Não consegui montar uma boa resposta para isso agora." : "Não consegui fazer isso agora.")
                    + " Fechar um jogo ou aplicativo pesado costuma resolver. Contas, lembretes, memórias e comandos do celular continuam funcionando.";
            default:
                return (question ? "Não consegui montar uma boa resposta para isso agora." : "Não consegui terminar isso agora.") + " Pode pedir de novo em instantes?";
        }
    }

    private static final Pattern DOUBT = Pattern.compile("^(?:infelizmente |desculpe |lamento |mas |e |como (?:a |uma )?(?:ia|assistente) )*(?:eu )?(?:nao (?:sei|tenho (?:acesso|informac|dados|certeza|registro|conhecimento)|conheco|posso (?:confirmar|inventar|verificar|prever|afirmar)|ha registro|encontrei|disponho)\\b.*|nao tenho (?:informac|registro)\\w*.*)");
    private static final Pattern EXCUSE = Pattern.compile("^(?:se (?:voce )?(?:souber|tiver|precisar|quiser|desejar|puder)|as (?:regras|informacoes)|as regras|por favor|recomendo (?:verificar|consultar|procurar)|(?:eu )?posso (?:ajudar|tentar|consulta)|minha funcao|meu proposito|isso depende|quer que|gostaria|me avise)\\b.*");
    private static final Pattern PERSONAL = Pattern.compile("\\b(?:eu|meu|minha|meus|minhas|me|mim|comigo|voce|seu|sua|a gente|nosso|nossa)\\b");

    /**
     * An answer that is nothing but "não tenho acesso a…" and excuses becomes one short sentence with the way to get the
     * answer. A text that also says something useful is left as it came. Null when it is not such an answer.
     */
    public static String doubt(String text, String norm, boolean encyclopedia) {
        if (PERSONAL.matcher(norm).find()) return null;
        String[] all = text.replaceAll("[*_\"]", "").trim().split("(?<=[.!?])\\s+|\\n+");
        for (int i = 0; i < all.length; i++) all[i] = Text.fold(all[i]).trim();
        if (all.length == 0 || !DOUBT.matcher(all[0]).matches()) return null;
        for (String x : all) { if (!x.isEmpty() && (!DOUBT.matcher(x).matches() && !EXCUSE.matcher(x).matches() || x.matches(".*\\b(?:mas|porem|geralmente|costuma\\w*|em geral|normalmente)\\b.*"))) return null; }
        return "Isso eu não sei com certeza, e prefiro não chutar." + (encyclopedia ? "" : " Com a NEXUS conectada, em Ajustes, eu procuro a resposta.");
    }

    private static final Pattern OWN_DOCUMENT = Pattern.compile(
        "\\b(?:biblioteca|document[oa]s?|manual|manuais|arquivos?|contratos?|pdf|planilhas?|apostilas?|livros?|meus textos|capitulos?|paginas?|clausulas?)\\b");

    /** The question is about the owner's own documents, so nothing but them may answer it. */
    public static boolean aboutOwnDocuments(String norm) { return OWN_DOCUMENT.matcher(norm).find(); }
}
