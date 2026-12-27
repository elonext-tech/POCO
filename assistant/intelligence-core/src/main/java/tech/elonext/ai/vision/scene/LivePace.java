package tech.elonext.ai.vision.scene;

import tech.elonext.ai.governor.DeviceSnapshot;

/**
 * When the live camera looks and when it must not. Never every frame: a look rests about three times what it took, looks
 * get rarer while nothing happens and quicker while a sign is being held. Hot phone, a game in front, low memory or
 * nearly empty battery stop it.
 */
public final class LivePace {
    public static final long MIN_MS = 250, FIRST_MS = 500, IDLE_MS = 1800, WARM_MS = 2200;

    private long interval = FIRST_MS;

    /** Why live vision may not run now, in words for the owner; null when it may. */
    public static String blocked(DeviceSnapshot d) {
        if (d.thermal >= 3) return "O celular está quente, então parei de olhar por enquanto.";
        if (d.game) return "Parei de olhar para não atrapalhar o jogo.";
        if (d.lowMemory) return "O celular está com pouca memória livre, então parei de olhar.";
        if (d.batteryPct >= 0 && d.batteryPct <= 10 && !d.charging) return "A bateria está no fim, então parei de olhar.";
        return null;
    }

    /**
     * Time until the next look.
     * @param tookMs    what the last look took
     * @param something a hand was in the picture
     * @param pending   a sign is being held and still has to be confirmed
     * @param busy      the visual language model is answering: it goes first
     */
    public long next(long tookMs, boolean something, boolean pending, boolean busy, DeviceSnapshot d) {
        interval = pending || something ? FIRST_MS : Math.min(IDLE_MS, interval + interval / 4);
        long wait = Math.max(pending ? MIN_MS : interval, tookMs * (pending ? 1 : 3));
        if (d.thermal == 2 || d.powerSave) wait = Math.max(pending ? FIRST_MS : WARM_MS, wait);
        // Also under GestureControl.GAP_MS while pending, or the held sign would never add up.
        return Math.min(busy ? 1000 + wait : wait, pending ? 2000 : 6000);
    }
}
