package tech.elonext.ai.governor;

import java.util.*;

/**
 * Central resource authority (MASTER §36–37). From a measured snapshot and the chosen profile it
 * decides how much RAM a model may take, threads, context size, whether background indexing and
 * learning may run and how long an idle model stays loaded. Values are engineering targets to be
 * recalibrated with measurements on the POCO X8 Pro (RAM_BUDGET.md), not guarantees.
 */
public final class ResourceGovernor {
    public enum Profile { ECONOMIC, SMART, ADVANCED, GAMER, THERMAL, AUTO, WORK, REST }

    /** The profile's name as the owner says it. */
    public static String label(Profile p) {
        switch (p) {
            case ECONOMIC: return "economia";
            case ADVANCED: return "avançado";
            case GAMER: return "gamer";
            case THERMAL: return "térmico";
            case AUTO: return "automático";
            case WORK: return "trabalho";
            case REST: return "descanso";
            default: return "inteligente";
        }
    }

    public static final class Budget {
        public final int maxModelRamMb, threads, contextTokens; public final boolean allowIndexing, allowEmbeddings, allowGeneration, visualEffects;
        public final long keepAliveMs; public final String reason; public final Profile effective;
        Budget(Profile eff, int ram, int threads, int ctx, boolean idx, boolean emb, boolean gen, boolean fx, long keep, String reason) {
            effective = eff; maxModelRamMb = ram; this.threads = threads; contextTokens = ctx; allowIndexing = idx; allowEmbeddings = emb;
            allowGeneration = gen; visualEffects = fx; keepAliveMs = keep; this.reason = reason;
        }
        @Override public String toString() { return effective + ": modelo ≤ " + maxModelRamMb + " MB, " + threads + " threads, ctx " + contextTokens + (allowIndexing ? ", indexação" : "") + (allowGeneration ? "" : ", geração bloqueada") + " — " + reason; }
    }

    /** RAM always left to Android, the UI and other apps (8 GB device: ~2.2 GB). */
    public static int reserveMb(int totalRamMb) { return Math.max(1200, (int) (totalRamMb * 0.28)); }

    /**
     * Reserve kept free for the system and the apps in use. With the system's own low-memory threshold known, the reserve
     * is that threshold plus a fixed 1 GB margin (never under 1200 MB): on an 8 GB phone that leaves the 2B model room
     * where the old 28 % rule (≈ 2.1 GB) refused it while the system still had cached apps to reclaim (homologação
     * 2026-12-21, "orçamento de modelos zerado"). Without the threshold the old rule stands. Low-memory and thermal
     * limits are unchanged.
     */
    public static int reserveMb(DeviceSnapshot d) {
        if (d.lowThresholdMb <= 0) return reserveMb(d.totalRamMb);
        // T67, measured on the POCO: with the recognizer (≈ 0.6 GB) and the 2B model (≈ 1.2 GB) loaded there is about 1 GB
        // left. In a conversation that is enough, and keeping both saves 4 s of reloading per sentence; a game, heat or a
        // warning of low memory brings the full reserve back.
        if (d.conversation && !d.lowMemory && !d.game && d.thermal < 3) return conversationReserveMb(d);
        return Math.min(reserveMb(d.totalRamMb), Math.max(1200, d.lowThresholdMb + 1024));
    }

    /**
     * The last try before telling the person that no answer can be written: the reserve goes down to the system's own
     * low-memory threshold plus 512 MB (never under 800 MB), for one short answer that is unloaded soon after. Null when
     * the phone is short of memory, hot or in a game: those limits are never relaxed. Not measured on the POCO yet.
     */
    public Budget lastTry(DeviceSnapshot d, Profile chosen) {
        if (d.lowMemory || d.thermal >= 3 || d.game || d.lowThresholdMb <= 0) return null;
        Budget b = budget(d, chosen);
        int free = d.availRamMb - lastTryReserveMb(d);
        if (free <= Math.max(400, b.maxModelRamMb)) return null;
        return new Budget(b.effective, Math.min(free, 2200), Math.min(b.threads, 4), 2048, false, false, true, false, 20_000, "última tentativa com reserva menor");
    }

    public static int lastTryReserveMb(DeviceSnapshot d) { return Math.min(reserveMb(d), conversationReserveMb(d)); }

    private static int conversationReserveMb(DeviceSnapshot d) { return Math.min(reserveMb(d.totalRamMb), Math.max(800, d.lowThresholdMb + 512)); }

