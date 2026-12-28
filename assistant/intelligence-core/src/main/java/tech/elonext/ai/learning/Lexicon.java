package tech.elonext.ai.learning;

import tech.elonext.ai.language.Normalizer;
import tech.elonext.ai.security.Redactor;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.*;

/**
 * The owner's adaptive vocabulary (etapa 50): abbreviations, slang, nicknames and recurring typos learned from the
 * owner's own messages, offline and without training any model.
 *
 * <p>Three sources, from strongest to weakest:
 * <ol>
 *   <li>the owner says it ("dnv = de novo", "flw quer dizer falou", "*lembre" right after a typo): active at once;</li>
 *   <li>the owner writes the abbreviation and, in the same or a nearby message, a phrase whose consonants match it
 *       ("vdd" … "verdade"): one piece of evidence each time, used only after {@link #CONSOLIDATE} pieces and only
 *       when no other meaning has as much;</li>
 *   <li>a word the owner rarely writes, one letter away from a word the owner writes often: a typo candidate, used only
 *       after {@link #CONSOLIDATE} sightings.</li>
 * </ol>
 * A word may keep several meanings, each with the context words that chose it. A meaning can be confirmed, corrected
 * (rejected, never used again from inference) or forgotten. Only counts of words are stored, never the sentences; a
 * message that looks like a secret is not observed at all. The original message is never rewritten: normalization is
 * for understanding only.
 */
public final class Lexicon {
    public static final String ABBREVIATION = "abreviacao", SLANG = "giria", TYPO = "erro_de_digitacao", NICKNAME = "apelido", EXPRESSION = "expressao";
    /** A sentence as the recognizer writes this owner's voice, and what was meant. Used only for speech, whole sentence. */
    public static final String HEARD = "ouvido";
    public static final String CANDIDATE = "candidate", ACTIVE = "active", REJECTED = "rejected";
    /** Independent pieces of evidence before an inferred meaning is used. */
    public static final int CONSOLIDATE = 3;
    /** How often a word must appear in the owner's messages before a near spelling counts as a typo of it. */
    public static final int FREQUENT = 5;
    static final int MAX_WORDS = 5000, WINDOW = 12;

    private final Db db;
    private final LongSupplier clock;
    private final Normalizer normalizer;
    private final Deque<List<String>> recent = new ArrayDeque<>();   // folded words of the last owner messages

    /** Tokens that look like abbreviations but are units, acronyms or file types; never asked about. */
    private static final Set<String> NOT_SLANG = new HashSet<>(Arrays.asList(
        "km", "kg", "mg", "ml", "mm", "cm", "gb", "mb", "kb", "tb", "hz", "khz", "mhz", "ghz", "kw", "kwh", "wh", "rpm", "fps", "dpi", "ppm",
        "pdf", "txt", "csv", "xlsx", "docx", "png", "jpg", "mp3", "mp4", "mkv", "zip", "apk", "aab", "html", "css", "sql", "json", "xml",
        "cpf", "cnpj", "rg", "cnh", "cep", "pr", "sp", "rj", "mg", "rs", "sc", "ba", "pb", "cpu", "gpu", "npu", "ram", "ssd", "hd", "usb",
        "nfc", "gps", "tv", "pc", "sms", "ddd", "pix", "rtx", "gtx", "lgbt", "st", "nd", "rd", "th", "pt", "br", "eua", "dr", "dra", "sr", "sra",
        "bpm", "mph", "ltda", "cfg", "dns", "vpn", "wifi", "bt", "ip", "tcp", "url", "www", "http", "https", "ssh", "llm", "rag", "tts", "asr", "vad"));
    /** "dnv = de novo", "zap = whatsapp": the "=" form (the "significa" form is the learning engine's). */
    private static final Pattern DEFINE = Pattern.compile("^\\s*\"?([\\p{L}\\d]{1,12})\"?\\s*=\\s*\"?([\\p{L} ]{2,40}?)\"?\\s*[.!]*$");
    private static final Pattern STAR = Pattern.compile("^\\s*\\*\\s*([\\p{L}]{2,24})\\s*$");
    private static final Pattern NOT_MEANING = Pattern.compile("^\\s*(?:nao\\s*,?\\s*)?\"?([\\p{L}\\d]{1,12})\"?\\s+nao\\s+(?:e|eh|significa|quer dizer)\\s+\"?([\\p{L} ]{2,40}?)\"?\\s*[.!]*$");
    private static final Pattern MAYBE_TOO = Pattern.compile("^\\s*\"?([\\p{L}\\d]{1,12})\"?\\s+(?:tambem pode ser|pode ser tambem|as vezes e|as vezes significa)\\s+\"?([\\p{L} ]{2,40}?)\"?(?:\\s+quando (?:falo|eu falo) de\\s+([\\p{L} ]{2,40}))?\\s*[.!]*$");

