package tech.elonext.ai.governor;

/**
 * How much the interface may draw (§17), decided from measured device state, never from a guess.
 * The core view only redraws on real events (state, microphone level, pipeline step); this policy decides how rich
 * each of those redraws is, so visuals never compete with inference:
 * <ul>
 *   <li>{@link Effects#STILL}: one flat ring, no transitions. Chosen when the owner turned animations off in Android
 *       (accessibility), a game is in front, the device is hot (thermal ≥ SEVERE), in battery saver or low on memory;</li>
 *   <li>{@link Effects#REDUCED}: layered rings without glow or transitions. Chosen while thermal is MODERATE, battery
 *       is under 15 % and not charging, free RAM is under 15 % of the total, or a generation is running;</li>
 *   <li>{@link Effects#FULL}: layered rings, soft glow and one short transition per state change.</li>
 * </ul>
 */
public final class VisualPolicy {
    public enum Effects { FULL, REDUCED, STILL }

    /** PowerManager.THERMAL_STATUS_MODERATE / SEVERE. */
    static final int THERMAL_MODERATE = 2, THERMAL_SEVERE = 3;

    private VisualPolicy() {}

    /**
     * @param s            current device snapshot (null = unknown, treated as REDUCED)
     * @param reduceMotion the owner's system setting: animator duration scale 0 or "remove animations"
     * @param generating   the language model is producing tokens right now
     */
    public static Effects choose(DeviceSnapshot s, boolean reduceMotion, boolean generating) {
        if (reduceMotion) return Effects.STILL;
        if (s == null) return Effects.REDUCED;
        if (s.game || s.thermal >= THERMAL_SEVERE || s.powerSave || s.lowMemory) return Effects.STILL;
        boolean lowBattery = s.batteryPct >= 0 && s.batteryPct < 15 && !s.charging;
        boolean tightRam = s.totalRamMb > 0 && s.availRamMb * 100L < s.totalRamMb * 15L;
        if (s.thermal >= THERMAL_MODERATE || lowBattery || tightRam || generating) return Effects.REDUCED;
        return Effects.FULL;
    }

    /** Short reason, shown in Diagnóstico next to the level. */
    public static String why(DeviceSnapshot s, boolean reduceMotion, boolean generating) {
        if (reduceMotion) return "animações desligadas no Android";
        if (s == null) return "estado do aparelho desconhecido";
        if (s.game) return "jogo em primeiro plano";
        if (s.thermal >= THERMAL_SEVERE) return "aparelho quente";
        if (s.powerSave) return "economia de bateria";
        if (s.lowMemory) return "memória baixa";
        if (s.thermal >= THERMAL_MODERATE) return "temperatura moderada";
        if (s.batteryPct >= 0 && s.batteryPct < 15 && !s.charging) return "bateria abaixo de 15 %";
        if (s.totalRamMb > 0 && s.availRamMb * 100L < s.totalRamMb * 15L) return "RAM livre abaixo de 15 %";
        if (generating) return "gerando resposta";
        return "recursos folgados";
    }
}
