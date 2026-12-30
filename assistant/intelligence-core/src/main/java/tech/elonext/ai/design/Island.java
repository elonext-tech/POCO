package tech.elonext.ai.design;

/**
 * GHOST ONE outside the app: which fact goes to the top of the phone. Resting, waiting for the wake word or paused, there
 * is nothing to show and the ordinary quiet notification stays. While a conversation is going on it carries one state, and
 * the outcome stays for a moment. Nothing of what was said or answered goes here: it can be read on the lock screen.
 */
public final class Island {
    /** How long an outcome stays, and the least time between two updates (Android drops an app that sends more). */
    public static final long SUCCESS_MS = 2_500, ERROR_MS = 8_000, GAP_MS = 250;

    private AssistantState live = AssistantState.DESATIVADO;
    private RobotState outcome;
    private long until, sent = -GAP_MS;
    private GhostState shown = GhostState.IDLE;

    public void live(AssistantState s) {
        if (s == live) return;
        live = s;
        if (s.robot == RobotState.THINKING && s != AssistantState.INICIALIZANDO && s != AssistantState.RECUPERANDO || s == AssistantState.EXECUTANDO) outcome = null;   // new work
    }

    public void outcome(RobotState r, long now) {
        outcome = r == RobotState.SUCCESS || r == RobotState.ERROR || r == RobotState.ATTENTION ? r : null;
        until = now + (r == RobotState.SUCCESS ? SUCCESS_MS : r == RobotState.ERROR ? ERROR_MS : 120_000);
    }

    /** The question that waits is shown again, for the time it still has. */
    public void waits(long now, long left) { outcome = RobotState.ATTENTION; until = now + left; }

    /** What to show now; IDLE means leave the top of the phone alone. */
    public GhostState now(long now) {
        if (outcome != null && now >= until) outcome = null;
        // The answer being spoken is shown while it is spoken; the outcome comes after it.
        if (live == AssistantState.RESPONDENDO) return GhostState.RESPONDING;
        if (outcome != null) return GhostState.of(outcome, false, false, true);
        switch (live) {
            case DESATIVADO: case AGUARDANDO: case PAUSADO: case INICIALIZANDO: case RECUPERANDO: case VISAO: return GhostState.IDLE;
            case ERRO: return GhostState.ERROR;
            default: return GhostState.of(live.robot, false, false, true);
        }
    }

    /** Milliseconds until {@link #now} changes by itself; 0 when it will not. */
    public long pending(long now) { return outcome != null && now < until ? until - now : 0; }

    /** Milliseconds to wait before telling the phone; 0: now; -1: it already knows. */
    public long delay(long now) { return now(now) == shown ? -1 : Math.max(0, sent + GAP_MS - now); }

    public GhostState send(long now) { shown = now(now); sent = now; return shown; }

    /** The status chip has room for about seven letters. */
    public static String chip(GhostState s) {
        switch (s) {
            case LISTENING: return "Ouvindo";
            case THINKING: return "Penso";
            case EXECUTING: return "Fazendo";
            case RESPONDING: return "Falando";
            case CONFIRM: return "Sim?";
            case DONE: return "Pronto";
            case ERROR: return "Erro";
            default: return "";
        }
    }
}
