package tech.elonext.ai.reasoning;

import tech.elonext.ai.context.ContextEngine;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/**
 * Causal reasoning over what the owner stated, in Portuguese, without the model (capability 15): "se chover, a rua
 * fica molhada", "o calor causa dilatação", "X provoca Y", "quando X, Y", "Y porque X". Each statement is an edge
 * cause → effect; the statements of this message and of the earlier user turns of the session form the graph.
 * Answers "o que acontece se X?" (forward, up to {@link #MAX_STEPS} steps, the chain shown), "por que Y?" and
 * "o que causa Y?" (backward), "X causa Y?", and refuses "se não X, então não Y?" (denying the antecedent).
 * "X e Y acontecem juntos" is kept as a correlation, never as a cause. With no known relation the answer is that
 * the cause is not known: nothing is invented. Text that is not about causes returns null for the rest of the system.
 */
public final class CausalReasoner {
    private CausalReasoner() {}

    public static final int MAX_STEPS = 4;
    private static final int MAX_NODES = 200;

    /** Folded (no accents, for matching) and display (accents kept) text of the same length, cut together. */
    static final class Span {
        final String f, d;
        Span(String f, String d) { this.f = f; this.d = d; }
        Span sub(int a, int b) { return new Span(f.substring(a, b), d.substring(a, b)); }
        Span sub(int a) { return sub(a, f.length()); }
        Span cat(Span o) { return new Span(f + o.f, d + o.d); }
        Span trim() {
            int a = 0, b = f.length();
            while (a < b && " ,".indexOf(f.charAt(a)) >= 0) a++;
            while (b > a && " ,".indexOf(f.charAt(b - 1)) >= 0) b--;
            return sub(a, b);
        }
        /** Removes a leading match of the regex (on the folded text). */
        Span strip(Pattern p) {
            Span s = this;
            for (Matcher m = p.matcher(s.f); m.find() && m.end() > 0; m = p.matcher(s.f)) s = s.sub(m.end()).trim();
            return s;
        }
    }

    static Span prep(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        StringBuilder f = new StringBuilder(), d = new StringBuilder();
        for (int i = 0; i < low.length(); i++) {
            char c = low.charAt(i);
            char fc;
            if (Character.isLetterOrDigit(c)) {
                String n = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
                fc = n.isEmpty() ? c : n.charAt(0);
            } else if (".,;?!".indexOf(c) >= 0) fc = c;
            else { c = ' '; fc = ' '; }
            if (c == ' ' && (f.length() == 0 || f.charAt(f.length() - 1) == ' ')) continue;
            if (".,;?!".indexOf(c) >= 0 && f.length() > 0 && f.charAt(f.length() - 1) == ' ') { f.setLength(f.length() - 1); d.setLength(d.length() - 1); }
            f.append(fc); d.append(c);
        }
        return new Span(f.toString(), d.toString()).trim();
    }

    private static final Set<String> STOP = new HashSet<>(Arrays.asList(
        "o", "a", "os", "as", "um", "uma", "uns", "umas", "de", "do", "da", "dos", "das", "no", "na", "nos", "nas", "em",
        "e", "eh", "fica", "ficam", "ficar", "fique", "ficou", "esta", "estao", "estar", "estiver", "ser", "sao", "sera",
        "vai", "vao", "que", "se", "quando", "entao", "isso", "isto", "essa", "esse", "muito", "muita", "mais", "bem",
        "tambem", "eu", "me", "voce", "ja", "quem", "ha", "haver", "houver", "existe", "existem", "tem", "ter", "tiver",
        "acontece", "acontecem", "ocorre", "ocorrem", "surge", "surgem", "aparece", "aparecem", "por", "pelo", "pela", "com", "ao", "aos"));

    /** Content stems of a span: stopwords out, 5-letter prefixes, "nao" kept apart as the negation flag. */
    static Set<String> stems(String folded) {
        Set<String> out = new TreeSet<>();
        for (String w : folded.split("[^a-z0-9]+")) {
            if (w.isEmpty() || STOP.contains(w) || w.equals("nao")) continue;
            String s = w.length() > 5 ? w.substring(0, 5) : w;
            if (s.startsWith("chuv")) s = "chove";   // chuva / chover
            out.add(s);
        }
        return out;
    }

    static boolean negated(String folded) { return (" " + folded + " ").contains(" nao "); }

    /** The causal graph: nodes keyed by stems and negation, edges cause → effect, correlations kept apart. */
    static final class Graph {
        final List<String> labels = new ArrayList<>();
        final List<Set<String>> keys = new ArrayList<>();
        final List<Boolean> neg = new ArrayList<>();
        final Map<Integer, Set<Integer>> out = new HashMap<>(), in = new HashMap<>();
        final Set<Long> corr = new HashSet<>();

