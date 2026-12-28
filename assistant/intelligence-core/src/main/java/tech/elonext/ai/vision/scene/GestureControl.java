package tech.elonext.ai.vision.scene;

import tech.elonext.neural.api.Risk;

/**
 * Turns hand signs seen in successive pictures into at most one command each. A sign counts only when it is the same in
 * {@link #FRAMES} looks in a row over at least {@link #HOLD_MS}; after that it must go away before it can count again, so a
 * hand left open does not repeat. It works only between {@link #start} and {@link #stop}, the camera session the owner
 * opened, and it is not proof of who is there: a sign never authorizes anything sensitive ({@link #mayConfirm}).
 */
public final class GestureControl {
    public enum Command { PAUSE, CONTINUE, END, INTERRUPT }

    public static final int FRAMES = 3, RELEASE = 2;
    public static final long HOLD_MS = 600;
    /** Two looks farther apart than this are not the same movement. */
    static final long GAP_MS = 2500;

    private boolean on;
    private HandSign current = HandSign.NONE, done = HandSign.NONE;
    private int count, away;
    private long since, last;

    public synchronized void start() { on = true; reset(); }

    public synchronized void stop() { on = false; reset(); }

    private void reset() { current = done = HandSign.NONE; count = away = 0; since = last = 0; }

    /** One look: the sign seen ({@link HandSign#NONE} for no hand or no clear sign). Returns the command, or null. */
    public synchronized Command see(HandSign sign, long at) {
        if (!on) return null;
        if (sign == null) sign = HandSign.NONE;
        if (done != HandSign.NONE) {   // the last one still has to be let go
            if (sign == done) { away = 0; last = at; return null; }
            if (++away < RELEASE) return null;
            done = HandSign.NONE;
        }
        if (sign == HandSign.NONE || sign != current || at - last > GAP_MS) { current = sign; count = sign == HandSign.NONE ? 0 : 1; since = last = at; return null; }
        last = at;
        if (++count < FRAMES || at - since < HOLD_MS) return null;
        done = sign;
        current = HandSign.NONE;
        count = away = 0;
        return command(sign);
    }

    /** True while a sign is being held but has not counted yet: the next look should come sooner. */
    public synchronized boolean pending() { return on && count > 0; }

    static Command command(HandSign s) {
        switch (s) {
            case OPEN: return Command.PAUSE;
            case THUMB_UP: return Command.CONTINUE;
            case FIST: return Command.END;
            case TWO: return Command.INTERRUPT;
            default: return null;
        }
    }

    /** Only the thumb may answer "yes", and only to something that reads or can be undone. Anything else needs the usual confirmation. */
    public static boolean mayConfirm(Command c, Risk risk) { return c == Command.CONTINUE && (risk == Risk.READ_ONLY || risk == Risk.REVERSIBLE); }
}
