package tech.elonext.ai.design;

/**
 * Chooses which of the nine states the character shows, from what the assistant is really doing now, the outcome of the
 * last request and the owner's sound preference. Sound off never hides work: SILENT only replaces the plain rest.
 * An outcome plays once: it is held for {@link #HOLD} ms even when the microphone reopens at once, and stays as a still
 * icon while the assistant rests. The same outcome is never started twice.
 */
public final class RobotDirector {
    public static final long HOLD = 900;

    private RobotState live = RobotState.IDLE, outcome;
    private boolean muted;
    private long since;
    private int serial;

    /** What is happening now. A new piece of work (thinking or executing) ends the previous outcome. */
    public void live(AssistantState s) {
        RobotState next = s == null ? RobotState.IDLE : s.robot;
        if (next == live) return;
        live = next;
        if (next == RobotState.THINKING || next == RobotState.EXECUTING) outcome = null;
    }

    /** The request ended. Null or a plain answer clears what was there. */
    public void outcome(RobotState result, long now) {
        outcome = result != null && result.oneShot() ? result : null;
        since = now;
        if (outcome != null) serial++;
    }

    public void clear() { outcome = null; }

    public void muted(boolean on) { muted = on; }

    public boolean muted() { return muted; }

    /** Changes with each new outcome, so the view knows a second success from a redraw of the first. */
    public int serial() { return serial; }

    public RobotState shown(long now) {
        boolean resting = live == RobotState.IDLE;
        if (outcome != null && (resting || now - since < HOLD)) return outcome;
        return resting && muted ? RobotState.SILENT : live;
    }

    /** Milliseconds until the shown state changes by itself, or 0 when it will not. */
    public long pending(long now) { return outcome != null && live != RobotState.IDLE && now - since < HOLD ? HOLD - (now - since) : 0; }
}
