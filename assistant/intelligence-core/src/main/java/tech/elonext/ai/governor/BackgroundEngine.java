package tech.elonext.ai.governor;

import java.util.*;
import java.util.function.LongSupplier;

/**
 * Explicit state machine of the assistant when it runs outside the screen (MASTER §39): one state at a
 * time, only the transitions listed in {@link #ALLOWED}, and every refused transition is counted instead
 * of silently applied. Pausing remembers where it was, so a game or a phone call ends and listening
 * resumes in the same mode. The states describe work that really happens (microphone open, recognizer
 * running, model generating, voice playing); nothing here animates or simulates processing.
 */
public final class BackgroundEngine {
    public enum State { STOPPED, STARTING, IDLE, LISTENING, RECOGNIZING, THINKING, SPEAKING, EXECUTING, PAUSED, RECOVERING, STOPPING }

    /** Why the assistant is paused. A pause for one reason is lifted only by that reason (or by stop). */
    public enum PauseReason { GAME, CALL, THERMAL, MEMORY, OWNER }

    public interface Listener { void changed(State from, State to, String why); }

    private static final Map<State, EnumSet<State>> ALLOWED = new EnumMap<>(State.class);
    static {
        allow(State.STOPPED, State.STARTING);
        allow(State.STARTING, State.IDLE, State.LISTENING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.IDLE, State.LISTENING, State.THINKING, State.SPEAKING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.LISTENING, State.IDLE, State.RECOGNIZING, State.THINKING, State.SPEAKING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.RECOGNIZING, State.IDLE, State.LISTENING, State.THINKING, State.SPEAKING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.THINKING, State.IDLE, State.LISTENING, State.SPEAKING, State.EXECUTING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.EXECUTING, State.THINKING, State.SPEAKING, State.IDLE, State.LISTENING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.SPEAKING, State.IDLE, State.LISTENING, State.THINKING, State.PAUSED, State.RECOVERING, State.STOPPING);
        allow(State.PAUSED, State.IDLE, State.LISTENING, State.RECOVERING, State.STOPPING);
        allow(State.RECOVERING, State.IDLE, State.LISTENING, State.STOPPING);
        allow(State.STOPPING, State.STOPPED);
    }

    private static void allow(State from, State... to) { ALLOWED.put(from, EnumSet.copyOf(Arrays.asList(to))); }

    /** One entry of the recent history shown in Diagnóstico. */
    public static final class Change {
        public final long at; public final State from, to; public final String why;
        Change(long at, State from, State to, String why) { this.at = at; this.from = from; this.to = to; this.why = why; }
        @Override public String toString() { return from + " → " + to + " (" + why + ")"; }
    }

    private final LongSupplier clock;
    private final int historySize;
    private final Deque<Change> history = new ArrayDeque<>();
    private final List<Listener> listeners = new ArrayList<>();
    private State state = State.STOPPED;
    private State resumeTo = State.IDLE;
    private final EnumSet<PauseReason> pausedBy = EnumSet.noneOf(PauseReason.class);
    private int refused;

    public BackgroundEngine(LongSupplier clock, int historySize) { this.clock = clock; this.historySize = Math.max(1, historySize); }

    public synchronized State state() { return state; }
    public synchronized Set<PauseReason> pausedBy() { return Collections.unmodifiableSet(EnumSet.copyOf(pausedBy)); }
    public synchronized int refused() { return refused; }
    public synchronized List<Change> history() { return new ArrayList<>(history); }
    public synchronized void addListener(Listener l) { listeners.add(l); }

    public static boolean allowed(State from, State to) { EnumSet<State> s = ALLOWED.get(from); return s != null && s.contains(to); }

    /**
     * Moves to {@code next} if the transition is allowed. While paused, work states are refused (the
     * microphone is closed and nothing new starts); only resume, recovery and stop leave PAUSED.
     */
    public boolean to(State next, String why) {
        Change c;
        List<Listener> ls;
        synchronized (this) {
            if (next == state) return true;
            if (!allowed(state, next) || (state == State.PAUSED && !pausedBy.isEmpty() && next != State.STOPPING && next != State.RECOVERING)) {
                refused++;
                return false;
            }
            if (next == State.STOPPING || next == State.STOPPED) pausedBy.clear();
            c = record(state, next, why);
            ls = new ArrayList<>(listeners);
        }
        for (Listener l : ls) l.changed(c.from, c.to, c.why);
        return true;
    }

    /** Pauses for a reason. Several reasons may hold at once; the state before the first one is kept. */
    public boolean pause(PauseReason reason) {
        Change c;
        List<Listener> ls;
        synchronized (this) {
            if (state == State.STOPPED || state == State.STOPPING) return false;
            boolean first = pausedBy.isEmpty();
            pausedBy.add(reason);
            if (!first || state == State.PAUSED) return true;
            // Work in progress ends where it is; listening comes back in the mode it had.
            resumeTo = state == State.IDLE || state == State.STARTING ? State.IDLE : State.LISTENING;
            c = record(state, State.PAUSED, "pausa: " + reason);
            ls = new ArrayList<>(listeners);
        }
        for (Listener l : ls) l.changed(c.from, c.to, c.why);
        return true;
    }

    /** Lifts one reason; returns the state the assistant resumed in, or PAUSED if another reason holds. */
    public State resume(PauseReason reason) { return resume(reason, null); }

    /** Same, going first to {@code through}: with the microphone still closed, nobody is told that the assistant already hears. */
    public State resume(PauseReason reason, State through) {
        Change c;
        List<Listener> ls;
        synchronized (this) {
            pausedBy.remove(reason);
            if (state != State.PAUSED || !pausedBy.isEmpty()) return state;
            c = record(State.PAUSED, through != null && allowed(State.PAUSED, through) ? through : resumeTo, "fim da pausa: " + reason);
            ls = new ArrayList<>(listeners);
        }
        for (Listener l : ls) l.changed(c.from, c.to, c.why);
        return c.to;
    }

    public synchronized boolean paused(PauseReason reason) { return pausedBy.contains(reason); }

    private Change record(State from, State to, String why) {
        state = to;
        Change c = new Change(clock.getAsLong(), from, to, why);
        history.addLast(c);
        while (history.size() > historySize) history.removeFirst();
        return c;
    }
}