        int node(Span s) {
            Set<String> k = stems(s.f);
            boolean n = negated(s.f);
            for (int i = 0; i < keys.size(); i++) if (keys.get(i).equals(k) && neg.get(i) == n) return i;
            if (labels.size() >= MAX_NODES) return -1;
            labels.add(s.d); keys.add(k); neg.add(n);
            return labels.size() - 1;
        }
        void cause(Span c, Span e) {
            int a = node(c), b = node(e);
            if (a < 0 || b < 0 || a == b) return;
            out.computeIfAbsent(a, x -> new LinkedHashSet<>()).add(b);
            in.computeIfAbsent(b, x -> new LinkedHashSet<>()).add(a);
        }
        void correlate(Span x, Span y) {
            int a = node(x), b = node(y);
            if (a >= 0 && b >= 0 && a != b) corr.add(pair(a, b));
        }
        static long pair(int a, int b) { return Math.min(a, b) * 100_000L + Math.max(a, b); }

        /** Best nodes for a phrase: same stems, else one stem set inside the other (largest overlap). */
        List<Integer> find(Span q) {
            Set<String> k = stems(q.f);
            boolean n = negated(q.f);
            List<Integer> best = new ArrayList<>();
            if (k.isEmpty()) return best;
            int top = 0;
            for (int i = 0; i < keys.size(); i++) {
                if (neg.get(i) != n) continue;
                Set<String> nk = keys.get(i);
                int score;
                if (nk.equals(k)) score = 1000;
                else if (nk.containsAll(k) || k.containsAll(nk)) { Set<String> both = new HashSet<>(nk); both.retainAll(k); score = both.size(); }
                else continue;
                if (score > top) { top = score; best.clear(); }
                if (score == top) best.add(i);
            }
            return best;
        }

        /** Breadth-first chains from start along out (forward) or in (backward) edges, at most maxSteps edges. */
        List<List<Integer>> chains(int start, boolean forward, int maxSteps, boolean[] truncated) {
            Map<Integer, Set<Integer>> g = forward ? out : in;
            Map<Integer, Integer> parent = new LinkedHashMap<>(), depth = new HashMap<>();
            Deque<Integer> queue = new ArrayDeque<>();
            parent.put(start, null); depth.put(start, 0); queue.add(start);
            Set<Integer> parents = new HashSet<>();
            while (!queue.isEmpty()) {
                int x = queue.poll();
                for (int y : g.getOrDefault(x, Collections.<Integer>emptySet())) {
                    if (parent.containsKey(y)) continue;
                    if (depth.get(x) >= maxSteps) { truncated[0] = true; continue; }
                    parent.put(y, x); depth.put(y, depth.get(x) + 1); parents.add(x); queue.add(y);
                }
            }
            List<List<Integer>> result = new ArrayList<>();
            for (int end : parent.keySet()) {
                if (end == start || parents.contains(end)) continue;
                LinkedList<Integer> path = new LinkedList<>();
                for (Integer x = end; x != null; x = parent.get(x)) path.addFirst(x);
                if (!forward) Collections.reverse(path);
                result.add(path);
            }
            return result;
        }

        List<Integer> path(int a, int b) {
            Map<Integer, Integer> parent = new HashMap<>();
            Deque<Integer> queue = new ArrayDeque<>(); queue.add(a); parent.put(a, null);
            while (!queue.isEmpty()) {
                int x = queue.poll();
                if (x == b) break;
                for (int y : out.getOrDefault(x, Collections.<Integer>emptySet())) if (!parent.containsKey(y)) { parent.put(y, x); queue.add(y); }
            }
            if (!parent.containsKey(b) || a == b) return null;
            LinkedList<Integer> p = new LinkedList<>();
            for (Integer x = b; x != null; x = parent.get(x)) p.addFirst(x);
            return p;
        }

        String show(List<Integer> chain) {
            StringBuilder s = new StringBuilder();
            for (int x : chain) { if (s.length() > 0) s.append(" → "); s.append(labels.get(x)); }
            return s.toString();
        }

        List<Integer> correlated(int a) {
            List<Integer> r = new ArrayList<>();
            for (int i = 0; i < labels.size(); i++) if (i != a && corr.contains(pair(a, i))) r.add(i);
            return r;
        }
    }

