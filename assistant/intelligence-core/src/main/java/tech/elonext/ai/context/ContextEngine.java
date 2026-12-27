package tech.elonext.ai.context;

import tech.elonext.ai.util.Text;
import java.util.*;

/**
 * Working memory (L0/L1) and context window management (MASTER §14): keeps the active conversation,
 * selects the recent turns that fit the token budget, keeps a progressive summary of older turns and
 * tracks the current subject and entities for reference resolution. Never sends the whole history.
 */
public final class ContextEngine {
    public static final class Turn {
        /** text: what the person said; prompt: the exact bytes sent to the model for this turn (prefix reuse). */
        public final String role, text, prompt; public final long at;
        Turn(String r, String t, String p, long at) { role = r; text = t; prompt = p == null ? t : p; this.at = at; }
    }

    /** A mention kept for reference resolution, with the user turn it belongs to. */
    public static final class Remembered {
        public final Mentions.Mention mention; public final int turn; public final long at;
        Remembered(Mentions.Mention m, int turn, long at) { mention = m; this.turn = turn; this.at = at; }
    }

    /** What the previous request was understood as and what it did, for follow-ups, corrections and "cancela isso". */
    public static final class Frame {
        public final String understood, intent, route;
        public final long at;
        /** Follow-ups and corrections attach only to requests that were carried out (not refused or asked back). */
        public final boolean actionable;
        public final Long reminderId, memoryId;
        public final boolean memoryCreated;
        /** Exact numeric result of a calculation (plain decimal), or null. */
        public final String result;
        public Frame(String understood, String intent, String route, long at, boolean actionable, Long reminderId, Long memoryId, boolean memoryCreated, String result) {
            this.understood = understood; this.intent = intent; this.route = route; this.at = at; this.actionable = actionable;
            this.reminderId = reminderId; this.memoryId = memoryId; this.memoryCreated = memoryCreated; this.result = result;
        }
    }

    /** A clarifying question waiting for the person's choice ("é a Ana ou a Maria?"). */
    public static final class Pending {
        public final String text; public final Dialogue.Ambiguity ambiguity; public final long at;
        public Pending(String text, Dialogue.Ambiguity ambiguity, long at) { this.text = text; this.ambiguity = ambiguity; this.at = at; }
    }

    private final Deque<Turn> turns = new ArrayDeque<>();
    private final int maxTurns;
    private String summary = "";
    private String subject = "";
    private final Map<String, String> lastEntity = new LinkedHashMap<>();
    private final Deque<Remembered> mentions = new ArrayDeque<>();
    private int userTurns;
    private Frame frame;
    private Pending pending;
    private String language;

    /** Language the person asked for in this conversation ("en", "fr", …), or null for Portuguese. */
    public synchronized String language() { return language; }
    public synchronized void setLanguage(String code) { language = code; }

    /** The last thing answered in this conversation, or null. */
    public synchronized String lastAnswer() {
        for (Iterator<Turn> it = turns.descendingIterator(); it.hasNext(); ) { Turn t = it.next(); if (t.role.equals("assistant")) return t.text; }
        return null;
    }

    public ContextEngine(int maxTurns) { this.maxTurns = maxTurns; }

    public synchronized void add(String role, String text, long at) { add(role, text, null, at); }

    public synchronized void add(String role, String text, String prompt, long at) {
        turns.addLast(new Turn(role, text, prompt, at));
        // Several at once: the summary opens every prompt, and changing it on each turn made the model read the whole
        // conversation again before each answer (T67: 7 to 10 s on the POCO).
        if (turns.size() > maxTurns) while (turns.size() > Math.max(2, maxTurns * 2 / 3)) {
            Turn old = turns.removeFirst();
            removed++;
            // Progressive extractive summary: keep the first sentence of evicted turns, bounded.
            String first = old.text.split("(?<=[.!?])\\s", 2)[0];
            summary = Text.clip((summary.isEmpty() ? "" : summary + " ") + (old.role.equals("user") ? "Usuário: " : "Assistente: ") + Text.clip(first, 140), 900);
            if (summary.length() >= 900) summary = summary.substring(summary.indexOf(' ', 300) + 1);
        }
        if (role.equals("user")) {
            userTurns++;
            List<String> w = Text.words(text);
            if (w.size() >= 3) subject = Text.clip(text, 120);
        }
    }

    public synchronized void clear() { turns.clear(); removed = windowStart = 0; summary = ""; subject = ""; lastEntity.clear(); language = null; resetTopic(); }

    /** A change of subject: earlier references, the last request and any pending question no longer apply. History stays. */
    public synchronized void resetTopic() { mentions.clear(); frame = null; pending = null; lastEntity.clear(); }

