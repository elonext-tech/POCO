package tech.elonext.ai.knowledge;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Contradictions between a generated answer and the passages it was built on (module 23, capacities 19, 20 and 88).
 * Deterministic, no model. A statement of the answer is only compared with a statement of a passage that talks about the
 * same thing (most content words in common), and is accused when that statement
 * <ul>
 *   <li>has the opposite polarity ("não", "nunca", "proibido", "deixa de", "sem X" against "com X");</li>
 *   <li>has the opposite word in the same place ("antes do café" against "depois do café");</li>
 *   <li>gives another number for the same unit, digits or words, small ones included;</li>
 *   <li>is almost a copy with one noun changed for a word that is in no passage ({@link Kind#SWAP}: only a hint, because
 *       an unlisted synonym looks the same).</li>
 * </ul>
 * When in doubt it says nothing: questions, conditions, double negations, "só/exceto/fora" on one side only, and anything
 * another passage or the question says the same way are never accused. A paraphrase in other words goes unjudged.
 */
public final class Contradiction {
    private Contradiction() {}

    public enum Kind { NEGATION, ANTONYM, NUMBER, SWAP }

    public static final class Finding {
        public final Kind kind;
        /** The sentence of the answer, the word or quantity that disagrees, the passage's sentence and that passage's index. */
        public final String sentence, said, source;
        public final int passage;
        Finding(Kind kind, String sentence, String said, String source, int passage) { this.kind = kind; this.sentence = sentence; this.said = said; this.source = source; this.passage = passage; }
        /** The passage states otherwise, as opposed to a word that merely looks out of place. */
        public boolean clear() { return kind != Kind.SWAP; }
        @Override public String toString() { return kind + " «" + said + "» × «" + source + "»"; }
    }

    // ------------------------------------------------------------------ words

    private static final Set<String> STOP = set("que com por dos das nos nas uma uns umas seu sua seus suas ele ela eles elas sao tem ter ser foi era mas nao sim ate sob aos nem sem mais "
        + "para pelo pela pelos pelas como muito muita sobre entre quando onde porque pois isso isto esse essa este esta estes estas aquele aquela seja sera estao estar foram sido sendo temos havia "
        + "pode podem deve devem devera poder dever voce voces dele dela cada todo toda todos todas algum alguma tambem ainda apenas somente assim entao depois antes apos aqui sempre nunca jamais "
        + "qual quais quem segundo fazer feito feita faca faz existe existem ficar fica ha num numa lhe deixe deixa deixar vai vao embora porem contudo durante caso menos cerca contra nenhum nenhuma tampouco so");
    private static final Set<String> NEGATORS = set("nao nunca jamais nem nenhum nenhuma tampouco");
    /** Words that narrow a statement: with one of them on one side only, both statements can be true. */
    private static final Set<String> LIMITS = set("so apenas somente exclusivamente exceto salvo enquanto ate antes depois apos fora dentro senao");
    private static final Set<String> BREAKS = set("mas porem contudo pois porque embora entretanto todavia");
    /** What an answer says about the passages themselves is not a claim about the subject. */
    private static final Pattern ABOUT_SOURCES = Pattern.compile("\\b(sei|encontr\\w+|menciona\\w*|informa(m|do|da|cao|coes)?|consta\\w*|especific\\w+|trechos?|fontes?|fornecid\\w+)\\b");
    private static final Set<String> DETERMINERS = set("o a os as um uma do da dos das no na nos nas ao aos de em com por pelo pela seu sua cada");

    private static final String[][] ANTONYMS = {
        {"aument\\w+|elev(a|am|ou|ar)|sob(e|em|iu)", "dimin\\w+|reduz\\w*|baix(a|am|ou)|ca(i|em|iu)"}, {"maior(es)?", "menor(es)?"}, {"antes", "depois|apos"}, {"minim[oa]s?", "maxim[oa]s?"},
        {"obrigatori[oa]s?", "facultativ[oa]s?|opciona(l|is)"}, {"viv[oa]s?", "mort[oa]s?"}, {"quentes?|morn[oa]s?", "fri[oa]s?|gelad[oa]s?"}, {"sec[oa]s?", "umid[oa]s?|molhad[oa]s?"},
        {"gratuit[oa]s?|gratis", "pag[oa]s?"}, {"giratorioh", "antihorario"}, {"superior(es)?", "inferior(es)?"}, {"intern[oa]s?", "extern[oa]s?"}, {"direit[oa]s?", "esquerd[oa]s?"},
        {"acima", "abaixo"}, {"dentro", "fora"}, {"primeir[oa]s?", "ultim[oa]s?"}, {"inicio|comeco", "fim|final|termino"}, {"ligue|ligar|ligad[oa]s?", "deslig\\w+"}, {"abr(a|ir|e)|abert[oa]s?", "fech(e|ar|a)|fechad[oa]s?"},
        {"dianteir[oa]s?|frontal|frontais", "traseir[oa]s?"}, {"verdadeir[oa]s?", "fals[oa]s?"}, {"alt[oa]s?", "baix[oa]s?"}, {"inclu(i|em|ir)", "exclu(i|em|ir)"}, {"rapid[oa]s?", "lent[oa]s?"}, {"entrada", "saida"}};
    private static final Pattern[][] OPPOSITE = new Pattern[ANTONYMS.length][2];
    static { for (int i = 0; i < ANTONYMS.length; i++) for (int j = 0; j < 2; j++) OPPOSITE[i][j] = Pattern.compile(ANTONYMS[i][j]); }

    private static final String[] SAME_THING = {"aparelho equipamento dispositivo maquina produto eletrodomestico", "local lugar area regiao", "carro veiculo automovel", "remedio medicamento",
        "casa residencia imovel apartamento", "pessoa individuo paciente", "valor preco custo", "erro falha problema defeito", "prazo periodo tempo", "celular telefone smartphone", "recipiente vaso pote",
        "cachorro cao animal pet", "limite teto", "empresa companhia", "nota recibo comprovante", "troca substituicao", "limpeza lavagem higienizacao", "inquilino locatario", "aluno estudante", "imposto tributo",
        "viagem voo", "ferimento machucado lesao", "indice reajuste", "medico doutor profissional", "assistencia suporte", "reuniao encontro", "crianca filho", "geladeira refrigerador", "etapa passo fase"};
    private static final List<Set<String>> SYNONYMS = new ArrayList<>();
    static { for (String g : SAME_THING) { Set<String> s = new HashSet<>(); for (String w : g.split(" ")) s.add(stem(w)); SYNONYMS.add(s); } }

    private static final Map<String, Integer> CARDINAL = new HashMap<>();
    static {
        String[] w = "zero um dois tres quatro cinco seis sete oito nove dez onze doze treze quatorze quinze dezesseis dezessete dezoito dezenove vinte".split(" ");
        for (int i = 2; i < w.length; i++) CARDINAL.put(w[i], i);   // "um" is an article most of the time
        CARDINAL.put("duas", 2); CARDINAL.put("catorze", 14); CARDINAL.put("trinta", 30); CARDINAL.put("quarenta", 40); CARDINAL.put("cinquenta", 50); CARDINAL.put("sessenta", 60); CARDINAL.put("noventa", 90);
    }
    private static final Map<String, String> UNITS = new HashMap<>();
    static {
        for (String g : "hora h horas hr hrs;minuto min minutos mins;segundo segundos seg;dia dias;semana semanas;mes meses;ano anos;kg quilo quilos quilograma quilogramas;grama gramas g;ml mililitro mililitros;litro litros l;km quilometro quilometros;metro metros m;cm centimetro centimetros;% porcento;reais real;grau graus c".split(";")) {
            String[] u = g.split(" ");
            for (String x : u) UNITS.put(x, u[0]);
        }
    }
    /** Units that name which thing is meant ("a rede de 5 GHz", "a tomada de 220 V") more often than they measure it. */
    private static final Set<String> MODEL = new HashSet<>();
    static { for (String u : "ghz mhz volts watts polegadas gigas".split(" ")) MODEL.add(stem(u)); }
    private static final Object[][] EQUAL = {{12, "mes", 1, "ano"}, {7, "dia", 1, "semana"}, {24, "hora", 1, "dia"}, {60, "minuto", 1, "hora"}, {30, "dia", 1, "mes"}, {15, "dia", 2, "semana"}, {1000, "grama", 1, "kg"}, {1000, "ml", 1, "litro"}};

    private static Set<String> set(String words) { return new HashSet<>(Arrays.asList(words.split(" "))); }

    /** Verb and plural endings off, five letters: "tome", "tomar" and "tomado" meet, and so do "aplique" and "aplicar". */
    static String stem(String w) {
        String x = w.length() > 3 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
        String y = x.replaceFirst("(ando|endo|indo|ados?|adas?|idos?|idas?|aram|eram|iram|arao|ar|er|ir|am|em|ou|a|e|o|i)$", "");
        if (y.length() >= 2) x = y;
        if (x.endsWith("qu")) x = x.substring(0, x.length() - 2) + "c";
        else if (x.endsWith("gu") && x.length() > 3) x = x.substring(0, x.length() - 1);
        if (x.length() > 5) x = x.substring(0, 5);
        switch (x) {
            case "cober": return "cobr";
            case "neces": case "exig": case "exigi": case "exige": case "reque": case "obrig": case "preci": return "PRECISA";
            case "permi": case "autor": case "proib": case "vedad": case "ved": return "PERMITE";
            case "utili": return "us";
            default: return x;
        }
    }

    private static boolean same(String a, String b) {
        return a.equals(b) || Math.min(a.length(), b.length()) >= 4 && (a.startsWith(b) || b.startsWith(a));
    }

    private static boolean has(Collection<String> set, String s) {
        for (String x : set) if (same(x, s)) return true;
        return false;
    }

    private static int shared(Collection<String> a, Collection<String> b) {
        int n = 0;
        for (String x : a) if (has(b, x)) n++;
        return n;
    }

    // ------------------------------------------------------------------ statements

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?;])\\s+|\\n+");
    private static final Pattern TOKEN = Pattern.compile("\\d+h\\d\\d|\\d+(?:[.,]\\d+)*|[a-z]+\\d[a-z\\d]*|[a-z]+|[,:%]");

    private static final class Quantity {
        final String value, unit, raw;
        final Clause clause;
        Quantity(String value, String unit, String raw, Clause clause) { this.clause = clause; this.value = value; this.unit = unit; this.raw = raw; }
        String key() { return value + " " + unit; }
    }

    /** A stretch of a sentence with one polarity: 1 stated, -1 denied, 0 not judged. */
    private static final class Clause {
        final List<String> tokens = new ArrayList<>();
        final LinkedHashSet<String> terms = new LinkedHashSet<>();
        final Set<String> limits = new HashSet<>(), values = new HashSet<>();
        int polarity = 1;
        String head;
    }

    private static final class Sentence {
        String text; int passage;
        final List<String> tokens = new ArrayList<>();
        final List<Clause> clauses = new ArrayList<>();
        final LinkedHashSet<String> terms = new LinkedHashSet<>();
        final List<Quantity> quantities = new ArrayList<>();
        /** Stem → required or present ("com X", "exige X") is true, absent or not needed ("sem X") is false. */
        final Map<String, Boolean> with = new LinkedHashMap<>();
    }

    private static boolean content(String t) { return t.length() >= 3 && Character.isLetter(t.charAt(0)) && !STOP.contains(t) && !CARDINAL.containsKey(t); }

    private static String fold(String s) {
        String f = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{Mn}", "");
        f = f.replaceAll("^\\W*(nao|sim)\\s*[,.:]\\s*", "").replaceAll("\\[\\d+\\]", " ").replaceAll("anti[- ]?horario", "antihorario").replaceAll("sentido horario", "sentido giratorioh");
        f = f.replaceAll("\\bdeix(a|am|ou|ar|ara)( de)\\b", "nao").replaceAll("\\bpor cento\\b", "%").replaceAll("\\br\\$\\s*(\\d+(?:[.,]\\d+)*)", "$1 reais");
        return f.replaceAll("\\b(\\d+) mil\\b", "$1000").replaceAll("\\bnao (so|apenas|somente)\\b", " ");
    }

    private static List<Sentence> sentences(String text, int passage) {
        List<Sentence> out = new ArrayList<>();
        for (String raw : SENTENCE.split(text)) {
            String t = raw.trim();
            if (t.isEmpty() || t.startsWith("(") || t.endsWith("?")) continue;
            Sentence s = new Sentence();
            s.text = t.endsWith(";") ? t.substring(0, t.length() - 1) : t;
            s.passage = passage;
            Matcher m = TOKEN.matcher(fold(t));
            while (m.find()) s.tokens.add(m.group());
            clauses(s);
            for (Clause c : s.clauses) quantities(s, c);
            presence(s);
            for (Clause c : s.clauses) s.terms.addAll(c.terms);
            out.add(s);
        }
        return out;
    }

    private static void clauses(Sentence s) {
        Clause c = new Clause();
        List<Clause> all = s.clauses;
        for (int i = 0; i < s.tokens.size(); i++) {
            String t = s.tokens.get(i);
            boolean denialNext = t.equals("e") && i + 1 < s.tokens.size() && NEGATORS.contains(s.tokens.get(i + 1));
            boolean cut = t.equals(",") || t.equals(":") || BREAKS.contains(t) || denialNext;
            if (cut || t.equals("sem")) { if (!c.tokens.isEmpty()) all.add(c); c = new Clause(); }
            if (!cut) c.tokens.add(t);
        }
        if (!c.tokens.isEmpty()) all.add(c);
        boolean denied = false;
        for (int k = 0; k < all.size(); k++) {
            Clause x = all.get(k);
            int weight = 0, plain = 0, at = -1;
            for (int i = 0; i < x.tokens.size(); i++) {
                String t = x.tokens.get(i);
                if (content(t)) x.terms.add(stem(t));
                if (LIMITS.contains(t)) x.limits.add(t.equals("apos") ? "depois" : t);
                if (Character.isDigit(t.charAt(0))) x.values.add(Grounding.normalizeNumber(t.replace('h', '.')));
                else if (CARDINAL.containsKey(t)) x.values.add(String.valueOf(CARDINAL.get(t)));
                boolean ban = t.matches("proib\\w+|vedad\\w+|evit(e|em|ar|a)");
                if (!NEGATORS.contains(t) && !ban) continue;
                if (at < 0) at = i;
                if (ban || t.equals("nao")) weight++; else plain = 1;   // "não … nem", "não … nenhum" deny once
            }
            if (weight == 0) weight = plain;
            String first = x.tokens.get(0);
            if (weight == 1) {
                x.polarity = -1;
                for (int i = at + 1; i < x.tokens.size() && x.head == null; i++) if (content(x.tokens.get(i))) x.head = stem(x.tokens.get(i));
                for (int i = at - 1; i >= 0 && x.head == null; i--) if (content(x.tokens.get(i))) x.head = stem(x.tokens.get(i));
                boolean without = k + 1 < all.size() && all.get(k + 1).tokens.get(0).equals("sem");
                if (without || x.head == null) x.polarity = 0;
            } else if (weight > 1 || denied) x.polarity = 0;   // "não aplique gelo, manteiga": the list goes on denied
            if (first.equals("sem") || first.equals("se") || first.equals("caso")) x.polarity = 0;
            denied = weight > 0 || denied && x.polarity == 0;
        }
    }

    private static void quantities(Sentence s, Clause c) {
        List<String> t = c.tokens;
        for (int i = 0; i < t.size(); i++) {
            String w = t.get(i), value;
            if (w.matches("\\d+h\\d\\d")) { s.quantities.add(new Quantity(w, "horario", w, c)); continue; }
            if (Character.isDigit(w.charAt(0))) value = Grounding.normalizeNumber(w);
            else if (CARDINAL.containsKey(w)) value = String.valueOf(CARDINAL.get(w));
            else if ((w.equals("um") || w.equals("uma")) && i + 1 < t.size() && (UNITS.containsKey(t.get(i + 1)) && t.get(i + 1).length() > 1
                || i + 2 < t.size() && t.get(i + 1).equals("vez") && t.get(i + 2).matches("por|ao|a|cada"))) value = "1";
            else continue;
            String next = i + 1 < t.size() ? t.get(i + 1) : "";
            if (next.equals("de") && i + 2 < t.size()) next = t.get(i + 2);
            String unit = null;
            if (UNITS.containsKey(next)) unit = UNITS.get(next).equals("hora") && i > 0 && t.get(i - 1).matches("as|das") ? "horario" : UNITS.get(next);   // "às 15h" is no duration
            else if (next.equals("vez") || next.equals("vezes")) unit = "vez";
            else if (content(next)) unit = stem(next);
            else if (i > 0 && content(t.get(i - 1))) unit = "nº " + stem(t.get(i - 1));   // "dia 5", "portão 6"
            if (unit != null) s.quantities.add(new Quantity(value, unit, w, c));
        }
    }

    private static void presence(Sentence s) {
        boolean deniedSentence = false;
        for (Clause c : s.clauses) deniedSentence |= c.head != null;
        for (Clause c : s.clauses) for (int i = 0; i < c.tokens.size(); i++) {
            String t = c.tokens.get(i);
            boolean without = t.equals("sem"), with = t.equals("com") || content(t) && stem(t).equals("PRECISA");
            if (!without && !with) continue;
            for (int j = i + 1; j < c.tokens.size() && j <= i + 3; j++) {
                if (!content(c.tokens.get(j)) || stem(c.tokens.get(j)).equals("PRECISA")) continue;
                if (without ? !deniedSentence : c.polarity == 1) s.with.putIfAbsent(stem(c.tokens.get(j)), with);
                else if (!without && !t.equals("com") && c.polarity == -1) s.with.putIfAbsent(stem(c.tokens.get(j)), false);
                else if (without) s.with.putIfAbsent(stem(c.tokens.get(j)), true);   // "não ligue sem óleo" asks for oil
                break;
            }
        }
    }

    // ------------------------------------------------------------------ comparison

    /** Disagreements of the answer with the passages, at most one per sentence of the answer; the question and the labels only excuse. */
    public static List<Finding> check(String answer, List<String> passages, String question) {
        List<Finding> out = new ArrayList<>();
        if (answer == null || passages == null) return out;
        List<Sentence> source = new ArrayList<>();
        for (int i = 0; i < passages.size(); i++) if (passages.get(i) != null) source.addAll(sentences(passages.get(i), i));
        Set<String> known = new HashSet<>(), quantities = new HashSet<>();
        for (Sentence s : source) { known.addAll(s.terms); for (Quantity q : s.quantities) addWithEquivalents(quantities, q); }
        for (Sentence s : sentences(question == null ? "" : question.replace('?', '.'), -1)) { known.addAll(s.terms); for (Quantity q : s.quantities) addWithEquivalents(quantities, q); }
        for (Sentence a : sentences(answer, -1)) {
            if (ABOUT_SOURCES.matcher(String.join(" ", a.tokens)).find()) continue;
            Finding f = number(a, source, quantities);
            if (f == null) f = polarity(a, source);
            if (f == null) f = presence(a, source);
            if (f == null) f = opposite(a, source);
            if (f == null) f = swap(a, source, known);
            if (f != null) out.add(f);
        }
        return out;
    }

    private static void addWithEquivalents(Set<String> set, Quantity q) {
        set.add(q.key());
        for (Object[] e : EQUAL) {
            if (!q.value.matches("\\d{1,6}")) return;
            int v = Integer.parseInt(q.value), big = (Integer) e[0], small = (Integer) e[2];
            if (q.unit.equals(e[1]) && v % big == 0) set.add(v / big * small + " " + e[3]);
            if (q.unit.equals(e[3]) && v % small == 0) set.add(v / small * big + " " + e[1]);
        }
    }

    /** Same subject: at least two words in common, and one side almost entirely inside the other. */
    private static boolean aligned(Collection<String> a, Collection<String> s, int min) {
        int n = shared(a, s), least = Math.min(a.size(), s.size());
        return n >= min && n >= 0.75 * least;
    }

    private static Finding number(Sentence a, List<Sentence> source, Set<String> known) {
        for (Quantity q : a.quantities) {
            if (known.contains(q.key()) || MODEL.contains(q.unit)) continue;
            Set<String> others = without(a.terms, q.unit), near = without(q.clause.terms, q.unit);
            Finding best = null;
            int most = 0;
            for (Sentence s : source) {
                int n = shared(others, s.terms);
                if (n < 2 || n <= most) continue;
                boolean whole = n >= 0.5 * Math.min(others.size(), s.terms.size());
                Quantity other = null;
                boolean excused = false;
                for (Quantity p : s.quantities) {
                    int m = shared(near, p.clause.terms);   // a long sentence is compared by the clause that has the number
                    if (!whole && (m < 2 || m < 0.5 * Math.min(near.size(), p.clause.terms.size()))) continue;
                    boolean measures = UNITS.containsValue(p.unit) && UNITS.containsValue(q.unit);
                    if (p.unit.equals(q.unit) && !p.value.equals(q.value) || p.value.equals(q.value) && measures && !p.unit.equals(q.unit) && time(p.unit) == time(q.unit)) other = p;
                    if (p.value.equals(q.value) && !measures && has(a.terms, p.unit)) excused = true;   // "2 de açúcar" is "2 colheres de açúcar"
                }
                if (other == null || excused) continue;
                most = n;
                best = new Finding(Kind.NUMBER, a.text, q.raw, s.text, s.passage);
            }
            if (best != null) return best;
        }
        return null;
    }

    private static Set<String> without(Set<String> terms, String unit) {
        Set<String> out = new LinkedHashSet<>(terms);
        out.remove(unit); out.remove(stem(unit)); out.remove("PRECISA");
        return out;
    }

    private static boolean time(String unit) { return unit.matches("hora|minuto|segundo|dia|semana|mes|ano"); }

    private static Finding polarity(Sentence a, List<Sentence> source) {
        for (Clause x : a.clauses) {
            if (x.polarity == 0) continue;
            Finding best = null;
            int against = 0, with = 0;
            for (Sentence s : source) for (Clause y : s.clauses) {
                int n = shared(x.terms, y.terms);
                if (y.polarity != -x.polarity) { with = Math.max(with, n); continue; }
                String head = x.head != null ? x.head : y.head;
                if (n <= against || !aligned(x.terms, y.terms, 2) || !x.limits.equals(y.limits)) continue;
                if (!has(x.terms, head) || !has(y.terms, head)) continue;
                against = n;
                best = new Finding(Kind.NEGATION, a.text, String.join(" ", x.tokens), s.text, s.passage);
            }
            if (best != null && with < against) return best;   // a passage that says it the same way settles it
        }
        return null;
    }

    private static Finding presence(Sentence a, List<Sentence> source) {
        for (Map.Entry<String, Boolean> e : a.with.entrySet()) {
            Finding found = null;
            for (Sentence s : source) {
                Boolean b = s.with.get(e.getKey());
                if (b == null) continue;
                if (b.equals(e.getValue())) { found = null; break; }
                Set<String> rest = new LinkedHashSet<>(a.terms), other = new LinkedHashSet<>(s.terms);
                rest.remove(e.getKey()); rest.remove("PRECISA"); other.remove(e.getKey()); other.remove("PRECISA");
                if (aligned(rest, other, 2)) found = new Finding(Kind.NEGATION, a.text, e.getKey(), s.text, s.passage);
            }
            if (found != null) return found;
        }
        return null;
    }

    private static Finding opposite(Sentence a, List<Sentence> source) {
        for (Clause x : a.clauses) for (int k = 0; k < OPPOSITE.length; k++) for (int side = 0; side < 2; side++) {
            int i = find(x, OPPOSITE[k][side]);
            if (i < 0 || find(x, OPPOSITE[k][1 - side]) >= 0) continue;
            Finding best = null;
            int against = 0, with = 0;
            for (Sentence s : source) for (Clause y : s.clauses) {
                Set<String> xs = new LinkedHashSet<>(x.terms), ys = new LinkedHashSet<>(y.terms);
                xs.remove(stem(x.tokens.get(i)));
                int j = find(y, OPPOSITE[k][1 - side]);
                if (j >= 0) ys.remove(stem(y.tokens.get(j)));
                int n = shared(xs, ys);
                if (find(y, OPPOSITE[k][side]) >= 0) { with = Math.max(with, n); continue; }
                if (j < 0 || n <= against || x.polarity != y.polarity || !aligned(xs, ys, 2)) continue;
                if (!x.values.isEmpty() && !y.values.isEmpty() && !x.values.equals(y.values)) continue;   // another subject: "a de 5 GHz"
                boolean after = near(x, i, 1) != null && near(y, j, 1) != null && same(near(x, i, 1), near(y, j, 1));
                boolean before = near(x, i, -1) != null && near(y, j, -1) != null && same(near(x, i, -1), near(y, j, -1));
                if (k == 2 ? !after : !after && !before) continue;   // "lave antes de usar" is "use depois de lavar"
                against = n;
                best = new Finding(Kind.ANTONYM, a.text, x.tokens.get(i), s.text, s.passage);
            }
            if (best != null && with < against) return best;
        }
        return null;
    }

    private static int find(Clause c, Pattern p) {
        for (int i = 0; i < c.tokens.size(); i++) if (p.matcher(c.tokens.get(i)).matches()) return i;
        return -1;
    }

    /** The nearest content word on one side. */
    private static String near(Clause c, int at, int step) {
        for (int i = at + step; i >= 0 && i < c.tokens.size(); i += step) if (content(c.tokens.get(i))) return stem(c.tokens.get(i));
        return null;
    }

    private static Finding swap(Sentence a, List<Sentence> source, Set<String> known) {
        List<Integer> x = contentAt(a.tokens);
        for (int i = 0; i < x.size(); i++) {
            String word = a.tokens.get(x.get(i)), w = stem(word);
            if (word.length() < 4 || has(known, w) || x.get(i) == 0 || !DETERMINERS.contains(a.tokens.get(x.get(i) - 1))) continue;
            for (Sentence s : source) {
                if (shared(a.terms, s.terms) < 3 || shared(a.terms, s.terms) < 0.75 * (a.terms.size() - 1)) continue;
                List<Integer> y = contentAt(s.tokens);
                for (int j = 0; j < y.size(); j++) {
                    String v = stem(s.tokens.get(y.get(j)));
                    if (y.get(j) == 0 || !DETERMINERS.contains(s.tokens.get(y.get(j) - 1)) || has(a.terms, v) || synonyms(w, v)) continue;
                    boolean left = i == 0 ? j == 0 : j > 0 && same(stem(a.tokens.get(x.get(i - 1))), stem(s.tokens.get(y.get(j - 1))));
                    boolean right = i == x.size() - 1 ? j == y.size() - 1 : j < y.size() - 1 && same(stem(a.tokens.get(x.get(i + 1))), stem(s.tokens.get(y.get(j + 1))));
                    boolean opens = i == 0 || j == 0;   // "tome a vacina da gripe" and "a vacina contra a gripe": what follows is enough
                    if (right && (left || opens && i < x.size() - 1)) return new Finding(Kind.SWAP, a.text, word, s.text, s.passage);
                }
            }
        }
        return null;
    }

    private static List<Integer> contentAt(List<String> tokens) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) if (content(tokens.get(i))) out.add(i);
        return out;
    }

    private static boolean synonyms(String a, String b) {
        for (Set<String> g : SYNONYMS) if (g.contains(a) && g.contains(b)) return true;
        return false;
    }
}