    private static final Pattern LEAD = Pattern.compile("^(?:e|mas|entao|tambem|sabendo que|ai|ok|certo)\\b,? ?");
    private static final Pattern COMMAND = Pattern.compile("\\b(?:me|te|nos) (?:lembr|avis|cham|mand|lig|envi|mostr)|\\b(?:lembra|lembre|avisa|avise|liga|ligue|abre|abra|manda|mande|envia|envie|toca|toque|desliga|desligue|chama|chame|coloca|coloque|cria|crie|marca|marque|agenda|agende|mostra|mostre|pesquisa|pesquise)\\b");
    private static final Pattern QUESTION_START = Pattern.compile("^(?:o que|oque|por que|porque|pq|qual|quais|quem|como|sera que|por qual) ");
    private static final String VERBS = "causa|causam|causou|provoca|provocam|provocou|gera|geram|produz|produzem|leva a|levam a|leva ao|levam ao|resulta em|resultam em|faz com que|fazem com que|da origem a|acarreta|acarretam|ocasiona|ocasionam";
    private static final Pattern EXPLICIT = Pattern.compile("^(.+?) (?:" + VERBS + ") (.+)$");
    private static final Pattern PASSIVE = Pattern.compile("^(.+?) (?:e|sao|foi|foram) (?:causad|provocad|gerad)[oa]s? (?:por|pel[oa]s?) (.+)$");
    private static final Pattern BECAUSE = Pattern.compile("^(.+?),? (?:porque|pois|por causa d(?:e|o|a|os|as)) (.+)$");
    private static final Pattern CORRELATION = Pattern.compile("^(.+?) e (.+?) (?:(?:acontecem|ocorrem|aparecem|andam|vem|surgem|sobem|caem|crescem|aumentam) juntos|(?:estao|sao|andam) (?:correlacionad|relacionad|associad)[oa]s)$");
    private static final Pattern CONDITIONAL = Pattern.compile("^(?:se|quando|sempre que|toda vez que|caso) (.+)$");
    private static final Set<String> SPLIT = new HashSet<>(Arrays.asList(
        "o", "a", "os", "as", "eu", "ele", "ela", "eles", "elas", "voce", "tudo", "entao", "isso", "ninguem", "alguem", "todo", "toda", "todos", "todas", "meu", "minha", "seu", "sua"));

    private static final Pattern Q_FALLACY = Pattern.compile("^se nao (.+)$");
    private static final Pattern Q_FORWARD = Pattern.compile("^(?:o que|oque|que) (?:acontece|aconteceria|acontecera|vai acontecer|ocorre|ocorreria|aconteceu) (?:se|quando|caso|com) (.+)$");
    private static final Pattern Q_BACKWARD = Pattern.compile("^(?:por que|porque|pq|por qual motivo|por qual razao|qual (?:e )?(?:a )?(?:causa|razao|motivo) (?:de|do|da|dos|das|para)|o que (?:causa|causou|provoca|provocou|leva a|faz)|que (?:causa|provoca)) (.+)$");
    private static final Pattern ENTAO = Pattern.compile("^entao ");

    /** "se X Y": at the comma, else before the first article or pronoun after X's first word. */
    static Span[] splitConditional(Span rest) {
        int comma = rest.f.indexOf(',');
        Span x, y;
        if (comma > 0) { x = rest.sub(0, comma).trim(); y = rest.sub(comma + 1).trim(); }
        else {
            int cut = -1, pos = 0, index = 0;
            for (String w : rest.f.split(" ")) {
                if (index > 0 && SPLIT.contains(w)) { cut = pos; break; }
                pos += w.length() + 1; index++;
            }
            if (cut <= 0) return null;
            x = rest.sub(0, cut).trim(); y = rest.sub(cut).trim();
        }
        y = y.strip(ENTAO);
        return x.f.isEmpty() || y.f.isEmpty() ? null : new Span[] {x, y};
    }

    /** One parsed sentence. kind: 'c' cause (a → b), 'r' correlation; explicit when said with a causal verb. */
    static final class Statement {
        final char kind; final Span a, b; final boolean explicit;
        Statement(char kind, Span a, Span b, boolean explicit) { this.kind = kind; this.a = a; this.b = b; this.explicit = explicit; }
    }

