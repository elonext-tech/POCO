package tech.elonext.ai.governor;

/**
 * What to free when Android reports memory (onTrimMemory). Since Android 14 an app only receives UI_HIDDEN (20) and
 * BACKGROUND (40): RUNNING_*, MODERATE and COMPLETE are no longer delivered, so a plan that waited for COMPLETE kept the
 * voice models (more than 1 GB) in a cached app until HyperOS killed it (POCO, 2026-12-21). The older levels keep
 * working on older versions. Nothing in use is freed: the owner's listening, speech and answers come first. Pure Java.
 */
public final class MemoryPlan {
    public static final int RUNNING_LOW = 10, RUNNING_CRITICAL = 15, UI_HIDDEN = 20, BACKGROUND = 40, MODERATE = 60, COMPLETE = 80;
    /** With the screen closed and nothing running, everything idle is freed after this time. */
    public static final long HIDDEN_MS = 45_000;
    /** With the screen open, voice models nobody used for this long are freed; they load again when needed. */
    public static final long VOICE_IDLE_MS = 5 * 60_000;

    /** Listening with the screen closed and no voice around for this long: only the small detector stays. The recognizer comes back at the first sound of speech. */
    public static final long QUIET_MS = 10 * 60_000;
    public static boolean restRecognizer(long hiddenMs, long quietMs, boolean systemLow) { return systemLow || hiddenMs >= HIDDEN_MS && quietMs >= QUIET_MS; }

    public final boolean languageModel, embedder, voice;
    private MemoryPlan(boolean l, boolean e, boolean v) { languageModel = l; embedder = e; voice = v; }

    public static MemoryPlan onTrim(int level, boolean voiceInUse) {
        if (level >= BACKGROUND) return new MemoryPlan(true, true, !voiceInUse);
        if (level == RUNNING_CRITICAL) return new MemoryPlan(true, true, false);
        if (level == RUNNING_LOW) return new MemoryPlan(true, false, false);
        return new MemoryPlan(false, false, false);
    }

    /** Periodic check. {@code hiddenMs}: time since the screen was closed, or -1 while it is open. */
    public static MemoryPlan onIdle(long hiddenMs, long voiceIdleMs, boolean voiceInUse, boolean systemLow) {
        boolean hidden = hiddenMs >= (systemLow ? 0 : HIDDEN_MS);
        return new MemoryPlan(hidden || systemLow, hidden || systemLow, !voiceInUse && (hidden || voiceIdleMs >= VOICE_IDLE_MS));
    }

    public boolean nothing() { return !languageModel && !embedder && !voice; }
}
