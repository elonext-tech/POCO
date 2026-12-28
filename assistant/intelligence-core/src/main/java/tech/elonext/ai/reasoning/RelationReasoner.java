package tech.elonext.ai.reasoning;

import java.util.*;
import java.util.regex.*;

/**
 * Graph-based reasoning over order relations stated in Portuguese (§11): "Ana é mais alta que Bia", "Bia é mais
 * baixa do que Carla", "Pedro chegou antes de João". Each statement is an edge along one dimension (antonyms are
 * folded: baixo = −alto, novo = −velho, depois = −antes); the answer comes from the transitive closure. A cycle is
 * reported as a contradiction, and an order that the statements do not fix is answered with "não dá para saber",
 * never with a guess. Takes the original text (sentence punctuation matters).
 */
public final class RelationReasoner {
    private RelationReasoner() {}

    /** Adjective stems → (dimension, +1 greater / −1 smaller). Masculine and feminine endings are stripped. */
    static final Map<String, Object[]> ADJ = new LinkedHashMap<>();
    static {
        Object[][] t = {
            {"alt", "altura", 1}, {"baix", "altura", -1}, {"velh", "idade", 1}, {"nov", "idade", -1},
            {"pesad", "peso", 1}, {"lev", "peso", -1}, {"car", "preco", 1}, {"barat", "preco", -1},
            {"rapid", "velocidade", 1}, {"lent", "velocidade", -1}, {"fort", "forca", 1}, {"frac", "forca", -1},
            {"grand", "tamanho", 1}, {"pequen", "tamanho", -1}, {"rico", "riqueza", 1}, {"rica", "riqueza", 1}, {"pobre", "riqueza", -1},
            {"long", "comprimento", 1}, {"curt", "comprimento", -1},
        };
        for (Object[] r : t) ADJ.put((String) r[0], new Object[] {r[1], r[2]});
    }
    /** Irregular comparatives. */
    static final Map<String, Object[]> IRREGULAR = new HashMap<>();
    static {
        IRREGULAR.put("maior", new Object[] {"tamanho", 1}); IRREGULAR.put("menor", new Object[] {"tamanho", -1});
        IRREGULAR.put("mais velho", new Object[] {"idade", 1}); IRREGULAR.put("mais velha", new Object[] {"idade", 1});
    }

    private static final String NAME = "([a-z][a-z]+(?: [a-z][a-z]+)?)";
    private static final Pattern COMPARE = Pattern.compile("^(?:o |a )?" + NAME + " (?:e|eh|esta|parece) (mais|menos) ([a-z]+?) (?:do |da )?que (?:o |a )?" + NAME + "$");
    private static final Pattern COMPARE_IRR = Pattern.compile("^(?:o |a )?" + NAME + " (?:e|eh|esta) (maior|menor) (?:do |da )?que (?:o |a )?" + NAME + "$");
    private static final Pattern TIME = Pattern.compile("^(?:o |a )?" + NAME + " ((?:chegou|nasceu|terminou|saiu|acordou|comecou|chega|nasce|termina|sai|acorda|comeca)) (antes|depois) (?:de |do |da )(?:o |a )?" + NAME + "$");

    private static final Pattern Q_EXTREME = Pattern.compile("^(?:quem|qual) (?:e|eh|foi|esta) (?:o |a )?(mais|menos) ([a-z]+?)(?: de todos| de todas| deles| delas)?$");
    private static final Pattern Q_EXTREME_IRR = Pattern.compile("^(?:quem|qual) (?:e|eh) (?:o |a )?(maior|menor)(?: de todos| de todas)?$");
    private static final Pattern Q_FIRST = Pattern.compile("^quem (chegou|nasceu|terminou|saiu|acordou|comecou) (primeiro|por ultimo|antes|depois)(?: de todos)?$");
    private static final Pattern Q_PAIR = Pattern.compile("^(?:o |a )?" + NAME + " (?:e|eh|esta) (mais|menos) ([a-z]+?) (?:do |da )?que (?:o |a )?" + NAME + "$");
    private static final Pattern Q_WHICH = Pattern.compile("^quem (?:e|eh) (mais|menos) ([a-z]+?) (?:o |a )?" + NAME + " ou (?:o |a )?" + NAME + "$");

    static Object[] adjective(String word) {
        for (Map.Entry<String, Object[]> e : ADJ.entrySet())
            if (word.equals(e.getKey()) || (word.startsWith(e.getKey()) && word.length() - e.getKey().length() <= 2)) return e.getValue();
        return null;
    }

    /** Parsed problem: edges per dimension (a → b means a is greater than b), plus the question. */
    static final class Problem {
        final Map<String, Map<String, Set<String>>> greater = new HashMap<>();
        final List<String> names = new ArrayList<>();
        String question;
        void edge(String dim, String a, String b) {
            greater.computeIfAbsent(dim, k -> new HashMap<>()).computeIfAbsent(a, k -> new LinkedHashSet<>()).add(b);
            if (!names.contains(a)) names.add(a);
            if (!names.contains(b)) names.add(b);
        }
    }

