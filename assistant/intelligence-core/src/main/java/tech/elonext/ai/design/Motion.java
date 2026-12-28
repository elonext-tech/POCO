package tech.elonext.ai.design;

/**
 * Motion tokens (AI-LABS motion-design skill): one duration per kind of change, exits faster than entries,
 * natural easing, and a reduced version of every pattern. The ranges are the owner's: navigation 200–300 ms,
 * press 100–150 ms, panels 250–350 ms. Character (Motion System V4): state change 120–220 ms, loop 3 s, one-shot 0.9 s.
 */
public final class Motion {
    private Motion() {}

    public static final int PRESS = 120, NAV = 240, NAV_EXIT = 200, PANEL = 300, PANEL_EXIT = 250,
        STATE = 180, LOOP = 3000, ONCE = 900, TOAST = 250;

    /**
     * A duration scaled by the owner's Android animator scale ("Remover animações" gives 0). State changes
     * become instant at 0; nothing that carries meaning depends only on motion (the state is also text).
     */
    public static int scaled(int ms, float animatorScale) {
        if (!(animatorScale > 0f)) return 0;
        return Math.round(ms * Math.min(animatorScale, 10f));
    }

    /** Standard easing, cubic ease-out (fast start, soft landing) for entries. */
    public static float easeOut(float t) { t = clamp(t); float u = 1 - t; return 1 - u * u * u; }

    /** Ease-in-out for state blends: no abrupt start or stop. */
    public static float easeInOut(float t) { t = clamp(t); return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2; }

    static float clamp(float t) { return t < 0 ? 0 : t > 1 ? 1 : t; }
}
