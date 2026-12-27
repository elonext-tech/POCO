package tech.elonext.ai.learning;

import tech.elonext.ai.language.*;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.*;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.*;

/**
 * Authorized continuous learning without touching model weights (MASTER §20). Every learned item is a
 * journal row that can be listed, paused, rolled back or deleted, and is replayed into the
 * normalizer/classifier at start (experience replay). Guards: rate limit per hour, no vocabulary that
 * would rewrite into sensitive verbs, no learning from document or tool text (source must be the user).
 * Intent corrections (§10) also pass a protection against bad learning: a correction that contradicts what
 * was known waits for a second, identical confirmation; one that makes the classifier miss sentences of the
 * protected {@link Intents#CANARY} set is undone and kept only as a rejected candidate; each intent has a cap
 * of learned examples. Negative feedback is recorded as a doubt and never learned by itself. Model weights
 * of the LLM are never trained.
 */
public final class LearningEngine {
    public static final String VOCABULARY = "vocabulary", INTENT = "intent_example", ROUTINE = "routine", CORRECTION = "correction";

    private final Db db;
    private final LongSupplier clock;
    private final Normalizer normalizer;
    private final IntentModel classifier;
    private volatile boolean paused;
    private static final int MAX_PER_HOUR = 60;
    /** Learned examples kept per intent; beyond this a correction is refused (no flooding one class). */
    public static final int MAX_PER_INTENT = 150;
    /** Canary tolerance: one update may cost at most 1 sentence, and all updates together at most 2. */
    static final int CANARY_STEP = 1, CANARY_TOTAL = 2;
    private boolean canaryCheck = true;
    private int canaryBaseline = -1;
    private List<String[]> canary;
    private static final Pattern SENSITIVE = Pattern.compile("\\b(apag\\w*|delet\\w*|envi\\w*|mand\\w*|lig\\w*|pag\\w*|transfer\\w*|compr\\w*|desinstal\\w*|format\\w*|senha)\\b");

    public LearningEngine(Db db, LongSupplier clock, Normalizer normalizer, IntentModel classifier) {
        this.db = db; this.clock = clock; this.normalizer = normalizer; this.classifier = classifier;
    }

    public void setPaused(boolean p) { paused = p; }
    public boolean paused() { return paused; }