    static String clean(String s) { return s.trim().replaceAll("^(e|mas|entao|sabendo que|se) ", "").replaceAll("[?!]", "").trim(); }

    /** Answers the problem, or null when the text is not a relational problem (≥ 2 statements and a question). */
    public static String answer(String original) {
        String normalized = prep(original);
        String text = normalized;
        String[] parts = text.split("(?<=[a-z])[.;,?] ?| e (?=(?:o |a )?[a-z]+ (?:e|eh|esta|chegou|nasceu|terminou|saiu|acordou|comecou) )");
        // "Quem é mais barato, o livro ou a caneta?": the comma split the alternatives off the question.
        List<String> merged = new ArrayList<>();
        for (String part : parts) {
            if (!merged.isEmpty() && part.trim().matches("(?:o |a )?[a-z]+(?: [a-z]+)? ou .+") && isQuestion(clean(merged.get(merged.size() - 1))))
                merged.set(merged.size() - 1, merged.get(merged.size() - 1) + " " + part.trim());
            else merged.add(part);
        }
        parts = merged.toArray(new String[0]);
        Problem p = new Problem();
        int statements = 0;
        String question = null;
        int last = parts.length - 1;
        while (last >= 0 && clean(parts[last]).isEmpty()) last--;
        boolean asks = text.endsWith("?");
        for (int i = 0; i < parts.length; i++) {
            String s = clean(parts[i]);
            if (s.isEmpty()) continue;
            if (isQuestion(s) || (asks && i == last)) { question = s; continue; }
            if (statement(p, s)) statements++;
        }
        if (question == null) return null;
        if (statements < 2) return null;
        return resolve(p, question);
    }

    /** Lowercase, no accents, sentence punctuation kept (. , ; ?). */
    static String prep(String s) {
        String d = java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{Mn}", "");
        return d.replaceAll("[^a-z0-9.,;? ]", " ").replaceAll(" +([.,;?])", "$1").replaceAll("\\s+", " ").trim();
    }

    static boolean isQuestion(String s) { return s.startsWith("quem ") || s.startsWith("qual ") || Q_WHICH.matcher(s).matches(); }

    static boolean statement(Problem p, String s) {
        Matcher m = COMPARE.matcher(s);
        if (m.matches()) {
            Object[] a = adjective(m.group(3));
            if (a == null) return false;
            int sign = (int) a[1] * (m.group(2).equals("mais") ? 1 : -1);
            if (sign > 0) p.edge((String) a[0], m.group(1), m.group(4)); else p.edge((String) a[0], m.group(4), m.group(1));
            return true;
        }
        m = COMPARE_IRR.matcher(s);
        if (m.matches()) {
            int sign = m.group(2).equals("maior") ? 1 : -1;
            if (sign > 0) p.edge("tamanho", m.group(1), m.group(3)); else p.edge("tamanho", m.group(3), m.group(1));
            return true;
        }
        m = TIME.matcher(s);
        if (m.matches()) {
            String dim = "tempo:" + verb(m.group(2));
            // "greater" along time = earlier.
            if (m.group(3).equals("antes")) p.edge(dim, m.group(1), m.group(4)); else p.edge(dim, m.group(4), m.group(1));
            return true;
        }
        return false;
    }

    static String verb(String v) { return v.replaceAll("(ou|a|e)$", ""); }

    /** All nodes reachable from a (strictly smaller along the dimension). */
    static Set<String> below(Map<String, Set<String>> g, String a) {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>(g.getOrDefault(a, Collections.<String>emptySet()));
        while (!stack.isEmpty()) {
            String x = stack.pop();
            if (seen.add(x)) stack.addAll(g.getOrDefault(x, Collections.<String>emptySet()));
        }
        return seen;
    }

    static String contradiction(Map<String, Set<String>> g) {
        for (String a : g.keySet()) if (below(g, a).contains(a)) return a;
        return null;
    }

