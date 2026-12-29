package tech.elonext.ai.language;

import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Brazilian Portuguese normalization for understanding (never for display): folds case and accents,
 * expands common abbreviations and internet slang, and fixes frequent misspellings. Learned
 * vocabulary (nicknames, personal expressions) is added at run time by the learning engine.
 */
public final class Normalizer {
    private static final Map<String, String> BASE = new HashMap<>();
    static {
        String[][] pairs = {
            {"vc", "voce"}, {"vcs", "voces"}, {"c", "voce"}, {"ce", "voce"}, {"q", "que"}, {"pq", "porque"}, {"pqp", "nossa"},
            {"tb", "tambem"}, {"tbm", "tambem"}, {"hj", "hoje"}, {"amanha", "amanha"}, {"mt", "muito"}, {"mto", "muito"}, {"mts", "muitos"},
            {"blz", "beleza"}, {"vlw", "valeu"}, {"obg", "obrigado"}, {"brigado", "obrigado"}, {"pfv", "por favor"}, {"pf", "por favor"}, {"pls", "por favor"},
            {"td", "tudo"}, {"tds", "todos"}, {"cmg", "comigo"}, {"ctg", "contigo"}, {"msg", "mensagem"}, {"msgs", "mensagens"},
            {"n", "nao"}, {"nn", "nao"}, {"naum", "nao"}, {"s", "sim"}, {"ss", "sim"}, {"eh", "e"}, {"ta", "esta"}, {"to", "estou"}, {"tou", "estou"},
            {"pra", "para"}, {"pro", "para o"}, {"pros", "para os"}, {"cm", "como"}, {"qdo", "quando"}, {"qnd", "quando"}, {"qto", "quanto"}, {"qts", "quantos"}, {"qtos", "quantos"}, {"qtas", "quantas"}, {"qta", "quanta"}, {"qntos", "quantos"},
            {"oq", "o que"}, {"oque", "o que"}, {"dps", "depois"}, {"agr", "agora"}, {"aq", "aqui"}, {"ngm", "ninguem"}, {"alg", "alguem"},
            {"fds", "fim de semana"}, {"min", "minutos"}, {"seg", "segundos"}, {"hr", "hora"}, {"hrs", "horas"}, {"h", "horas"},
            {"zap", "whatsapp"}, {"zapzap", "whatsapp"}, {"wpp", "whatsapp"}, {"insta", "instagram"}, {"face", "facebook"}, {"yt", "youtube"},
            {"cel", "celular"}, {"num", "numero"}, {"nmr", "numero"}, {"info", "informacao"}, {"tlgd", "ta ligado"}, {"sdds", "saudades"},
            {"mano", "mano"}, {"tipo", "tipo"}, {"kd", "cade"}, {"qual eh", "qual e"}, {"tava", "estava"}, {"tamo", "estamos"},
            {"lembra", "lembra"}, {"lenbre", "lembre"}, {"lenbra", "lembra"}, {"esquesa", "esqueca"}, {"esqueci", "esqueci"},
            {"porcento", "por cento"}, {"vezes", "vezes"}, {"x", "x"},
            // 0.7.0, etapa 50: the owner's list (vdd, ag, msm, flw, qm, promt, dnv) and close relatives.
            {"vdd", "verdade"}, {"vdc", "verdade"}, {"ag", "agora"}, {"agr", "agora"}, {"msm", "mesmo"}, {"flw", "falou"}, {"qm", "quem"},
            {"promt", "prompt"}, {"prompet", "prompt"}, {"dnv", "de novo"}, {"tmj", "tamo junto"}, {"pdc", "pode crer"}, {"sla", "sei la"},
            {"mds", "meu deus"}, {"nd", "nada"}, {"ngc", "negocio"},
            {"config", "configuracoes"}, {"configs", "configuracoes"}, {"qq", "qualquer"}, {"qlq", "qualquer"},
            {"qnt", "quanto"}, {"qnto", "quanto"}, {"qnts", "quantos"}, {"qnta", "quanta"}, {"qntas", "quantas"}, {"qtos", "quantos"}, {"qta", "quanta"}, {"qtas", "quantas"}, {"pqe", "porque"}, {"qual eh", "qual e"},
            {"tlg", "ta ligado"}, {"vamo", "vamos"}, {"bora", "vamos"},
            {"whats", "whatsapp"}, {"uats", "whatsapp"}, {"uatsap", "whatsapp"}, {"whatsap", "whatsapp"}, {"zapizap", "whatsapp"},
        };
        for (String[] p : pairs) BASE.put(p[0], p[1]);
    }