    public Lexicon(Db db, LongSupplier clock, Normalizer normalizer) {
        this.db = db; this.clock = clock; this.normalizer = normalizer;
    }

    /** Replays every active meaning into the normalizer; returns how many. */
    public int load() {
        int n = 0;
        // Earlier versions could infer a correct word as a typo of a more frequent one ("menor" → "menos"): undone here.
        for (Db.Row r : db.query("SELECT id, form FROM lexicon WHERE kind = ? AND source = 'dono:contexto' AND state != ?", TYPO, REJECTED))
            if (RealWords.contains(r.str("form"))) db.update("UPDATE lexicon SET state = ? WHERE id = ?", REJECTED, r.num("id"));
        for (Db.Row r : db.query("SELECT form, meaning, cues FROM lexicon WHERE state = ? AND meaning IS NOT NULL AND kind != ? ORDER BY id", ACTIVE, HEARD)) {
            normalizer.sense(r.str("form"), r.str("meaning"), cues(r.str("cues")));
            n++;
        }
        for (Db.Row r : db.query("SELECT DISTINCT form FROM lexicon WHERE source = 'dono:correcao'")) apply(r.str("form"));
        return n;
    }

    /** What one message taught, for the reply and the audit. */
    public static final class Outcome {
        public final String reply;            // non-null when the message was a vocabulary command answered directly
        public final List<String> learned;    // meanings that became active by this message
        public final List<String> unknown;    // abbreviations still without meaning
        Outcome(String reply, List<String> learned, List<String> unknown) { this.reply = reply; this.learned = learned; this.unknown = unknown; }
    }