    /** Records the mentions of the current user turn (call after {@link #add} of that turn). */
    public synchronized void noteMentions(List<Mentions.Mention> found, long at) {
        for (Mentions.Mention m : found) mentions.addLast(new Remembered(m, userTurns, at));
        while (mentions.size() > 32) mentions.removeFirst();
    }

    /** Mentions of the last {@code maxTurns} user turns not older than {@code windowMs}, oldest first. */
    public synchronized List<Remembered> recentMentions(long now, long windowMs, int maxTurns) {
        List<Remembered> out = new ArrayList<>();
        for (Remembered r : mentions) if (now - r.at <= windowMs && userTurns - r.turn < maxTurns) out.add(r);
        return out;
    }

    public synchronized int userTurns() { return userTurns; }
    public synchronized Frame frame() { return frame; }
    public synchronized void setFrame(Frame f) { frame = f; }
    public synchronized Pending pending() { return pending; }
    public synchronized void setPending(Pending p) { pending = p; }

    public synchronized String summary() { return summary; }
    public synchronized String subject() { return subject; }
    public synchronized int size() { return turns.size(); }

    /**
     * Records a mention by kind: "female", "male" or "person" (unknown gender) go to the reference store used
     * by {@link Dialogue}; "thing" is what "isso" refers to.
     */
    public synchronized void mention(String kind, String name) {
        lastEntity.put(kind, name);
        Mentions.Gender g = "female".equals(kind) ? Mentions.Gender.FEMALE : "male".equals(kind) ? Mentions.Gender.MALE : "person".equals(kind) ? Mentions.Gender.UNKNOWN : null;
        if (g != null) noteMentions(Collections.singletonList(Mentions.named(name, g, false)), lastAt());
    }

    private long lastAt() { return turns.isEmpty() ? 0 : turns.getLast().at; }

    /**
     * Resolves "ele", "ela" (and "dele", "nela", …) to the person or thing named in recent turns, with the
     * same rules the orchestrator uses ({@link Dialogue#choose}); "isso" to the last thing. Null when there is
     * no referent or more than one is possible.
     */
    public synchronized String resolveReference(String pronoun) {
        String p = Text.fold(pronoun);
        if (p.matches("isso|isto|aquilo|disso")) return lastEntity.get("thing");
        Mentions.Gender g = p.matches("ela|dela|nela") ? Mentions.Gender.FEMALE : p.matches("ele|dele|nele") ? Mentions.Gender.MALE : null;
        if (g == null) return null;
        long now = mentions.isEmpty() ? 0 : mentions.getLast().at;
        Dialogue.Choice c = Dialogue.choose(g, recentMentions(now, Long.MAX_VALUE, Dialogue.TURNS));
        return c.resolved == null ? null : c.resolved.name;
    }

    /** Turns removed from the front since the conversation began, and the first turn of the current {@link #window}. */
    private long removed, windowStart;

    /**
     * The turns that go to the model. The window grows at the end and keeps its start, so the engine reads only what is
     * new; when it passes {@code maxTokens}, or when the engine has nothing computed ({@code fresh}), it starts again at
     * the newest turns that fit in {@code keepTokens}. The last question and its answer stay whenever they fit at all.
     */
    public synchronized List<Turn> window(int maxTokens, int keepTokens, boolean fresh) {
        List<Turn> all = new ArrayList<>(turns);
        int from = (int) Math.max(0, windowStart - removed);
        if (fresh || cost(all, from) > maxTokens) {
            int last = Math.max(0, all.size() - 2);
            int f = all.size();
            while (f > 0 && cost(all, f - 1) <= (f - 1 >= last ? maxTokens : keepTokens)) f--;
            while (f < all.size() && !"user".equals(all.get(f).role)) f++;   // an answer without its question says little
            from = f;
            windowStart = removed + from;
        }
        return new ArrayList<>(all.subList(Math.min(from, all.size()), all.size()));
    }

    private static int cost(List<Turn> l, int from) {
        int c = 0;
        for (int i = from; i < l.size(); i++) c += Text.estimateTokens(l.get(i).prompt) + 6;
        return c;
    }

    /** Most recent turns (oldest first) that fit in tokenBudget. */
    public synchronized List<Turn> recent(int tokenBudget) {
        List<Turn> out = new ArrayList<>();
        int used = 0;
        Iterator<Turn> it = turns.descendingIterator();
        while (it.hasNext()) {
            Turn t = it.next();
            int cost = Text.estimateTokens(t.prompt) + 6;
            if (used + cost > tokenBudget) break;
            out.add(0, t);
            used += cost;
        }
        return out;
    }
}
