package tech.elonext.ai.design;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Titanium tokens as data, for the other app of the family (T51). The ELONEXT values come from {@link Palette} and
 * {@link Motion}; the JARVIS values are the ones its own agent chose for "Blue Orange Titanium" (Javis- e4d3720,
 * Theme.java) and are copied here only so both apps can be checked against the same contrast rules. Nothing here is
 * compiled into the JARVIS: its agent applies the guide (docs/TITANIUM_JARVIS_GUIDE.md) in its own repository.
 */
public final class TitaniumTokens {
    private TitaniumTokens() {}

    /** The shared contrast rules (DESIGN_SYSTEM.md §2), the same for both apps. */
    public static final double TEXT_MIN = 7.0, MUTED_MIN = 4.5, CONTROL_MIN = 3.0, ON_ACCENT_MIN = 4.5;

    /** Roles every Titanium theme fills. A brand changes values, never roles. */
    public static final class Brand {
        public final String name;
        public final int bg, surface, raised, line, text, muted, accent, accent2, onAccent;

        public Brand(String name, int bg, int surface, int raised, int line, int text, int muted, int accent, int accent2, int onAccent) {
            this.name = name; this.bg = bg; this.surface = surface; this.raised = raised; this.line = line;
            this.text = text; this.muted = muted; this.accent = accent; this.accent2 = accent2; this.onAccent = onAccent;
        }
    }

    public static final Brand ELONEXT = new Brand("ELONEXT ULTRA (escuro)", Palette.OBSIDIAN, Palette.CARBON,
        Palette.CARBON_RAISED, Palette.TITANIUM, Palette.PLATINUM, Palette.STEEL, Palette.EMERALD, Palette.EMERALD_ACTIVE,
        Palette.OBSIDIAN);

    /** JARVIS 3.1.0 values (Javis- Theme.java at e4d3720): blue fills, orange energy, cyan links. */
    public static final Brand JARVIS = new Brand("JARVIS Blue Orange Titanium", 0xFF080D15, 0xFF101B2A, 0xFF182638,
        0xFF243345, 0xFFEDF3FC, 0xFF8A9CAF, 0xFF267DFF, 0xFFFF893D, 0xFF080D15);

    /** Every rule a brand breaks, as "papel sobre fundo: x,xx:1 (mínimo y:1)". Empty means it passes. */
    public static List<String> violations(Brand b) {
        List<String> out = new ArrayList<>();
        int[] grounds = {b.bg, b.surface, b.raised};
        String[] names = {"fundo", "superfície", "superfície elevada"};
        for (int i = 0; i < grounds.length; i++) {
            need(out, "texto", names[i], b.text, grounds[i], TEXT_MIN);
            need(out, "secundário", names[i], b.muted, grounds[i], MUTED_MIN);
            need(out, "destaque", names[i], b.accent, grounds[i], CONTROL_MIN);
            need(out, "destaque 2", names[i], b.accent2, grounds[i], CONTROL_MIN);
        }
        need(out, "texto do botão", "destaque", b.onAccent, b.accent, ON_ACCENT_MIN);
        need(out, "texto do botão", "destaque 2", b.onAccent, b.accent2, ON_ACCENT_MIN);
        return out;
    }

    private static void need(List<String> out, String role, String ground, int fg, int bg, double min) {
        double c = Palette.contrast(fg, bg);
        if (c < min) out.add(String.format(Locale.ROOT, "%s sobre %s: %.2f:1 (mínimo %.1f:1)", role, ground, c, min));
    }

    /**
     * The tokens in the Design Tokens Community Group format ($type/$value), stable order, LF endings. The copy in
     * docs/design/titanium-tokens.json must equal this (TitaniumTokensTest), so the file never drifts from the code.
     */
    public static String json() {
        StringBuilder s = new StringBuilder("{\n");
        s.append("  \"$description\": \"Titanium, tokens compartilhados do ELONEXT ULTRA e do JARVIS. Gerado por TitaniumTokens.json().\",\n");
        s.append("  \"contraste\": {\n");
        num(s, "texto", TEXT_MIN, true); num(s, "secundario", MUTED_MIN, true);
        num(s, "controle", CONTROL_MIN, true); num(s, "textoSobreDestaque", ON_ACCENT_MIN, false);
        s.append("  },\n");
        brand(s, "elonext", ELONEXT, "esmeralda", "esmeraldaAtiva", true);
        brand(s, "jarvis", JARVIS, "azul", "laranja", true);
        s.append("  \"movimento\": {\n");
        ms(s, "toque", Motion.PRESS, true); ms(s, "navegacao", Motion.NAV, true); ms(s, "navegacaoSaida", Motion.NAV_EXIT, true);
        ms(s, "painel", Motion.PANEL, true); ms(s, "painelSaida", Motion.PANEL_EXIT, true);
        ms(s, "estadoDoNucleo", Motion.PLANET_STATE, true); ms(s, "abertura", Motion.INTRO, false);
        s.append("  },\n");
        s.append("  \"forma\": {\n");
        s.append("    \"alvoDeToque\": {\"$type\": \"dimension\", \"$value\": \"48dp\"}\n");
        s.append("  }\n}\n");
        return s.toString();
    }

    private static void brand(StringBuilder s, String key, Brand b, String a1, String a2, boolean comma) {
        s.append("  \"").append(key).append("\": {\n");
        color(s, "fundo", b.bg, true); color(s, "superficie", b.surface, true); color(s, "superficieElevada", b.raised, true);
        color(s, "linha", b.line, true); color(s, "texto", b.text, true); color(s, "secundario", b.muted, true);
        color(s, a1, b.accent, true); color(s, a2, b.accent2, true); color(s, "textoSobreDestaque", b.onAccent, false);
        s.append("  }").append(comma ? ",\n" : "\n");
    }

    private static void color(StringBuilder s, String k, int argb, boolean comma) {
        s.append("    \"").append(k).append("\": {\"$type\": \"color\", \"$value\": \"")
            .append(String.format(Locale.ROOT, "#%06X", argb & 0xFFFFFF)).append("\"}").append(comma ? ",\n" : "\n");
    }

    private static void num(StringBuilder s, String k, double v, boolean comma) {
        s.append("    \"").append(k).append("\": {\"$type\": \"number\", \"$value\": ")
            .append(String.format(Locale.ROOT, "%.1f", v)).append("}").append(comma ? ",\n" : "\n");
    }

    private static void ms(StringBuilder s, String k, int v, boolean comma) {
        s.append("    \"").append(k).append("\": {\"$type\": \"duration\", \"$value\": \"").append(v).append("ms\"}")
            .append(comma ? ",\n" : "\n");
    }
}