    /** How speech recognition writes a few names that are said by letter or in English. Whole phrases only. */
    private static final String[][] SPOKEN = {{"efe efe", "free fire"}, {"f f", "free fire"}, {"fri faia", "free fire"}, {"free faia", "free fire"}, {"fri fire", "free fire"}, {"you tube", "youtube"}, {"iu tube", "youtube"},
        {"zap zap", "whatsapp"}, {"zap sap", "whatsapp"}, {"uats app", "whatsapp"}, {"whats app", "whatsapp"}, {"tik tok", "tiktok"}, {"tique toque", "tiktok"}};

    private final Map<String, String> learned = new HashMap<>();
    /** Words with more than one learned meaning, each chosen by the words around it (etapa 50). */
    private final Map<String, List<Sense>> senses = new HashMap<>();

    /** One meaning of an ambiguous word and the context words that select it; no cues = the default meaning. */
    public static final class Sense {
        public final String meaning; public final Set<String> cues;
        public Sense(String meaning, Collection<String> cues) { this.meaning = meaning; this.cues = new HashSet<>(cues); }
    }

    /** Adds one meaning of an ambiguous word. Replaces an earlier meaning with the same text. */
    public synchronized void sense(String form, String meaning, Collection<String> cues) {
        String f = Text.fold(form), m = Text.fold(meaning);
        if (f.isEmpty() || m.isEmpty() || f.equals(m)) return;
        Set<String> c = new HashSet<>();
        for (String w : cues) { String x = Text.fold(w); if (!x.isEmpty()) c.add(x); }
        List<Sense> l = senses.computeIfAbsent(f, k -> new ArrayList<>());
        l.removeIf(s -> s.meaning.equals(m));
        l.add(new Sense(m, c));
    }

    /** Built-in abbreviations the owner said are wrong: read as written from then on. */
    private final Set<String> disabled = new HashSet<>();
    public synchronized void disable(String form, boolean off) { if (off) disabled.add(Text.fold(form)); else disabled.remove(Text.fold(form)); }

    public synchronized void unsense(String form, String meaning) {
        List<Sense> l = senses.get(Text.fold(form));
        if (l == null) return;
        String m = Text.fold(meaning);
        l.removeIf(s -> s.meaning.equals(m));
        if (l.isEmpty()) senses.remove(Text.fold(form));
    }

    /** Built-in or learned meaning(s) of one folded word; empty when the word is not an abbreviation. */
    public synchronized List<String> meanings(String word) {
        List<String> out = new ArrayList<>();
        List<Sense> l = senses.get(word);
        if (l != null) for (Sense s : l) out.add(s.meaning);
        String r = learned.get(word);
        if (r != null && !out.contains(r)) out.add(r);
        r = BASE.get(word);
        if (r != null && !out.contains(r)) out.add(r);
        return out;
    }

    /** True when the folded word is a known abbreviation or learned form (built in or learned). */
    public synchronized boolean known(String word) { return BASE.containsKey(word) || learned.containsKey(word) || senses.containsKey(word); }

    /** Every built-in abbreviation, for the vocabulary screen and the shared dictionary. */
    public static Map<String, String> builtIn() { return new TreeMap<>(BASE); }

    /** Adds a learned substitution (both sides folded). Multi-word keys are matched as phrases. */
    public synchronized void learn(String from, String to) {
        String f = Text.fold(from), t = Text.fold(to);
        if (!f.isEmpty() && !t.isEmpty() && !f.equals(t)) learned.put(f, t);
    }

    public synchronized void unlearn(String from) { learned.remove(Text.fold(from)); }

    public synchronized Map<String, String> learnedVocabulary() { return new TreeMap<>(learned); }

    /**
     * Colloquial words that are fine as typed ("pro João", "tá", "zap"): expanding them in the original would change
     * reminder titles and quoted text. They are still expanded by {@link #normalize}.
     */
    private static final Set<String> KEEP_TYPED = new HashSet<>(Arrays.asList(
            "ta", "to", "tou", "pra", "pro", "pros", "eh", "num", "seg", "min", "hr", "hrs", "face", "cel", "info", "tava",
            "tamo", "ce", "mano", "tipo", "vamo", "bora", "brigado", "zap", "zapzap", "whats", "uats", "uatsap", "whatsap", "zapizap", "wpp", "insta", "yt", "config", "configs",
            "amanha", "lembra", "esqueci", "vezes", "porcento", "naum", "oque"));

