package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.rag.Lexical;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Finds the topic of a text pack that a question asks about. The titles and the other questions of each topic are
 * compared with the question by content words (inflection, everyday synonyms and spelling slips allowed). A topic is a
 * direct answer only when the question brings nothing the topic does not cover, so "a cor do céu em Marte" is not
 * answered with the colour of our sky; otherwise it is at most a related passage.
 */
final class Topics {
    private Topics() {}

    /** Words that ask, address or connect, and never decide the topic. */
    private static final Set<String> FRAME = new HashSet<>(Arrays.asList(("a o as os um uma uns umas de do da dos das em no na nos nas ao aos e ou para pra pro por pelo pela com sem que qual quais quem como onde "
        + "quando quanto quantos quanta quantas porque pq ser sao foi era eram esta estou estao estava tem ter tinha ha eu voce vc a gente nos me te se meu minha meus minhas seu sua seus suas isso isto aquilo esse essa este esta "
        + "explica explique explicar fala fale falar conta conte contar diz diga dizer sabe saber sei mostra mostre ensina ensine quero queria gostaria pode poderia posso devo preciso ajuda ajude "
        + "sobre mais muito tao ja nao sim ai agora entao tambem tipo favor assim so mesmo ate faz faco fazem fazer feito feita acontece acontecer ocorre existe existem significa significam quer funciona funcionam serve servem "
        + "chama chamado exatamente resumo resuma definicao defina it elonext jarvis oi ola coisa algo caso eh la vai vou ficar fica ficou tenho resolver leva hoje principais gente ver vejo costuma costumam passa tendo fiz fez alguem levei levou numa num considerado considerada 1 geralmente normalmente aproximadamente todo todos toda todas total tiver tivesse teve nenhum nenhuma algum alguma feitas feitos bem").split(" ")));

