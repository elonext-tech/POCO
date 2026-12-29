package tech.elonext.ai.voice;

/**
 * The voices the owner can choose. TITAN and NOVA are the two official ones; the others come in the same file and cost
 * nothing more. A profile is a speaker of the installed voice engine, never a recording and never a copy of a person.
 */
public enum VoiceProfile {
    TITAN("Masculina, firme e calorosa", true, true, 5, 43),
    NOVA("Feminina, clara e acolhedora", true, false, 1, 42),
    ATLAS("Masculina, grave e séria", false, true, 6, 44),
    LUNA("Feminina, suave e tranquila", false, false, 4, 42);

    public final String detail;
    public final boolean main, male;
    private final int supertonic, kokoro;

    VoiceProfile(String detail, boolean main, boolean male, int supertonic, int kokoro) {
        this.detail = detail; this.main = main; this.male = male; this.supertonic = supertonic; this.kokoro = kokoro;
    }

    /** The saved choice; TITAN when nothing was chosen or the name is unknown. */
    public static VoiceProfile of(String saved) {
        for (VoiceProfile p : values()) if (p.name().equals(saved)) return p;
        return TITAN;
    }

    /** The speaker of this profile in an engine; an engine with one voice has only that one. */
    public int speaker(String engine) { return engine == null ? 0 : engine.startsWith("supertonic") ? supertonic : engine.startsWith("kokoro") ? kokoro : 0; }

    /** False when the engine cannot sound like this profile (the older voices are one man each). */
    public boolean fits(String engine) { return engine != null && (engine.startsWith("supertonic") || engine.startsWith("kokoro") || male); }

    /** What the preview says: one sentence of every kind the assistant uses. */
    public String sample(String owner) {
        String who = owner == null || owner.trim().isEmpty() ? "" : ", " + owner.trim();
        return "Olá" + who + "! Estou aqui. Posso organizar a sua agenda e abrir os seus aplicativos. O que você precisa?";
    }
}
