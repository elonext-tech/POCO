package tech.elonext.ai.design;

/**
 * ELONEXT ULTRA design tokens, "Neural Planet 3D — Titanium Edition" (docs/DESIGN_SYSTEM.md).
 * Three layers, as in the AI-LABS design-system skill: primitives (the six brand colors and a few derived ones),
 * a semantic {@link Theme} per mode (the only layer a theme swaps), and the components in the Android app, which
 * read only the semantic roles. Colors are ARGB ints so the same values serve Android and the host tests.
 */
public final class Palette {
    private Palette() {}

    // Primitives: the brand colors given by the owner (ELONEXT POCO: azul e laranja).
    public static final int OBSIDIAN = 0xFF0C0F12, CARBON = 0xFF181D20, TITANIUM = 0xFF343940,
        BLUE = 0xFF267DFF, BLUE_ACTIVE = 0xFF6FB1FF, PLATINUM = 0xFFDFE2E5;
    // Derived primitives (kept few): a raised carbon, a quiet text tone, the brand orange for warnings,
    // a clear red only for destructive actions, and the light-mode neutrals.
    public static final int CARBON_RAISED = 0xFF20262A, STEEL = 0xFF9AA2A9, ORANGE = 0xFFFF893D, CORAL = 0xFFFF7373,
        MIST = 0xFFF1F3F4, WHITE = 0xFFFFFFFF, FOG = 0xFFD3D8DC, GRAPHITE = 0xFF4E565D, BLUE_DEEP = 0xFF1450B4,
        ORANGE_DEEP = 0xFF8F430C, CORAL_DEEP = 0xFFB3261E;

    /** Semantic roles. Components never use primitives directly. */
    public static final class Theme {
        public final String name;
        public final int bg, surface, surfaceRaised, line, text, textMuted, accent, accentActive, onAccent, warn, danger, scrim;
        public final boolean dark;

        Theme(String name, boolean dark, int bg, int surface, int surfaceRaised, int line, int text, int textMuted,
              int accent, int accentActive, int onAccent, int warn, int danger, int scrim) {
            this.name = name; this.dark = dark; this.bg = bg; this.surface = surface; this.surfaceRaised = surfaceRaised;
            this.line = line; this.text = text; this.textMuted = textMuted; this.accent = accent; this.accentActive = accentActive;
            this.onAccent = onAccent; this.warn = warn; this.danger = danger; this.scrim = scrim;
        }
    }

    /** Default: obsidian background, carbon surfaces, titanium lines, blue accent, platinum text. */
    public static final Theme DARK = new Theme("escuro", true, OBSIDIAN, CARBON, CARBON_RAISED, TITANIUM, PLATINUM, STEEL,
        BLUE, BLUE_ACTIVE, OBSIDIAN, ORANGE, CORAL, 0xCC0C0F12);
    /** Light: mist background, white surfaces, deep blue so text and controls keep AA contrast. */
    public static final Theme LIGHT = new Theme("claro", false, MIST, WHITE, 0xFFF7F8F9, FOG, OBSIDIAN, GRAPHITE,
        BLUE_DEEP, BLUE, WHITE, ORANGE_DEEP, CORAL_DEEP, 0x990C0F12);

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