    /** Under this much available memory the idle models leave without waiting for a warning Android no longer sends. */
    public static int shortageMb(DeviceSnapshot d) { return Math.max(SHORTAGE_MB, d.lowThresholdMb + 300); }
    /** HyperOS closed the app with 646 MB available (POCO, 2026-12-22 19:30). */
    static final int SHORTAGE_MB = 700;

    /** While the owner is talking to it, the loaded model stays this long after an answer; {@link #shortageMb} still sends it away. */
    static final long CONVERSATION_KEEP_MS = 600_000;

    /**
     * Threads for reading the prompt, a short burst before the first word: two of the smaller cores help there (measured
     * on the POCO with the 0.8B: 121 to 168 tokens/s from 4 to 6 threads). Writing keeps the budget's own number.
     */
    public static int promptThreads(DeviceSnapshot d, Budget b) {
        boolean free = d != null && d.thermal <= 1 && !d.game && !d.powerSave && d.cores >= 8;
        return free && (b.effective == Profile.SMART || b.effective == Profile.WORK) ? Math.max(b.threads, 6) : b.threads;
    }

    /**
     * The budget for this device state, with the thread count never above the cores the device reports: on a phone
     * with one or two cores the profiles' minimum of 2 (or ADVANCED's big cores + 2) would oversubscribe the CPU
     * (AdaptiveThreadsTest). A snapshot with no core count (0) keeps the profile's value.
     */
    public Budget budget(DeviceSnapshot d, Profile chosen) {
        Budget b = profileBudget(d, chosen);
        if (d.cores <= 0 || b.threads <= d.cores) return b;
        return new Budget(b.effective, b.maxModelRamMb, Math.max(1, d.cores), b.contextTokens, b.allowIndexing, b.allowEmbeddings,
            b.allowGeneration, b.visualEffects, b.keepAliveMs, b.reason);
    }

    private Budget profileBudget(DeviceSnapshot d, Profile chosen) {
        Profile p = chosen;
        if (p == Profile.AUTO) {
            if (d.thermal >= 3) p = Profile.THERMAL;
            else if (d.game) p = Profile.GAMER;
            else if (d.powerSave || (!d.charging && d.batteryPct < 20)) p = Profile.ECONOMIC;
            else p = Profile.SMART;
        }
        if (d.thermal >= 3 && p != Profile.ECONOMIC) p = Profile.THERMAL;  // heat overrides any manual choice
        int free = d.availRamMb - reserveMb(d);
        if (d.lowMemory) free = Math.min(free, 300);
        int bigCores = Math.max(1, Math.min(d.cores, 8) / 2);
        String why;
        switch (p) {
            case ECONOMIC: why = "economia de bateria";
                return new Budget(p, clamp(free, 0, 900), Math.min(2, bigCores), 2048, d.charging, true, free > 400, false, 30_000, why);
            case GAMER: why = "jogo em primeiro plano: apenas modelos leves e escuta";
                return new Budget(p, clamp(free, 0, 700), 2, 2048, false, false, free > 400, false, 20_000, why);
            case THERMAL: why = "aparelho aquecido";
                return new Budget(p, d.thermal >= 5 ? 0 : clamp(free, 0, d.game || chosen == Profile.GAMER ? 700 : 900), d.thermal >= 4 ? 1 : 2, 2048, false, false, d.thermal < 5 && free > 400, false, 10_000, why);
            case WORK: why = "trabalho: contexto longo para documentos, sem efeitos visuais";   // T40
                return new Budget(p, clamp(free, 0, 3600), Math.min(4, Math.max(2, bigCores)), 8192, d.charging || d.batteryPct > 30, true, free > 400, false, 300_000, why);
            case REST: why = "descanso: só modelos leves, sem efeitos; indexa só carregando";   // T40
                return new Budget(p, clamp(free, 0, 900), 2, 2048, d.charging, true, free > 400, false, 15_000, why);
            case ADVANCED: why = "capacidade máxima quando há margem";
                return new Budget(p, clamp(free, 0, 6500), Math.min(6, Math.max(2, bigCores + 2)), 8192, true, true, free > 400, true, 300_000, why);
            default: why = "equilíbrio entre qualidade e velocidade";
                return new Budget(Profile.SMART, clamp(free, 0, 3600), Math.min(4, Math.max(2, bigCores)), 4096, d.charging || d.batteryPct > 40, true, free > 400, true, d.conversation ? CONVERSATION_KEEP_MS : 120_000, why);
        }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