    /**
     * Learns from one message of the owner. Returns a reply when the message itself was about vocabulary
     * ("flw = falou", "*lembre", "vdd não é verdade"); otherwise null reply and the message goes on as usual.
     */
    public synchronized Outcome observe(String original) {
        List<String> learned = new ArrayList<>(), unknown = new ArrayList<>();
        if (original == null || !Redactor.redact(original).equals(original)) return new Outcome(null, learned, unknown);
        String f = Text.fold(original);
        long now = clock.getAsLong();

        Matcher m = NOT_MEANING.matcher(f);
        if (m.matches()) {
            String form = m.group(1), meaning = m.group(2).trim();
            int n = reject(form, meaning);
            return new Outcome(n > 0 ? "Certo, \"" + form + "\" não quer dizer \"" + meaning + "\". Não vou mais entender assim."
                : "Eu não estava entendendo \"" + form + "\" como \"" + meaning + "\". Se quiser, diga o que significa: \"" + form + " = …\".", learned, unknown);
        }
        m = MAYBE_TOO.matcher(f);
        if (m.matches()) {
            String form = m.group(1), meaning = m.group(2).trim();
            List<String> c = m.group(3) == null ? Collections.<String>emptyList() : Text.words(m.group(3));
            if (c.isEmpty()) return new Outcome("Para guardar dois significados de \"" + form + "\", diga quando vale cada um: \"" + form
                + " também pode ser " + meaning + " quando falo de …\".", learned, unknown);
            confirm(form, meaning, c, kindOf(form, meaning));
            learned.add(form + " = " + meaning);
            return new Outcome("Guardado: \"" + form + "\" também pode ser \"" + meaning + "\" quando você fala de " + String.join(", ", c) + ".", learned, unknown);
        }
        m = DEFINE.matcher(f);
        if (m.matches() && !m.group(1).equals(m.group(2).trim()) && Text.words(m.group(1)).size() == 1) {
            String form = m.group(1), meaning = m.group(2).trim();
            confirm(form, meaning, Collections.<String>emptyList(), kindOf(form, meaning));
            learned.add(form + " = " + meaning);
            return new Outcome("Aprendido: \"" + form + "\" = \"" + meaning + "\".", learned, unknown);
        }
        m = STAR.matcher(f);
        if (m.matches() && !recent.isEmpty()) {
            String right = m.group(1);
            String typo = closest(recent.peekLast(), right);
            if (typo != null) {
                confirm(typo, right, Collections.<String>emptyList(), TYPO);
                learned.add(typo + " = " + right);
                return new Outcome("Entendi: quando você escrever \"" + typo + "\", leio \"" + right + "\".", learned, unknown);
            }
        }

        List<String> words = Text.words(original);
        // 1. Abbreviations nobody explained yet, and evidence for those waiting.
        for (String w : words) {
            if (!looksAbbreviated(w) || NOT_SLANG.contains(w) || normalizer.known(w)) continue;
            if (db.first("SELECT id FROM lexicon WHERE form = ? AND state = ? AND meaning IS NOT NULL", w, ACTIVE) != null) continue;
            if (db.first("SELECT id FROM lexicon WHERE form = ? AND meaning IS NULL", w) == null)
                db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
                    w, null, ABBREVIATION, null, 1, CANDIDATE, "dono:visto", now, now);
            else db.update("UPDATE lexicon SET evidence = evidence + 1, updated = ? WHERE form = ? AND meaning IS NULL", now, w);
            unknown.add(w);
        }
        // 2. Expansions of waiting abbreviations in this message (consonant skeleton), counted once per message.
        for (Db.Row r : db.query("SELECT form FROM lexicon WHERE meaning IS NULL AND state = ? ORDER BY updated DESC LIMIT 50", CANDIDATE)) {
            String form = r.str("form");
            if (!seenRecently(form, words)) continue;
            String expansion = expansion(form, words);
            if (expansion == null) continue;
            // Inferred meanings start as the default (no cues): a second meaning needs the owner to say when it applies.
            String done = evidence(form, expansion, Collections.<String>emptyList(), ABBREVIATION, now);
            if (done != null) { learned.add(done); unknown.remove(form); }
        }
        // 3. Typos: a rare word one edit away from a word the owner writes often.
        for (String w : words) {
            if (w.length() < 4 || NOT_TYPO.contains(w) || normalizer.known(w) || !w.chars().allMatch(Character::isLetter) || RealWords.contains(w)) continue;
            Db.Row own = db.first("SELECT count FROM lexicon_words WHERE word = ?", w);
            if (own != null && own.num("count") >= FREQUENT) continue;
            String right = frequentNeighbour(w);
            if (right == null) continue;
            String done = evidence(w, right, Collections.<String>emptyList(), TYPO, now);
            if (done != null) learned.add(done);
        }
        count(words, now);
        styleAge++;
        recent.addLast(words);
        while (recent.size() > WINDOW) recent.removeFirst();
        for (String l : learned) { String[] p = l.split(" = ", 2); apply(p[0]); }
        return new Outcome(null, learned, unknown);
    }

    /** Owner's confirmation: the meaning becomes active (replacing nothing: other meanings stay with their cues). */
    public synchronized void confirm(String form, String meaning, Collection<String> cues, String kind) {
        String f = Text.fold(form), mn = Text.fold(meaning);
        long now = clock.getAsLong();
        db.update("DELETE FROM lexicon WHERE form = ? AND meaning IS NULL", f);
        Db.Row r = db.first("SELECT id FROM lexicon WHERE form = ? AND meaning = ?", f, mn);
        String c = String.join(" ", cues);
        if (r == null) db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
            f, mn, kind, c, CONSOLIDATE, ACTIVE, "dono:explicito", now, now);
        else db.update("UPDATE lexicon SET state = ?, cues = ?, source = ?, evidence = MAX(evidence, ?), updated = ? WHERE id = ?", ACTIVE, c, "dono:explicito", CONSOLIDATE, now, r.num("id"));
        // A meaning taught without context is the default: an earlier default without context gives way to it.
        if (cues.isEmpty()) db.update("UPDATE lexicon SET state = ?, updated = ? WHERE form = ? AND meaning != ? AND state = ? AND (cues IS NULL OR cues = '')", REJECTED, now, f, mn, ACTIVE);
        apply(f);
    }

    /**
     * A meaning another authorized app learned from the owner (JARVIS: "zap" = "whatsapp"). It never overrides what
     * the owner taught here and is not used until the owner confirms it on the vocabulary screen.
     * Returns "candidate", "exists" (already active or waiting) or "refused".
     */
    public synchronized String suggest(String form, String meaning, String client) {
        String f = Text.fold(form), mn = Text.fold(meaning);
        if (f.isEmpty() || mn.isEmpty() || f.equals(mn) || f.length() > 24 || mn.length() > 60 || !Redactor.redact(f + " " + mn).equals(f + " " + mn)) return "refused";
        Db.Row r = db.first("SELECT state FROM lexicon WHERE form = ? AND meaning = ?", f, mn);
        if (r != null) return REJECTED.equals(r.str("state")) ? "refused" : "exists";
        long now = clock.getAsLong();
        db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
            f, mn, kindOf(f, mn), null, 0, CANDIDATE, "cliente:" + client, now, now);
        return "candidate";
    }

    /** Suggestions from other apps waiting for the owner. */
    public List<Entry> suggestions() {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM lexicon WHERE state = ? AND source LIKE 'cliente:%' ORDER BY updated DESC", CANDIDATE)) out.add(new Entry(r));
        return out;
    }

    /** What the owner confirmed for a sentence heard this way before, or null. */
    public synchronized String heard(String sentence) {
        Db.Row r = db.first("SELECT meaning FROM lexicon WHERE form = ? AND kind = ? AND state = ?", heardForm(sentence), HEARD, ACTIVE);
        return r == null ? null : r.str("meaning");
    }

    /** The owner answered "sim" (or "não") to "você quis dizer …?". A refused pair is not asked again. */
    public synchronized void heardAs(String sentence, String meaning, boolean yes) {
        String f = heardForm(sentence);
        if (f.isEmpty() || f.length() > 80 || !Redactor.redact(sentence).equals(sentence)) return;
        long now = clock.getAsLong();
        db.update("DELETE FROM lexicon WHERE form = ? AND kind = ? AND (meaning = ? OR state = ?)", f, HEARD, meaning, yes ? ACTIVE : "");
        db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
            f, meaning, HEARD, null, CONSOLIDATE, yes ? ACTIVE : REJECTED, "dono:voz", now, now);
    }

    /**
     * A sentence nobody understood, and the everyday order said right after it that sounds alike: one piece of evidence that
     * this voice says the order that way. Used only after {@link #CONSOLIDATE} times, and only for orders of the fixed list.
     */
    public synchronized void heardThen(String missed, String order) {
        String f = heardForm(missed);
        if (f.isEmpty() || f.length() > 80 || !tech.elonext.ai.voice.HeardRepair.alike(missed, order)) return;
        evidence(f, order, Collections.<String>emptyList(), HEARD, clock.getAsLong());
    }

    public synchronized boolean heardRefused(String sentence, String meaning) {
        return db.first("SELECT id FROM lexicon WHERE form = ? AND kind = ? AND meaning = ? AND state = ?", heardForm(sentence), HEARD, meaning, REJECTED) != null;
    }

    private static String heardForm(String sentence) { return String.join(" ", Text.words(sentence)); }

    /** Owner's correction: that meaning is never used again from inference. Returns rows changed. */
    public synchronized int reject(String form, String meaning) {
        String f = Text.fold(form), mn = Text.fold(meaning);
        long now = clock.getAsLong();
        int n = db.update("UPDATE lexicon SET state = ?, updated = ? WHERE form = ? AND meaning = ?", REJECTED, now, f, mn);
        boolean builtIn = normalizer.meanings(f).contains(mn) && Normalizer.builtIn().containsKey(f) && mn.equals(Normalizer.builtIn().get(f));
        if (n == 0 && builtIn) {
            db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
                f, mn, ABBREVIATION, null, 0, REJECTED, "dono:correcao", now, now);
            n = 1;
        }
        normalizer.unsense(f, mn);
        apply(f);
        return n;
    }

    /** Forgets every meaning of a form (it is then read as written). */
    public synchronized int forget(String form) {
        String f = Text.fold(form);
        for (Db.Row r : db.query("SELECT meaning FROM lexicon WHERE form = ? AND meaning IS NOT NULL", f)) normalizer.unsense(f, r.str("meaning"));
        return db.update("DELETE FROM lexicon WHERE form = ?", f);
    }

    /** One row of the vocabulary screen. */
    public static final class Entry {
        public final String form, meaning, kind, state, source; public final List<String> cues; public final int evidence; public final long updated;
        Entry(Db.Row r) {
            form = r.str("form"); meaning = r.str("meaning"); kind = r.str("kind"); state = r.str("state"); source = r.str("source");
            cues = cues(r.str("cues")); evidence = (int) r.num("evidence"); updated = r.num("updated");
        }
        @Override public String toString() { return form + " = " + (meaning == null ? "?" : meaning) + " (" + state + ", " + evidence + ")"; }
    }

    public List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM lexicon ORDER BY state, form")) out.add(new Entry(r));
        return out;
    }

    public List<Entry> active() {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM lexicon WHERE state = ? AND meaning IS NOT NULL ORDER BY form", ACTIVE)) out.add(new Entry(r));
        return out;
    }

    /** Abbreviations seen but not yet understood, most frequent first. */
    public List<Entry> unknown() {
        List<Entry> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM lexicon WHERE meaning IS NULL AND state = ? ORDER BY evidence DESC, updated DESC", CANDIDATE)) out.add(new Entry(r));
        return out;
    }

    /**
     * The shared dictionary for another authorized app (JARVIS through the Neural Bridge): versioned JSON with the
     * active meanings only. Candidates, rejected meanings and the word counts never leave.
     */
    public String export() {
        StringBuilder b = new StringBuilder("{\"format\":\"elonext.lexicon\",\"version\":1,\"entries\":[");
        boolean first = true;
        for (Entry e : active()) {
            if (HEARD.equals(e.kind)) continue;   // how the owner's voice sounds stays here
            if (!first) b.append(',');
            first = false;
            b.append("{\"form\":").append(Json.quote(e.form)).append(",\"meaning\":").append(Json.quote(e.meaning))
             .append(",\"kind\":").append(Json.quote(e.kind)).append(",\"cues\":").append(Json.quote(String.join(" ", e.cues)))
             .append(",\"updated\":").append(e.updated).append('}');
        }
        return b.append("]}").toString();
    }

    /**
     * How the owner writes, from the word counts: share of abbreviations and slang among the words used. Used to
     * adapt the tone of generated answers; never to decide permissions.
     */
    public double informality() {
        long total = 0, informal = 0;
        for (Db.Row r : db.query("SELECT word, count FROM lexicon_words")) {
            long c = r.num("count");
            total += c;
            String w = r.str("word");
            if (normalizer.known(w) || db.first("SELECT id FROM lexicon WHERE form = ? AND state = ?", w, ACTIVE) != null) informal += c;
        }
        return total < 40 ? Double.NaN : (double) informal / total;
    }

    private volatile String style;
    private volatile int styleAge = Integer.MAX_VALUE;

    /** A hint for the answer's tone, or null when there is not enough to say. Recomputed every 25 messages. */
    public String styleHint() {
        if (styleAge < 25) return style;
        styleAge = 0;
        double i = informality();
        style = Double.isNaN(i) ? null : i >= 0.08 ? STYLE_INFORMAL : null;
        return style;
    }

    static final String STYLE_INFORMAL = "O dono escreve de forma informal e abreviada: responda em português do Brasil, direto, em frases curtas e naturais, sem formalidade.";

    // ---- internals ----

    private void apply(String form) {
        String f = Text.fold(form);
        for (String m : normalizer.meanings(f)) if (!Normalizer.builtIn().containsKey(f) || !m.equals(Normalizer.builtIn().get(f))) normalizer.unsense(f, m);
        for (Db.Row r : db.query("SELECT meaning, cues FROM lexicon WHERE form = ? AND state = ? AND meaning IS NOT NULL AND kind != ?", f, ACTIVE, HEARD))
            normalizer.sense(f, r.str("meaning"), cues(r.str("cues")));
        // A built-in meaning the owner rejected stays off until the owner teaches a meaning for the form again.
        normalizer.disable(f, db.first("SELECT id FROM lexicon WHERE form = ? AND state = ? AND source = 'dono:correcao'", f, REJECTED) != null
            && db.first("SELECT id FROM lexicon WHERE form = ? AND state = ?", f, ACTIVE) == null);
    }

    /** Adds one piece of inferred evidence; returns "form = meaning" when it just became active. */
    private String evidence(String form, String meaning, List<String> cues, String kind, long now) {
        Db.Row r = db.first("SELECT id, evidence, state FROM lexicon WHERE form = ? AND meaning = ?", form, meaning);
        if (r != null && REJECTED.equals(r.str("state"))) return null;   // the owner said no: inference never brings it back
        if (r != null && ACTIVE.equals(r.str("state"))) return null;
        if (r != null && db.first("SELECT id FROM lexicon WHERE id = ? AND source LIKE 'cliente:%'", r.num("id")) != null) return null;   // waits for the owner
        long id;
        int ev;
        if (r == null) {
            id = db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES (?,?,?,?,?,?,?,?,?)",
                form, meaning, kind, String.join(" ", cues), 1, CANDIDATE, "dono:contexto", now, now);
            ev = 1;
        } else {
            id = r.num("id");
            ev = (int) r.num("evidence") + 1;
            db.update("UPDATE lexicon SET evidence = ?, updated = ? WHERE id = ?", ev, now, id);
        }
        if (ev < CONSOLIDATE) return null;
        // Consolidate only when no other meaning of the same form has as much evidence (ambiguous otherwise).
        Db.Row rival = db.first("SELECT id FROM lexicon WHERE form = ? AND id != ? AND meaning IS NOT NULL AND state != ? AND evidence >= ?", form, id, REJECTED, ev);
        if (rival != null) return null;
        db.update("UPDATE lexicon SET state = ?, updated = ? WHERE id = ?", ACTIVE, now, id);
        db.update("DELETE FROM lexicon WHERE form = ? AND meaning IS NULL", form);
        return form + " = " + meaning;
    }

    private void count(List<String> words, long now) {
        for (String w : new HashSet<>(words)) {
            if (w.length() < 2 || w.length() > 24 || !w.chars().allMatch(Character::isLetter)) continue;
            if (db.update("UPDATE lexicon_words SET count = count + 1, last = ? WHERE word = ?", now, w) == 0)
                db.insert("INSERT INTO lexicon_words(word, count, last) VALUES (?,?,?)", w, 1, now);
        }
        if (db.count("SELECT COUNT(*) FROM lexicon_words") > MAX_WORDS)
            db.update("DELETE FROM lexicon_words WHERE word IN (SELECT word FROM lexicon_words ORDER BY count, last LIMIT 500)");
    }

    private boolean seenRecently(String form, List<String> words) {
        if (words.contains(form)) return true;
        for (List<String> l : recent) if (l.contains(form)) return true;
        return false;
    }

    /** True for short consonant clusters typical of written slang ("vdd", "flw", "dnv"), not ordinary words. */
    static boolean looksAbbreviated(String w) {
        if (w.length() < 2 || w.length() > 5 || !w.chars().allMatch(Character::isLetter)) return false;
        int vowels = 0;
        for (char c : w.toCharArray()) if ("aeiouy".indexOf(c) >= 0) vowels++;
        return vowels == 0;
    }

    /** A run of 1–3 words in this message whose initial and consonants contain the abbreviation in order. */
    static String expansion(String form, List<String> words) {
        String best = null;
        for (int i = 0; i < words.size(); i++) {
            StringBuilder phrase = new StringBuilder();
            for (int j = i; j < Math.min(words.size(), i + 3); j++) {
                if (j > i) phrase.append(' ');
                phrase.append(words.get(j));
                String p = phrase.toString();
                if (p.equals(form) || looksAbbreviated(words.get(j))) break;
                if (skeletonMatches(form, p) && (best == null || p.length() < best.length())) best = p;
            }
        }
        return best;
    }

    /** "vdd" vs "verdade": same first letter, every letter of the abbreviation found in order, last consonant shared. */
    static boolean skeletonMatches(String form, String phrase) {
        String p = phrase.replace(" ", "");
        if (p.length() <= form.length() + 1 || p.charAt(0) != form.charAt(0)) return false;
        int k = 0;
        for (int i = 0; i < p.length() && k < form.length(); i++) if (p.charAt(i) == form.charAt(k)) k++;
        if (k < form.length()) return false;
        // every consonant of a single word must be accounted for, loosely: at most two consonants unexplained
        String cons = p.replaceAll("[aeiou]", "");
        int unexplained = Math.max(0, cons.length() - form.length());
        return phrase.indexOf(' ') > 0 ? initialsCover(form, phrase) : unexplained <= 2;
    }

    private static boolean initialsCover(String form, String phrase) {
        String[] ws = phrase.split(" ");
        StringBuilder initials = new StringBuilder();
        for (String w : ws) initials.append(w.charAt(0));
        int k = 0;
        for (int i = 0; i < form.length(); i++) if (k < initials.length() && form.charAt(i) == initials.charAt(k)) k++;
        return k == ws.length;   // each word of the phrase starts a letter of the abbreviation
    }

    /** Everyday words one letter away from others: "quem" is not a slip of "que", nor "mais" of "mas". */
    private static final Set<String> NOT_TYPO = new HashSet<>(Arrays.asList(("quem qual quais mais meia meio meus minha minhas nossa nosso para pela pelo pode pude como come onde este esta esse essa isso isto "
        + "aqui agora antes hoje ontem tudo toda todo todas todos nada cada caso casa coisa conta canta fala fale falo fica fico foto tenho tinha tempo time tipo dela dele dias mesa mesmo muito vale vejo vida vivo cara carro certo "
        + "novo nove sete seis dois tres pais mundo amor amigo amiga filho filha irmao irma primo prima gato pato pata bola bolo copo corpo porta porto tarde parte perto bom boas nota nome fome homem hora obra letra leite noite peito").split(" ")));

    private String frequentNeighbour(String w) {
        String best = null; long bestCount = 0;
        for (Db.Row r : db.query("SELECT word, count FROM lexicon_words WHERE count >= ? AND word LIKE ? AND LENGTH(word) BETWEEN ? AND ?",
                FREQUENT, w.substring(0, 1) + "%", Math.max(4, w.length() - 1), w.length() + 1)) {
            String c = r.str("word");
            if (c.equals(w) || Text.distance(c, w, 1) > 1) continue;
            if (r.num("count") > bestCount) { best = c; bestCount = r.num("count"); }
        }
        return best;
    }

    /** The word of the previous message closest to the correction "*lembre" (at most two edits, same first letter). */
    private static String closest(List<String> previous, String right) {
        String best = null; int d = 3;
        for (String w : previous) {
            if (w.equals(right) || w.charAt(0) != right.charAt(0)) continue;
            int x = Text.distance(w, right, 2);
            if (x < d) { best = w; d = x; }
        }
        return best;
    }

    private static String kindOf(String form, String meaning) {
        if (meaning.indexOf(' ') < 0 && Text.distance(form, meaning, 2) <= 2 && form.length() >= 4) return TYPO;
        return looksAbbreviated(form) ? ABBREVIATION : SLANG;
    }

    static List<String> cues(String s) {
        if (s == null || s.trim().isEmpty()) return Collections.emptyList();
        return Arrays.asList(s.trim().split("\\s+"));
    }
}