    /** Words so common in questions that sharing only them does not make a topic related ("maior … do mundo"). */
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(("maior menor melhor pior mundo brasil brasileiro brasileira tempo dura durar dia dias ano anos primeiro primeira segundo segunda prazo pagar tomar usar "
        + "trocar tirar presidente diferenca cor pais cidade estado valor preco ganhou quer nome numero causa carro celular comida agua acesa capital capitais moeda sigla casa luz acende acendeu acender").split(" ")));
    /** Asking for a price is asking for something no topic states, unless its own questions say so. */
    private static final Set<String> PRICE = new HashSet<>(Arrays.asList("custa custam custar preco precos cotacao caro barato comprar".split(" ")));

    /** "minha mãe está com febre" asks about fever, whoever has it. */
    private static final java.util.regex.Pattern MY_FAMILY = java.util.regex.Pattern.compile("\\b(?:meu|minha) (?:mae|pai|filh[oa]|avo|vo|marido|esposa|mulher|namorad[oa]|irmao|irma|tio|tia|amig[oa]|vizinh[oa]|sogr[oa])(?= (?:esta|ta|estava|com|tem|teve|foi|caiu|desmaiou|engasgou|levou|comeu|bebeu|cortou|queimou)\\b)");

    /** "neném de 8 meses": in the first year the topics speak of the baby, and say from which age something is allowed. */
    private static final java.util.regex.Pattern BABY_MONTHS = java.util.regex.Pattern.compile("\\b(bebe|nenem|nene|crianca) (?:de |com )(?:[1-9]|1[01]) m(?:es|eses)\\b");

    static List<String> content(String s) {
        List<String> out = new ArrayList<>();
        for (String w : Text.words(BABY_MONTHS.matcher(MY_FAMILY.matcher(Text.fold(s)).replaceAll(" ")).replaceAll("$1").replaceAll("(?iu)wi-fi", "wifi").replaceAll("(?iu)\\b(?:em )?que ano\\b|^(?:o |qual o )?ano (?=d[aeo] )", "quando ").replaceAll("\\bmais ou menos\\b|\\bno dia a dia\\b", " "))) if (!FRAME.contains(w) && !out.contains(w)) out.add(w);
        return out;
    }

    /** How well one way of asking matches the question: shared words over both sides (F1), 0..1. */
    private static double f1(List<String> q, List<String> form) {
        if (q.isEmpty() || form.isEmpty()) return 0;
        int inQ = 0, inF = 0;
        for (String w : q) if (has(form, w)) inQ++;
        for (String w : form) if (has(q, w)) inF++;
        double r = inQ / (double) q.size(), p = inF / (double) form.size();
        return r + p == 0 ? 0 : 2 * r * p / (r + p);
    }

    static boolean has(List<String> words, String w) {
        String k = root(w);
        List<String> syn = QueryPlan.synonyms(w);
        for (String x : words) if (root(x).equals(k) || syn.contains(x)) return true;
        return false;
    }

    /** "fininha" is "fina"; "farinha" and "galinha" are words of their own. */
    private static final java.util.regex.Pattern DIMINUTIVE = java.util.regex.Pattern.compile("[a-z]{3,}inh[ao]s?");
    private static final Set<String> NOT_DIMINUTIVE = new HashSet<>(Arrays.asList(("galinha galinhas cozinha cozinhas farinha farinhas vizinha vizinho vizinhos vizinhas rainha rainhas marinha marinho marinhos campainha campainhas sardinha sardinhas "
        + "caminho caminhos carinho espinho espinhos espinha espinhas golfinho golfinhos passarinho passarinhos padrinho madrinha andorinha andorinhas joaninha joaninhas ladainha pelourinho cavaquinho escrivaninha doninha gracinha sozinho sozinha "
        + "tainha bainha neguinho fuinha murinho chapinha amarelinha camisinha calcinha pontinho carrinho quentinha marmitinha figurinha figurinhas mindinho azinha").split(" ")));

    /** The comparison key with the infinitive ending dropped too: "começa" and "começar", "salvo" and "salvar". */
    private static String root(String w) {
        String s = QueryPlan.stem(DIMINUTIVE.matcher(w).matches() && !NOT_DIMINUTIVE.contains(w) ? w.replaceAll("inh([ao])s?$", "$1") : w);
        return s.length() > 5 && s.matches(".*[aei]r") ? s.substring(0, s.length() - 2) : s;
    }

    /** What "quantos …" counts in the question ("litros" in "quantos litros tem uma caixa d'água"), or null. */
    private static final java.util.regex.Pattern COUNTED = java.util.regex.Pattern.compile("\\bquant[oa]s ([a-z]{3,})");

    static final class Match {
        final long article; final double score; final boolean direct; final String domain, title;
        Match(long a, double s, boolean d, String dom, String t) { article = a; score = s; direct = d; domain = dom; title = t; }
    }

    private static final java.util.regex.Pattern PRICE_ASKED = java.util.regex.Pattern.compile(" quant[oa]s? (?:[a-z]+ )?(?:esta|estao|ta|custa|custam|sai) ");
    private static final String[] ASKERS = {"quem", "quando", "onde"};

    /** "quem", "quando" (or "em que ano") and "onde" ask for one fact: a topic answers them only if it says it answers them. */
    private static String asker(String fold) {
        String t = " " + fold + " ";
        if (t.contains(" em que ano ") || t.contains(" que ano ") || t.matches(" (?:o |qual o )?ano d[aeo] .*")) return "quando";
        if (PRICE_ASKED.matcher(t).find()) return "agora";   // a price or a reading of this moment, which no text knows
        for (String a : ASKERS) if (t.contains(" " + a + " ")) return a;
        return null;
    }

    static List<Match> find(KnowledgePacks.Pack p, String question, int k) {
        List<String> asked = content(question);
        if (asked.isEmpty()) return Collections.emptyList();
        List<String> q = new ArrayList<>();
        for (String w : asked) { String c = QueryPlan.correct(w, p.vocabulary()); if (!q.contains(c == null ? w : c)) q.add(c == null ? w : c); }
        String fold = Text.fold(question);
        String asker = asker(fold);
        java.util.regex.Matcher cm = COUNTED.matcher(fold);
        String counted = cm.find() ? cm.group(1) : null;
        // Candidates: any topic with any of the words or their synonyms; the scoring below decides.
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        for (String w : q) { terms.addAll(Lexical.terms(w)); for (String s : QueryPlan.synonyms(w)) if (s.indexOf(' ') < 0) terms.addAll(Lexical.terms(s)); }
        if (terms.isEmpty()) terms.addAll(q);
        List<Match> out = new ArrayList<>();
        for (Lexical.Hit h : Lexical.searchExpr(p.db, "chunk_fts", String.join(" OR ", terms), 60)) {
            Db.Row r = p.db.first("SELECT c.article, c.body, a.title, t.aliases, t.domain FROM chunks c JOIN articles a ON a.id = c.article JOIN topics t ON t.article = c.article WHERE c.id = ?", h.id);
            if (r == null) continue;
            long article = r.num("article");
            boolean seen = false;
            for (Match m : out) seen |= m.article == article;
            if (seen) continue;
            double best = 0;
            boolean askerKnown = asker == null;
            List<String> all = new ArrayList<>();
            String title = r.str("title");
            for (String form : (title + ";" + r.str("aliases")).split(";")) {
                List<String> f = content(form);
                all.addAll(f);
                double s = f1(q, f);
                best = Math.max(best, s);
                if (!askerKnown && (s >= 0.4 && asker.equals(asker(Text.fold(form))) || s >= 0.99 && asker.equals("quem"))) askerKnown = true;
            }
            int covered = 0;
            boolean strong = false, inBody = true;
            List<String> body = null;
            for (String w : q) {
                if (has(all, w)) { covered++; strong |= !COMMON.contains(w); continue; }
                if (PRICE.contains(w) || w.equals(counted) || !w.equals("brasil") && tech.elonext.ai.knowledge.FactTables.isPlace(w)) { inBody = false; continue; }
                if (body == null) body = text(p, article);
                inBody &= has(body, w);   // what the question adds must at least be in the text of the topic
            }
            double recall = covered / (double) q.size();
            boolean number = false;   // a year or quantity the topic never mentions asks for something else
            for (String w : q) number |= Character.isDigit(w.charAt(0)) && !has(all, w);
            boolean direct = askerKnown && !number && best >= 0.6 && (strong || recall >= 0.99 && q.size() > 1 || best >= 0.99) && (recall >= 0.99 || q.size() >= 3 && recall >= 0.6 && inBody);
            double score = best + 0.25 * recall + (direct ? 1 : 0);
            if (direct || strong && best >= 0.5 && recall >= 0.6) out.add(new Match(article, score, direct, r.str("domain"), title));
        }
        out.sort((a, b) -> Double.compare(b.score, a.score));
        return out.size() > k ? new ArrayList<>(out.subList(0, k)) : out;
    }

    private static List<String> text(KnowledgePacks.Pack p, long article) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : p.db.query("SELECT body FROM chunks WHERE article = ?", article))
            try { for (String w : Text.words(PackBuilder.inflate(r.blob("body")))) if (!FRAME.contains(w)) out.add(w); } catch (java.io.IOException ignored) { }
        return out;
    }

    static Evidence evidence(KnowledgePacks.Pack p, Match m) throws java.io.IOException {
        StringBuilder b = new StringBuilder();
        long first = 0;
        for (Db.Row r : p.db.query("SELECT id, heading, body FROM chunks WHERE article = ? ORDER BY ord", m.article)) {
            if (first == 0) first = r.num("id");
            b.append(b.length() == 0 ? "" : "\n\n").append(PackBuilder.body(m.title, r.str("heading"), PackBuilder.inflate(r.blob("body"))));
        }
        Evidence e = Evidence.fromPack(first, m.title, null, b.toString(), m.score, "pacote:tema", p.title, p.snapshot, p.license);
        e.coverage = Math.min(1, m.score);
        e.direct = m.direct;
        e.domain = m.domain;
        return e;
    }
}