    /** Loads the seed set and replays every active learned item. Returns the number replayed. */
    public int load() {
        for (String[] s : Intents.SEED) classifier.learn(s[0], normalizer.normalize(s[1]));
        for (String[] s : Intents.SEED_2) classifier.learn(s[0], normalizer.normalize(s[1]));
        List<Db.Row> journal = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, kind, key, payload FROM learned_skills WHERE status = 'active' ORDER BY id")) {
            // Versions up to 0.7.2 took "o que significa vdd?" for a lesson ("o que" = "verdade") and broke every question.
            if (harmful(r.str("kind"), r.str("key"))) {
                db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ?", r.num("id"));
                continue;
            }
            journal.add(r);
        }
        List<Db.Row> examples = db.query("SELECT intent, text FROM intent_examples");
        // The canary baseline is the seeds' own score, measured before the journal is replayed: the "all updates
        // together" tolerance then counts the corrections of every session, instead of starting over at each restart
        // (ExperienceReplayTest). The vocabulary is replayed first, so the canary is normalized as it will be used.
        for (Db.Row r : journal) if (VOCABULARY.equals(r.str("kind"))) apply(r.str("kind"), r.str("key"), r.str("payload"));
        canary = new ArrayList<>();
        for (String[] c : Intents.CANARY) canary.add(new String[] {c[0], normalizer.normalize(c[1])});
        boolean replaysIntents = !examples.isEmpty();
        for (Db.Row r : journal) replaysIntents |= INTENT.equals(r.str("kind"));
        int seedsOnly = -1;
        if (replaysIntents) {
            if (classifier instanceof IntentLearner) ((IntentLearner) classifier).fit();
            seedsOnly = canaryCorrect();
        }
        int n = 0;
        for (Db.Row r : journal) {
            if (!VOCABULARY.equals(r.str("kind"))) apply(r.str("kind"), r.str("key"), r.str("payload"));
            n++;
        }
        for (Db.Row r : examples) { classifier.learn(r.str("intent"), r.str("text")); n++; }
        if (classifier instanceof IntentLearner) ((IntentLearner) classifier).fit();
        canaryBaseline = replaysIntents ? seedsOnly : canaryCorrect();
        return n;
    }

    /** Number of protected verification sentences the classifier gets right now. */
    public int canaryCorrect() {
        if (canary == null) return 0;
        int ok = 0;
        for (String[] c : canary) if (c[0].equals(classifier.predict(c[1]).intent)) ok++;
        return ok;
    }
    public int canaryBaseline() { return canaryBaseline; }
    public int canarySize() { return canary == null ? 0 : canary.size(); }

    /** Turns the canary check off; only for measuring what the guard prevents (LearningGuardTest). */
    public void setCanaryCheck(boolean on) { canaryCheck = on; }

    /** A lesson that would break every question; it is dropped on load and refused from a restored copy. */
    public static boolean harmful(String kind, String key) { return VOCABULARY.equals(kind) && QUESTION_WORD.matcher(key).matches(); }

    /** Puts to use the active lessons added after an id (a restored copy), without repeating the ones already loaded. */
    public int replay(long afterId) {
        int n = 0;
        for (Db.Row r : db.query("SELECT kind, key, payload FROM learned_skills WHERE status = 'active' AND id > ? ORDER BY id", afterId)) { apply(r.str("kind"), r.str("key"), r.str("payload")); n++; }
        if (n > 0 && classifier instanceof IntentLearner) ((IntentLearner) classifier).fit();
        return n;
    }

    private void apply(String kind, String key, String payload) {
        if (kind.equals(VOCABULARY)) normalizer.learn(key, payload);
        else if (kind.equals(INTENT)) classifier.learn(payload, key);
    }

    private void unapply(String kind, String key, String payload) {
        if (kind.equals(VOCABULARY)) normalizer.unlearn(key);
        else if (kind.equals(INTENT)) classifier.unlearn(payload, key);
    }

    public static final class Result {
        public final boolean accepted; public final long id; public final String message;
        Result(boolean a, long id, String m) { accepted = a; this.id = id; message = m; }
    }

    private Result guard(String source) {
        if (paused) return new Result(false, 0, "O aprendizado está pausado.");
        if (!source.startsWith("usuário")) return new Result(false, 0, "Só aprendo com pedidos diretos do proprietário.");
        long since = clock.getAsLong() - 3_600_000L;
        long recent = db.count("SELECT COUNT(*) FROM learned_skills WHERE created > ? AND kind != 'routine'", since)
            + db.count("SELECT COUNT(*) FROM learning_candidates WHERE created > ? AND status IN ('pending','rejected')", since);
        if (recent >= MAX_PER_HOUR) return new Result(false, 0, "Limite de aprendizados por hora atingido; tente mais tarde.");
        return null;
    }

    private static final Pattern TEACH = Pattern.compile("^(?:quando eu (?:disser|falar)|se eu (?:disser|falar)) (.{1,40}?)(?:,)? (?:quero dizer|significa|e o mesmo que|entenda) (.{1,60})$");
    private static final Pattern MEANS = Pattern.compile("^(?:aprenda que )?(.{1,40}?) (?:significa|quer dizer|e o mesmo que) (.{1,60})$");

    /** Words that open a question: never the word being taught ("o que significa vdd?" asks, it does not teach). */
    private static final Pattern QUESTION_WORD = Pattern.compile("^(?:e |mas |me diz |me diga |sabe |voce sabe |fala |diz )?(?:(?:a |o )?(?:que|qual|quais|quem|quando|onde|como|quanto|quantos|quantas)|por que|porque|oque|oq|isso|isto|aquilo|ele|ela)(?: (?:e que|que|e|isso|isto|essa palavra|esta palavra|a palavra|a sigla|a expressao))?$");

    /** "tipo, o que significa FPS", "meu marido perguntou o que quer dizer FGTS": asked in the middle of the talk. */
    private static final Pattern ASKS = Pattern.compile("(?:^|[ ,:])(?:o que|oque|oq|qual|quem|por que)$|(?:^| )(?:pergunt\\w+|lembr\\w+|explic\\w+)\\b");

    /** "FGTS significa oq?", "isso quer dizer o quê": the question at the end asks, it does not teach. */
    private static final Pattern ASKS_AFTER = Pattern.compile("^(?:o )?(?:que|oq|oque|q|qual|quem|quando|onde|como)(?: (?:mesmo|ai|exatamente|entao|isso))*$");

    /** Recognizes "quando eu disser X, quero dizer Y" / "X significa Y"; returns null when it is not a teaching command. */
    public Result teach(String normalized, String source) {
        Matcher m = TEACH.matcher(normalized);
        if (!m.matches()) m = MEANS.matcher(normalized);
        if (!m.matches() || QUESTION_WORD.matcher(m.group(1).trim()).matches() || ASKS.matcher(m.group(1)).find() || ASKS_AFTER.matcher(Text.fold(m.group(2))).matches()) return null;
        return learnVocabulary(m.group(1).replaceAll("^\"|\"$", ""), m.group(2).replaceAll("^\"|\"$", ""), source);
    }

    public Result learnVocabulary(String from, String to, String source) {
        Result g = guard(source);
        if (g != null) return g;
        String f = Text.fold(from), t = Text.fold(to);
        if (f.isEmpty() || t.isEmpty() || f.equals(t) || QUESTION_WORD.matcher(f).matches()) return new Result(false, 0, "Não entendi o que devo aprender.");
        if (SENSITIVE.matcher(t).find() && !SENSITIVE.matcher(f).find())
            return new Result(false, 0, "Por segurança não crio atalhos de vocabulário para ações sensíveis (apagar, enviar, ligar, pagar). Diga a ação por extenso.");
        Db.Row existing = db.first("SELECT id, payload FROM learned_skills WHERE kind = ? AND key = ? AND status = 'active'", VOCABULARY, f);
        if (existing != null) db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ?", existing.num("id"));
        long id = db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)", VOCABULARY, f, t, "active", source, clock.getAsLong(), 0.9);
        normalizer.learn(f, t);
        return new Result(true, id, "Aprendido: quando você disser \"" + from.trim() + "\", vou entender \"" + to.trim() + "\".");
    }

    /** Correction of an intent ("não, isso era um lembrete"): the example is learned only for non-device intents. */
    public Result learnIntent(String normalizedText, String intent, String source) {
        Result g = guard(source);
        if (g != null) return g;
        if (Intents.DEVICE.equals(intent)) return new Result(false, 0, "Ações no aparelho não são aprendidas automaticamente; o aplicativo cliente decide e pede confirmação.");
        if (!classifier.intents().contains(intent)) return new Result(false, 0, "Intenção desconhecida.");
        if (normalizedText.trim().isEmpty()) return new Result(false, 0, "Não há frase para aprender.");
        if (db.count("SELECT COUNT(*) FROM learned_skills WHERE kind = ? AND payload = ? AND status = 'active'", INTENT, intent) >= MAX_PER_INTENT)
            return new Result(false, 0, "Já aprendi muitos exemplos de " + intent + "; desfaça alguns em Aprendizado antes de ensinar mais.");
        if (db.first("SELECT id FROM learned_skills WHERE kind = ? AND key = ? AND payload = ? AND status = 'active'", INTENT, normalizedText, intent) != null)
            return new Result(true, 0, "Eu já trato pedidos assim como " + intent + ".");

        // 1. Contradiction with what is known (a seed or an active correction with another label): ask for a confirmation.
        String known = knownLabel(normalizedText);
        List<Db.Row> conflicting = db.query("SELECT id FROM learned_skills WHERE kind = ? AND key = ? AND payload != ? AND status = 'active'", INTENT, normalizedText, intent);
        if (known != null && !known.equals(intent)) {
            Db.Row pending = db.first("SELECT id FROM learning_candidates WHERE text = ? AND intent = ? AND status = 'pending'", normalizedText, intent);
            if (pending == null) {
                long id = db.insert("INSERT INTO learning_candidates(text, intent, reason, source, created, status) VALUES (?,?,?,?,?,?)",
                    normalizedText, intent, "contradiz " + known, source, clock.getAsLong(), "pending");
                return new Result(false, id, "Até agora eu tratava isso como " + known + ". Se tiver certeza de que é " + intent + ", repita a correção e eu aprendo.");
            }
            db.update("UPDATE learning_candidates SET status = 'confirmed' WHERE id = ?", pending.num("id"));
        }

        // 2. Apply, then verify on the protected canary set; undo if it costs more than the tolerance.
        int before = canaryCheck ? canaryCorrect() : 0;
        classifier.learn(intent, normalizedText);
        // Judge the model as it will be after a restart (retrained from the journal), not the single online step,
        // which overreacts to one-word sentences ("salve") and made the canary refuse legitimate corrections.
        if (classifier instanceof IntentLearner) ((IntentLearner) classifier).fit();
        if (canaryCheck && canary != null) {
            int after = canaryCorrect();
            if (after < before - CANARY_STEP || after < canaryBaseline - CANARY_TOTAL) {
                classifier.unlearn(intent, normalizedText);
                long id = db.insert("INSERT INTO learning_candidates(text, intent, reason, source, created, status) VALUES (?,?,?,?,?,?)",
                    normalizedText, intent, "verificação: " + after + "/" + canary.size() + " (antes " + before + ", base " + canaryBaseline + ")", source, clock.getAsLong(), "rejected");
                return new Result(false, id, "Não aprendi essa correção: ela me faria errar outros pedidos que eu já entendia (" + (before - after) + " de " + canary.size() + " frases de verificação). Ela ficou registrada em Aprendizado.");
            }
        }
        for (Db.Row r : conflicting) rollback(r.num("id"));
        long id = db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)", INTENT, normalizedText, intent, "active", source, clock.getAsLong(), 0.8);
        return new Result(true, id, "Entendido, vou tratar pedidos assim como " + intent + ".");
    }

    /** The label the training data gives this exact text (seeds or an active correction), or null. */
    private String knownLabel(String normalizedText) {
        Db.Row r = db.first("SELECT payload FROM learned_skills WHERE kind = ? AND key = ? AND status = 'active' ORDER BY id DESC", INTENT, normalizedText);
        if (r != null) return r.str("payload");
        for (String[][] set : new String[][][] {Intents.SEED, Intents.SEED_2})
            for (String[] s : set) if (normalizer.normalize(s[1]).equals(normalizedText)) return s[0];
        return null;
    }

    /** Negative feedback on an answer: recorded as a doubt to review, never learned automatically. */
    public long recordDoubt(String normalizedText, String intent, String source) {
        if (paused || normalizedText == null || normalizedText.isEmpty()) return 0;
        return db.insert("INSERT INTO learning_candidates(text, intent, reason, source, created, status) VALUES (?,?,?,?,?,?)",
            Text.clip(normalizedText, 300), intent, "feedback negativo", source, clock.getAsLong(), "doubt");
    }

    /** Candidates waiting, rejected or doubtful, newest first: id, status, intent, text, reason. */
    public List<String> candidates(int limit) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, status, intent, text, reason FROM learning_candidates WHERE status != 'confirmed' ORDER BY id DESC LIMIT ?", limit))
            out.add(r.num("id") + "\t" + r.str("status") + "\t" + r.str("intent") + "\t" + r.str("text") + "\t" + r.str("reason"));
        return out;
    }

    public boolean dismissCandidate(long id) { return db.update("DELETE FROM learning_candidates WHERE id = ?", id) > 0; }

    public boolean rollback(long id) {
        Db.Row r = db.first("SELECT kind, key, payload, status FROM learned_skills WHERE id = ?", id);
        if (r == null || !"active".equals(r.str("status"))) return false;
        unapply(r.str("kind"), r.str("key"), r.str("payload"));
        db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ?", id);
        return true;
    }

    /**
     * Undoes everything learned after the given time (e.g. after noticing a bad session). Returns count. Routine
     * usage counts are observations, not learned behaviour, and are left alone (as in {@link #list} and {@link #summary}).
     */
    public int rollbackSince(long since) {
        int n = 0;
        for (Db.Row r : db.query("SELECT id FROM learned_skills WHERE created >= ? AND status = 'active' AND kind != ? ORDER BY id DESC", since, ROUTINE)) if (rollback(r.num("id"))) n++;
        return n;
    }

    public boolean delete(long id) {
        rollback(id);
        return db.update("DELETE FROM learned_skills WHERE id = ?", id) > 0;
    }

    /** The learning state in one read, for Aprendizado (T49): what is active, undone, waiting, and how the canary stands. */
    public static final class Summary {
        /** Active learned items per kind (vocabulary, intent_example, procedure…), routines excluded. */
        public final Map<String, Integer> active;
        public final int rolledBack, pending, rejected, doubts, canaryCorrect, canaryBaseline, canarySize;
        public final boolean paused;
        Summary(Map<String, Integer> active, int rolledBack, int pending, int rejected, int doubts, int canaryCorrect, int canaryBaseline, int canarySize, boolean paused) {
            this.active = Collections.unmodifiableMap(active); this.rolledBack = rolledBack; this.pending = pending; this.rejected = rejected; this.doubts = doubts;
            this.canaryCorrect = canaryCorrect; this.canaryBaseline = canaryBaseline; this.canarySize = canarySize; this.paused = paused;
        }
        public int activeTotal() { int n = 0; for (int v : active.values()) n += v; return n; }
    }

    public Summary summary() {
        Map<String, Integer> active = new TreeMap<>();
        int rolledBack = 0;
        for (Db.Row r : db.query("SELECT kind, status, COUNT(*) AS n FROM learned_skills WHERE kind != 'routine' GROUP BY kind, status")) {
            if ("active".equals(r.str("status"))) active.put(r.str("kind"), (int) r.num("n"));
            else rolledBack += (int) r.num("n");
        }
        int pending = 0, rejected = 0, doubts = 0;
        for (Db.Row r : db.query("SELECT status, COUNT(*) AS n FROM learning_candidates GROUP BY status")) {
            String st = r.str("status");
            if ("pending".equals(st)) pending = (int) r.num("n");
            else if ("rejected".equals(st)) rejected = (int) r.num("n");
            else if ("doubt".equals(st)) doubts = (int) r.num("n");
        }
        return new Summary(active, rolledBack, pending, rejected, doubts, canaryCorrect(), canaryBaseline, canarySize(), paused);
    }

    public List<String> list(int limit) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, kind, key, payload, status, uses FROM learned_skills WHERE kind != 'routine' ORDER BY id DESC LIMIT ?", limit))
            out.add(r.num("id") + "\t" + r.str("kind") + "\t" + r.str("key") + " → " + r.str("payload") + "\t" + r.str("status"));
        return out;
    }

    // ---- routine learning: counts of (intent, hour slot), suggestions only with support ----

    public void observe(String intent, int hourOfDay, int dayOfWeek) {
        if (paused || intent == null || Intents.CHAT.equals(intent)) return;
        String key = intent + "@" + hourOfDay;
        Db.Row r = db.first("SELECT id, uses FROM learned_skills WHERE kind = ? AND key = ?", ROUTINE, key);
        if (r == null) db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence, uses) VALUES (?,?,?,?,?,?,?,1)", ROUTINE, key, Integer.toString(dayOfWeek), "active", "observação", clock.getAsLong(), 0.1);
        else db.update("UPDATE learned_skills SET uses = uses + 1, confidence = MIN(0.95, confidence + 0.1) WHERE id = ?", r.num("id"));
    }

    /** Intents the owner usually asks at this hour (support ≥ minUses). Suggestions are never executed automatically. */
    public List<String> routineSuggestions(int hourOfDay, int minUses) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT key, uses FROM learned_skills WHERE kind = ? AND status = 'active' AND key LIKE ? AND uses >= ? ORDER BY uses DESC LIMIT 3", ROUTINE, "%@" + hourOfDay, minUses))
            out.add(r.str("key").split("@")[0]);
        return out;
    }
}
