package tech.elonext.ai.voice;

/**
 * Moderate backchannel while an answer is still being prepared: when nothing is ready to be spoken a
 * while after the owner's turn ended (a model being loaded, a long generation), one short acknowledgement
 * ("Hum, deixa eu ver.") says the turn was heard instead of leaving a silence. It is not an answer and
 * carries no content: the answer follows in the same queue, with the same barge-in.
 *
 * <p>Rationed: at most one per turn, only after {@code delayMs} without a first chunk, at least
 * {@code minTurnsBetween} turns and {@code minGapMs} apart, and never with the same phrase twice in a
 * row. Acknowledgements while the owner is still speaking ("uhum") are not produced: the assistant's
 * voice would compete with the owner's for the microphone and disturb the end-of-turn decision.
 *
 * <p>Thread-safe; the caller enqueues the phrase only when {@link #due} returns one, and calls
 * {@link #answerStarted} under the same lock before queueing the first chunk of the answer, so a
 * filler can never follow the start of the answer.
 */
public final class Backchannel {
    public static final class Config {
        public long delayMs = 1200;
        public int minTurnsBetween = 3;
        public long minGapMs = 45_000;
        /** Still nothing after this long: said in every turn, because by then silence looks like no answer. */
        public long lateMs = 9_000;
    }

    static final String[] PHRASES = {"Hum, deixa eu ver.", "Um instante.", "Só um momento.", "Deixa eu pensar."};

    private final Config c;
    private boolean enabled = true;
    private int turn, lastTurn = Integer.MIN_VALUE / 2;
    private long lastAt = Long.MIN_VALUE / 2;
    private int next;
    private long turnStart;
    private boolean spoken, answered, waited;
    static final String STILL = "Ainda estou vendo isso. Só mais um pouco.";

    public Backchannel(Config config) { c = config; }
    public Backchannel() { this(new Config()); }

    public long delayMs() { return c.delayMs; }
    public long lateMs() { return c.lateMs; }
    public synchronized void setEnabled(boolean on) { enabled = on; }

    /** The owner's turn was handed to the orchestrator. */
    public synchronized void turnStarted(long now) { turn++; turnStart = now; spoken = false; answered = false; waited = false; }

    /** The first chunk of the answer is about to be queued (or the answer has nothing to say). */
    public synchronized void answerStarted() { answered = true; }

    /** The network or the model is slow and nothing was answered yet: one phrase, not rationed between turns; null otherwise. */
    public synchronized String late(long now) {
        if (!enabled || answered || waited || now - turnStart < c.lateMs) return null;
        waited = true;
        return STILL;
    }

    /** The acknowledgement to speak now, or null; marks it as spoken. */
    public synchronized String due(long now) {
        if (!enabled || spoken || answered) return null;
        if (now - turnStart < c.delayMs) return null;
        if (turn - lastTurn < c.minTurnsBetween || now - lastAt < c.minGapMs) return null;
        spoken = true; lastTurn = turn; lastAt = now;
        return PHRASES[next++ % PHRASES.length];
    }
}
