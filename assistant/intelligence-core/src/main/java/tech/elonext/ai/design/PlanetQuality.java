package tech.elonext.ai.design;

import tech.elonext.ai.governor.DeviceSnapshot;

/**
 * Adaptive quality of the neural planet. The AI comes first: the planet never competes with the language model
 * for memory or CPU, and thermal and memory protections are never turned off. The owner picks a profile; the
 * measured device state can only lower it, never raise it.
 * <ul>
 *   <li>ECO: one still frame per state change (no animation loop), half resolution;</li>
 *   <li>SMART (default): up to 30 fps at 75 % resolution, 15 fps while the model generates;</li>
 *   <li>ULTRA: up to 60 fps at full resolution, 30 fps while the model generates;</li>
 *   <li>GAMER: lighter than SMART (24 fps, 50 % resolution, 12 fps while generating), leaving headroom for a game
 *       kept in the background; still frames whenever a game is in front, as in every profile.</li>
 * </ul>
 * Rendering stops (SUSPENDED) when the planet is not visible, the app is minimized or the screen is off;
 * it falls to STATIC under memory pressure, when hot, in battery saver, with reduced motion or during a game.
 */
public final class PlanetQuality {
    public enum Profile { ECO, SMART, ULTRA, GAMER }
    public enum Mode { SUSPENDED, STATIC, ANIMATED }

    /** PowerManager.THERMAL_STATUS_MODERATE / SEVERE. */
    static final int THERMAL_MODERATE = 2, THERMAL_SEVERE = 3;

    /** What the app knows right now besides the device snapshot. */
    public static final class Conditions {
        public boolean visible = true, screenOn = true, reduceMotion, generating, memoryPressure;
        public Conditions visible(boolean v) { visible = v; return this; }
        public Conditions screenOn(boolean v) { screenOn = v; return this; }
        public Conditions reduceMotion(boolean v) { reduceMotion = v; return this; }
        public Conditions generating(boolean v) { generating = v; return this; }
        public Conditions memoryPressure(boolean v) { memoryPressure = v; return this; }
    }

    public static final class Plan {
        public final Mode mode;
        public final int maxFps;          // 0 when not animated
        public final float resolution;    // render scale, 0.5..1
        public final String reason;       // shown in Sistema > Diagnóstico
        Plan(Mode mode, int maxFps, float resolution, String reason) { this.mode = mode; this.maxFps = maxFps; this.resolution = resolution; this.reason = reason; }
        @Override public String toString() { return (mode == Mode.ANIMATED ? "animado, até " + maxFps + " quadros por segundo" : mode == Mode.STATIC ? "quadro fixo" : "parado") + " · resolução " + Math.round(resolution * 100) + " % · " + reason; }
    }

    private PlanetQuality() {}

    public static Profile parse(String s) {
        if (s != null) for (Profile p : Profile.values()) if (p.name().equalsIgnoreCase(s)) return p;
        return Profile.SMART;
    }

    public static Plan plan(Profile p, DeviceSnapshot s, Conditions c) {
        if (p == null) p = Profile.SMART;
        if (c == null) c = new Conditions();
        float res = p == Profile.ULTRA ? 1f : p == Profile.ECO ? 0.5f : 0.75f;
        if (!c.visible) return new Plan(Mode.SUSPENDED, 0, res, "planeta fora da tela");
        if (!c.screenOn) return new Plan(Mode.SUSPENDED, 0, res, "tela desligada");
        if (c.memoryPressure || (s != null && s.lowMemory)) return new Plan(Mode.STATIC, 0, 0.5f, "memória sob pressão");
        if (s != null && s.thermal >= THERMAL_SEVERE) return new Plan(Mode.STATIC, 0, 0.5f, "aparelho quente");
        if (s != null && s.powerSave) return new Plan(Mode.STATIC, 0, 0.5f, "economia de bateria");
        if (c.reduceMotion) return new Plan(Mode.STATIC, 0, res, "animações desligadas no Android");
        if (s != null && s.game) return new Plan(Mode.STATIC, 0, 0.5f, "jogo em primeiro plano");
        if (p == Profile.ECO) return new Plan(Mode.STATIC, 0, res, "perfil Eco");
        int fps = p == Profile.ULTRA ? 60 : p == Profile.GAMER ? 24 : 30;
        if (p == Profile.GAMER) res = 0.5f;
        // 0.6.0: every limit applies at once (before, a running generation hid the thermal, battery and RAM limits).
        StringBuilder why = new StringBuilder("perfil ").append(name(p));
        boolean lowBattery = s != null && s.batteryPct >= 0 && s.batteryPct < 15 && !s.charging;
        boolean tightRam = s != null && s.totalRamMb > 0 && s.availRamMb * 100L < s.totalRamMb * 15L;
        if (c.generating) { fps /= 2; why.append(", modelo gerando resposta"); }
        if (s != null && s.thermal >= THERMAL_MODERATE) { fps = Math.min(fps, 20); res = Math.min(res, 0.75f); why.append(", temperatura moderada"); }
        if (lowBattery) { fps = Math.min(fps, 15); why.append(", bateria abaixo de 15 %"); }
        if (tightRam) { fps = Math.min(fps, 15); res = 0.5f; why.append(", RAM livre abaixo de 15 %"); }
        if (s == null) { fps = Math.min(fps, 15); why.append(", estado do aparelho desconhecido"); }
        if (c.generating && (s == null || s.thermal >= THERMAL_MODERATE || lowBattery || tightRam)) fps = Math.min(fps, 10);   // stacked limits: the model comes first
        return new Plan(Mode.ANIMATED, fps, res, why.toString());
    }

    /** At rest the planet turns 6°/s: 30 fps is already smooth, so even Ultra stops there. */
    public static int fpsFor(Plan plan, PlanetMotion.State state) {
        if (plan.mode != Mode.ANIMATED) return 0;
        return state == PlanetMotion.State.REPOUSO ? Math.min(plan.maxFps, 30) : plan.maxFps;
    }

    public static String name(Profile p) {
        switch (p) {
            case ECO: return "Eco";
            case ULTRA: return "Ultra";
            case GAMER: return "Gamer";
            default: return "Smart";
        }
    }
}
