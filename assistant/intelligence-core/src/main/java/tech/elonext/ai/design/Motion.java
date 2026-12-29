package tech.elonext.ai.design;

/**
 * Motion tokens (the owner's Universal Motion package, DESIGN_SYSTEM.json): one duration per kind of change, exits faster
 * than entries, one easing for the interface, and nothing at all when the owner reduces animations. Every loop belongs to
 * something on the screen and ends with it.
 */
public final class Motion {
    private Motion() {}

    public static final int PRESS = 120, NAV = 370, PANEL = 300, PANEL_EXIT = 250, CHAT = 350, CAPSULE = 550, SWITCH = 280,
        STATE = 180, LOOP = 3000, ONCE = 900, TOAST = 250;
    /** The 3D character changes face as eyes do: they close, and open already with the next expression. */
    public static final int CLOSE = 70, OPEN = 130;
    /** The small character of GHOST ONE: one gesture when the state changes, and a slow one only while it works. */
    public static final int REACT = 580, TILT = 1750, NOD = 700;
    /** cubic-bezier of the package: quick start, soft landing. */
    public static final float[] EASE = {.2f, .8f, .2f, 1f};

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