    /**
     * The message with informal abbreviations written out, keeping everything else exactly as typed (case, accents,
     * punctuation), so rules that read the original text ("lembre q meu nome é Jinho") work with the owner's spelling.
     * Single letters other than "q" are left alone ("C", "x", "h" have other meanings in a typed sentence).
     */
    public String expandKeepingCase(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        Map<String, List<Sense>> ambiguous; Map<String, String> phrases; Set<String> off;
        synchronized (this) { ambiguous = new HashMap<>(senses); phrases = new HashMap<>(learned); off = new HashSet<>(disabled); }
        Set<String> around = new HashSet<>(Arrays.asList(Text.fold(raw).split(" ")));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[\\p{L}\\p{N}]+").matcher(raw);
        StringBuilder b = new StringBuilder();
        int last = 0; boolean first = true;
        String before = "";
        while (m.find()) {
            String tok = m.group(), w = Text.fold(tok), r = null;
            if ((w.length() >= 2 || w.equals("q")) && !KEEP_TYPED.contains(w)) {
                r = pick(ambiguous.get(w), around);
                if (r == null) r = phrases.get(w);
                if (r == null && w.equals("pq") && !off.contains(w)) r = first ? "por que" : "porque";
                if (r == null && !off.contains(w) && !unitHere(w, before)) r = BASE.get(w);
                if (r != null && (r.equals(w) || r.indexOf(' ') < 0 && Text.fold(tok).equals(r))) r = null;
                // expansions that only fold accents away ("tô" → "to") would lose the accent: keep the original word
            }
            b.append(raw, last, m.start()).append(r == null ? tok : r);
            last = m.end(); first = false; before = w;
        }
        return b.append(raw.substring(last)).toString();
    }

    /** "10 cm", "30 s", "quantos cm": next to a quantity these are units, not "como", "sim" or "voce". */
    private static boolean unitHere(String w, String before) {
        if (!w.equals("cm") && !w.equals("s") && !w.equals("c")) return false;
        return Entities.digits(before).matches("\\d+(?:[.,]\\d+)?") || before.matches("uma?|meio") || w.equals("cm") && before.matches("em|para|quantos|de|por");
    }

    /** Folded, expanded text used by rules and classifiers. */
    public String normalize(String raw) {
        String f = Text.fold(raw);
        // laughter and elongations: "kkkk", "hahaha", "siiiim" → compact form
        f = f.replaceAll("\\b(k{3,}|(ha){2,}h?|(rs){2,})\\b", "risos").replaceAll("([a-z])\\1{2,}", "$1");
        Map<String, String> phrases;
        synchronized (this) { phrases = new HashMap<>(learned); }
        for (Map.Entry<String, String> e : phrases.entrySet())
            if (e.getKey().indexOf(' ') > 0) f = (" " + f + " ").replace(" " + e.getKey() + " ", " " + e.getValue() + " ").trim();
        f = f.replaceAll("^(abre|abra|liga|desliga|toca|coloca|bota|mostra|manda|fala|diz|me diz|me fala) ai (?=[a-z0-9])", "$1 ");   // "abre aí o zap"
        f = f.replaceFirst("^(?:(?:o )?(?:que|q) (?:que|q)|oq (?:que|q)) (?:e|eh) (?=[a-z0-9])", "o que e ");   // "q q é ia"
        for (String[] p : SPOKEN) if (f.contains(p[0])) f = (" " + f + " ").replace(" " + p[0] + " ", " " + p[1] + " ").trim();
        Map<String, List<Sense>> ambiguous;
        Set<String> off;
        synchronized (this) { ambiguous = new HashMap<>(senses); off = new HashSet<>(disabled); }
        String[] words = f.split(" ");
        Set<String> around = new HashSet<>(Arrays.asList(words));
        StringBuilder b = new StringBuilder();
        boolean first = true;
        String before = "";
        for (String w : words) {
            if (w.isEmpty()) continue;
            String r = pick(ambiguous.get(w), around);
            if (r == null) r = phrases.get(w);
            // "pq" opens a question ("pq o ceu e azul" = por que) and explains elsewhere ("fui pq quis" = porque).
            if (r == null && w.equals("pq") && !off.contains(w)) r = first ? "por que" : "porque";
            if (r == null && !off.contains(w) && !unitHere(w, before)) r = BASE.get(w);
            if (b.length() > 0) b.append(' ');
            b.append(r == null ? w : r);
            first = false;
            before = w;
        }
        return b.toString();
    }

    /** The meaning whose cues best match the sentence; the default (no cues) when none matches; null when it stays open. */
    static String pick(List<Sense> l, Set<String> around) {
        if (l == null || l.isEmpty()) return null;
        Sense best = null, fallback = null; int score = 0; boolean tie = false;
        for (Sense s : l) {
            if (s.cues.isEmpty()) { fallback = s; continue; }
            int n = 0;
            for (String c : s.cues) if (around.contains(c)) n++;
            if (n > score) { best = s; score = n; tie = false; } else if (n == score && n > 0) tie = true;
        }
        if (best != null && !tie) return best.meaning;
        return fallback == null ? null : fallback.meaning;
    }
}