    static Statement statement(Span s) {
        if (COMMAND.matcher(s.f).find()) return null;
        Matcher m;
        Statement st = null;
        if ((m = CORRELATION.matcher(s.f)).matches()) st = new Statement('r', s.sub(m.start(1), m.end(1)), s.sub(m.start(2), m.end(2)), true);
        else if ((m = PASSIVE.matcher(s.f)).matches()) st = new Statement('c', s.sub(m.start(2), m.end(2)), s.sub(m.start(1), m.end(1)), true);
        else if ((m = EXPLICIT.matcher(s.f)).matches()) st = new Statement('c', s.sub(m.start(1), m.end(1)), s.sub(m.start(2), m.end(2)), true);
        else if ((m = BECAUSE.matcher(s.f)).matches()) st = new Statement('c', s.sub(m.start(2), m.end(2)), s.sub(m.start(1), m.end(1)), false);
        else if ((m = CONDITIONAL.matcher(s.f)).matches()) {
            Span[] xy = splitConditional(s.sub(m.start(1), m.end(1)));
            if (xy != null) st = new Statement('c', xy[0], xy[1], false);
        }
        if (st == null) return null;
        Span a = st.a.trim(), b = st.b.trim();
        if (stems(a.f).isEmpty() || stems(b.f).isEmpty()) return null;
        return new Statement(st.kind, a, b, st.explicit);
    }

