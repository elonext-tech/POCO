package tech.elonext.ai.design;

/**
 * ELONEXT Design System V4 tokens (assistant/docs/DESIGN_SYSTEM.md). Three layers: primitives, a semantic {@link Theme}
 * per mode (the only layer a theme swaps), and the components in the Android app, which read only the semantic roles.
 * Colors are ARGB ints so the same values serve Android and the host tests.
 */
public final class Palette {
    private Palette() {}

    // Primitives: the owner's V4 tokens (TOKENS.json).
    public static final int INK = 0xFF111214, GRAPHITE = 0xFF25272B, RULE = 0xFF34363A, IVORY = 0xFFF4F2ED, ASH = 0xFFA6A8AD,
        ORANGE = 0xFFFF8A24, BLUE = 0xFF426B9A, SAGE = 0xFF8CC7A0, ROSE = 0xFFF29999;
    // Derived, kept few: a pressed graphite, the readable blue of the Motion System and the light-mode tones with AA contrast.
    public static final int GRAPHITE_RAISED = 0xFF2B2D32, BLUE_SOFT = 0xFF81A5CF, WHITE = 0xFFFFFFFF, SAND = 0xFFEAE7E0, SAND_RULE = 0xFFD3CFC6,
        SLATE = 0xFF55585E, ORANGE_DEEP = 0xFFA34A00, BLUE_DEEP = 0xFF2F5A8C, SAGE_DEEP = 0xFF256B3C, ROSE_DEEP = 0xFFB3261E;

    /** Semantic roles. Components never use primitives directly. */
    public static final class Theme {
        public final String name;
        /** info is for shapes (rules, waves); infoText is the same blue when it has to be read. */
        public final int bg, surface, surfaceRaised, line, text, textMuted, accent, accentActive, onAccent, warn, danger, success, info, infoText, scrim;
        public final boolean dark;

        Theme(String name, boolean dark, int bg, int surface, int surfaceRaised, int line, int text, int textMuted,
              int accent, int onAccent, int danger, int success, int info, int infoText, int scrim) {
            this.name = name; this.dark = dark; this.bg = bg; this.surface = surface; this.surfaceRaised = surfaceRaised;
            this.line = line; this.text = text; this.textMuted = textMuted; this.accent = accent; this.accentActive = accent;
            this.onAccent = onAccent; this.warn = accent; this.danger = danger; this.success = success; this.info = info; this.infoText = infoText; this.scrim = scrim;
        }
    }

    /** Default: the V4 boards. */
    public static final Theme DARK = new Theme("escuro", true, INK, GRAPHITE, GRAPHITE_RAISED, RULE, IVORY, ASH,
        ORANGE, INK, ROSE, SAGE, BLUE, BLUE_SOFT, 0xCC111214);
    /** Light: ivory background and the same hues, deep enough to keep AA contrast. */
    public static final Theme LIGHT = new Theme("claro", false, IVORY, WHITE, SAND, SAND_RULE, INK, SLATE,
        ORANGE_DEEP, WHITE, ROSE_DEEP, SAGE_DEEP, BLUE_DEEP, BLUE_DEEP, 0x99111214);

    /** WCAG 2.x relative luminance of an sRGB color. */
    public static double luminance(int argb) {
        return 0.2126 * lin((argb >> 16) & 0xFF) + 0.7152 * lin((argb >> 8) & 0xFF) + 0.0722 * lin(argb & 0xFF);
    }

    private static double lin(int c) {
        double s = c / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio, 1..21. */
    public static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** Same color with a new alpha (0..255). */
    public static int alpha(int argb, int a) { return (argb & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24); }

    /** Linear mix of two opaque colors, t in 0..1. */
    public static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