    static String resolve(Problem p, String q) {
        String dim; int sign; String x = null, y = null;
        Matcher m;
        if ((m = Q_EXTREME.matcher(q)).matches()) {
            Object[] a = adjective(m.group(2));
            if (a == null) return null;
            dim = (String) a[0]; sign = (int) a[1] * (m.group(1).equals("mais") ? 1 : -1);
        } else if ((m = Q_EXTREME_IRR.matcher(q)).matches()) {
            dim = "tamanho"; sign = m.group(1).equals("maior") ? 1 : -1;
        } else if ((m = Q_FIRST.matcher(q)).matches()) {
            dim = "tempo:" + verb(m.group(1)); sign = m.group(2).equals("primeiro") || m.group(2).equals("antes") ? 1 : -1;
        } else if ((m = Q_WHICH.matcher(q)).matches()) {
            Object[] a = adjective(m.group(2));
            if (a == null) return null;
            dim = (String) a[0]; sign = (int) a[1] * (m.group(1).equals("mais") ? 1 : -1); x = m.group(3); y = m.group(4);
        } else if ((m = TIME.matcher(q)).matches()) {
            dim = "tempo:" + verb(m.group(2));
            Map<String, Set<String>> g = p.greater.get(dim);
            if (g == null) return "Não dá para saber com essas informações: nada foi dito sobre isso.";
            String c = contradiction(g);
            if (c != null) return "As informações se contradizem (" + cap(c) + " aparece antes de si mesmo); não há resposta coerente.";
            String first = m.group(3).equals("antes") ? m.group(1) : m.group(4), then = m.group(3).equals("antes") ? m.group(4) : m.group(1);
            if (below(g, first).contains(then)) return "Sim: " + explain(g, first, then, " antes de ") + ".";
            if (below(g, then).contains(first)) return "Não: " + explain(g, then, first, " antes de ") + ".";
            return "Não dá para saber com essas informações: nenhuma informação liga " + cap(m.group(1)) + " a " + cap(m.group(4)) + ".";
        } else if ((m = Q_PAIR.matcher(q)).matches()) {
            Object[] a = adjective(m.group(3));
            if (a == null) return null;
            dim = (String) a[0]; sign = (int) a[1] * (m.group(2).equals("mais") ? 1 : -1); x = m.group(1); y = m.group(4);
            Map<String, Set<String>> g = p.greater.get(dim);
            if (g == null) return "Não dá para saber com essas informações: nada foi dito sobre isso.";
            String c = contradiction(g);
            if (c != null) return "As informações se contradizem (" + cap(c) + " aparece acima de si mesmo na comparação); não há resposta coerente.";
            String hi = sign > 0 ? x : y, lo = sign > 0 ? y : x;
            if (below(g, hi).contains(lo)) return "Sim: " + explain(g, hi, lo) + ".";
            if (below(g, lo).contains(hi)) return "Não: " + explain(g, lo, hi) + ".";
            return "Não dá para saber com essas informações: nenhuma comparação liga " + cap(x) + " a " + cap(y) + ".";
        } else return null;

        Map<String, Set<String>> g = p.greater.get(dim);
        if (g == null) return "Não dá para saber com essas informações: nada foi dito sobre isso.";
        String c = contradiction(g);
        if (c != null) return "As informações se contradizem (" + cap(c) + " aparece acima de si mesmo na comparação); não há resposta coerente.";
        Set<String> nodes = new LinkedHashSet<>();
        for (Map.Entry<String, Set<String>> e : g.entrySet()) { nodes.add(e.getKey()); nodes.addAll(e.getValue()); }
        if (x != null) {
            String greater = below(g, x).contains(y) ? x : below(g, y).contains(x) ? y : null;
            if (greater != null) {
                String smaller = greater.equals(x) ? y : x;
                return cap(sign > 0 ? greater : smaller) + " (" + explain(g, greater, smaller) + ").";
            }
            return "Não dá para saber com essas informações: nenhuma comparação liga " + cap(x) + " a " + cap(y) + ".";
        }
        // Extreme: the node that is above (sign>0) or below (sign<0) every other node.
        List<String> winners = new ArrayList<>();
        for (String n : nodes) {
            boolean all = true;
            for (String o : nodes) {
                if (o.equals(n)) continue;
                boolean ok = sign > 0 ? below(g, n).contains(o) : below(g, o).contains(n);
                if (!ok) { all = false; break; }
            }
            if (all) winners.add(n);
        }
        if (winners.size() == 1) return cap(winners.get(0)) + ".";
        return "Não dá para saber com essas informações: as comparações não definem um único extremo entre " + join(nodes) + ".";
    }

    static String explain(Map<String, Set<String>> g, String hi, String lo) { return explain(g, hi, lo, " > "); }

    static String explain(Map<String, Set<String>> g, String hi, String lo, String sep) {
        // Shortest chain hi → … → lo, for transparency of the inference.
        Map<String, String> prev = new HashMap<>();
        Deque<String> q = new ArrayDeque<>(); q.add(hi); prev.put(hi, null);
        while (!q.isEmpty()) {
            String x = q.poll();
            if (x.equals(lo)) break;
            for (String y : g.getOrDefault(x, Collections.<String>emptySet())) if (!prev.containsKey(y)) { prev.put(y, x); q.add(y); }
        }
        LinkedList<String> chain = new LinkedList<>();
        for (String x = lo; x != null; x = prev.get(x)) chain.addFirst(cap(x));
        return String.join(sep, chain);
    }

    static String cap(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) { if (b.length() > 0) b.append(' '); b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)); }
        return b.toString();
    }

    static String join(Collection<String> names) {
        List<String> c = new ArrayList<>();
        for (String n : names) c.add(cap(n));
        return String.join(", ", c);
    }
}