    /** Sentences of a text, each with whether it is a question. */
    static List<Object[]> sentences(String text) {
        Span all = prep(text);
        List<Object[]> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= all.f.length(); i++) {
            char c = i < all.f.length() ? all.f.charAt(i) : '.';
            if (".;!?".indexOf(c) < 0) continue;
            Span s = all.sub(start, i).trim().strip(LEAD);
            start = i + 1;
            if (s.f.isEmpty()) continue;
            boolean q = c == '?' || QUESTION_START.matcher(s.f + " ").find();
            out.add(new Object[] {s, q});
        }
        return out;
    }

    static void add(Graph g, Statement st) {
        if (st.kind == 'r') g.correlate(st.a, st.b); else g.cause(st.a, st.b);
    }

    /** Answers a causal question or acknowledges causal statements of this message alone; null otherwise. */
    public static String answer(String original) { return answer(original, Collections.<String>emptyList()); }

    /** Same, with the earlier user turns of the session (oldest first) as further statements. */
    public static String answerAfter(String original, List<ContextEngine.Turn> turns) {
        List<String> earlier = new ArrayList<>();
        for (ContextEngine.Turn t : turns) if ("user".equals(t.role)) earlier.add(t.text);
        return answer(original, earlier);
    }

    public static String answer(String original, List<String> earlier) {
        if (original == null || original.trim().isEmpty()) return null;
        Graph g = new Graph();
        for (String t : earlier) {
            if (t == null) continue;
            for (Object[] s : sentences(t)) {
                if ((Boolean) s[1]) continue;
                Statement st = statement((Span) s[0]);
                if (st != null) add(g, st);
            }
        }
        List<Statement> local = new ArrayList<>();
        Span question = null;
        int other = 0;
        for (Object[] s : sentences(original)) {
            Span span = (Span) s[0];
            if ((Boolean) s[1]) { question = span; continue; }
            Statement st = statement(span);
            if (st == null) { other++; continue; }
            local.add(st);
            add(g, st);
        }
        if (question != null) return resolve(g, question, !local.isEmpty());
        if (local.isEmpty() || other > 0) return null;
        boolean explicit = false;
        for (Statement st : local) explicit |= st.explicit;
        if (!explicit) return null;   // "se…" and "porque…" alone are often orders or remarks: learned, not answered
        List<String> parts = new ArrayList<>();
        for (Statement st : local)
            parts.add(st.kind == 'r'
                ? st.a.d + " e " + st.b.d + " acontecem juntos (correlação, não causa: não concluo que um provoque o outro)"
                : st.a.d + " → " + st.b.d);
        return "Anotei: " + String.join("; ", parts) + ". Pode perguntar \"o que acontece se…\" ou \"por que…\".";
    }

    static String resolve(Graph g, Span q, boolean local) {
        q = q.strip(LEAD);
        Matcher m;
        if ((m = Q_FALLACY.matcher(q.f)).matches()) {
            Span[] xy = splitConditional(q.sub(m.start(1), m.end(1)));
            if (xy == null) return null;
            Span y = xy[1];
            int n = (" " + y.f + " ").indexOf(" nao ");
            if (n < 0) return null;
            y = y.sub(0, n).cat(y.sub(Math.min(y.f.length(), n + 4))).trim();
            return fallacy(g, xy[0], y, local || q.f.contains(" entao "));
        }
        if ((m = Q_FORWARD.matcher(q.f)).matches()) return forward(g, q.sub(m.start(1), m.end(1)), local);
        if ((m = Q_BACKWARD.matcher(q.f)).matches()) return backward(g, q.sub(m.start(1), m.end(1)), local);
        if ((m = EXPLICIT.matcher(q.f)).matches()) {
            Span x = q.sub(m.start(1), m.end(1)), y = q.sub(m.start(2), m.end(2));
            if (stems(x.f).isEmpty() || stems(y.f).isEmpty()) return null;
            return yesNo(g, x, y, local);
        }
        return null;
    }

    static String forward(Graph g, Span x, boolean local) {
        List<Integer> starts = g.find(x);
        if (starts.isEmpty()) return local ? "Não sei o que acontece se " + x.d + ": você não me contou nenhuma relação causal com isso." : null;
        List<String> chains = new ArrayList<>();
        boolean[] cut = new boolean[1];
        for (int s : starts) for (List<Integer> c : g.chains(s, true, MAX_STEPS, cut)) chains.add(g.show(c) + steps(c));
        if (chains.isEmpty()) return "Não sei o que acontece se " + g.labels.get(starts.get(0)) + ": você não me contou nenhuma consequência disso.";
        return "Pelo que você me disse: " + String.join("; ", chains) + "." + (cut[0] ? " Parei em " + MAX_STEPS + " passos." : "");
    }

    static String backward(Graph g, Span y, boolean local) {
        List<Integer> targets = g.find(y);
        if (targets.isEmpty()) return local ? "Não sei a causa de \"" + y.d + "\": você não me contou nada que leve a isso." : null;
        List<String> chains = new ArrayList<>();
        boolean[] cut = new boolean[1];
        for (int t : targets) for (List<Integer> c : g.chains(t, false, MAX_STEPS, cut)) chains.add(g.show(c) + steps(c));
        if (!chains.isEmpty())
            return "Pelo que você me disse: " + String.join("; ", chains) + "." + (cut[0] ? " Parei em " + MAX_STEPS + " passos." : "");
        StringBuilder s = new StringBuilder("Não sei a causa de \"" + g.labels.get(targets.get(0)) + "\": você não me contou nada que leve a isso.");
        for (int t : targets)
            for (int c : g.correlated(t))
                s.append(" Você disse que ").append(g.labels.get(c)).append(" e ").append(g.labels.get(t))
                 .append(" acontecem juntos, mas correlação não é causa: isso não mostra que um provoque o outro.");
        return s.toString();
    }

    static String yesNo(Graph g, Span x, Span y, boolean local) {
        List<Integer> as = g.find(x), bs = g.find(y);
        if (as.isEmpty() && bs.isEmpty() && !local) return null;
        String xl = as.isEmpty() ? x.d : g.labels.get(as.get(0)), yl = bs.isEmpty() ? y.d : g.labels.get(bs.get(0));
        for (int a : as) for (int b : bs) {
            List<Integer> p = g.path(a, b);
            if (p != null) return "Sim, pelo que você me disse: " + g.show(p) + steps(p) + ".";
        }
        for (int a : as) for (int b : bs) {
            List<Integer> p = g.path(b, a);
            if (p != null) return "Pelo que você me disse, é o contrário: " + g.show(p) + steps(p) + ".";
        }
        for (int a : as) for (int b : bs)
            if (g.corr.contains(Graph.pair(a, b)))
                return "Não dá para afirmar: você disse apenas que " + xl + " e " + yl + " acontecem juntos, e correlação não é causa.";
        return "Não sei: não conheço relação causal entre " + xl + " e " + yl + ".";
    }

    static String fallacy(Graph g, Span x, Span y, boolean answer) {
        List<Integer> as = g.find(x), bs = g.find(y);
        if (as.isEmpty() && bs.isEmpty() && !answer) return null;
        String xl = as.isEmpty() ? x.d : g.labels.get(as.get(0)), yl = bs.isEmpty() ? y.d : g.labels.get(bs.get(0));
        for (int a : as) for (int b : bs) {
            List<Integer> p = g.path(a, b);
            if (p == null) continue;
            List<String> others = new ArrayList<>();
            for (int c : g.in.getOrDefault(b, Collections.<Integer>emptySet())) if (!p.contains(c)) others.add(g.labels.get(c));
            return "Não necessariamente. Você me disse que " + g.show(p) + ", mas não que essa seja a única causa. Concluir \"se não "
                + xl + ", então não " + yl + "\" é a falácia da negação do antecedente: " + yl + " pode acontecer por outro motivo"
                + (others.isEmpty() ? "." : ", como " + String.join(" ou ", others) + ".");
        }
        return "Não dá para concluir isso. Não conheço relação causal entre " + xl + " e " + yl + "; e, mesmo que houvesse, concluir \"se não "
            + xl + ", então não " + yl + "\" seria a falácia da negação do antecedente: " + yl + " pode ter outras causas.";
    }

    static String steps(List<Integer> chain) {
        int n = chain.size() - 1;
        return n > 1 ? " (" + n + " passos)" : "";
    }
}
