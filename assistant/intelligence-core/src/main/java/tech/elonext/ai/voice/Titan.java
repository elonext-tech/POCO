package tech.elonext.ai.voice;

/**
 * TITAN, the one voice of the assistant: a speaker of the installed voice engine, never a recording and never a copy of a
 * person. While its pack is not on this phone the phone's own voice answers, and that one is never called TITAN.
 */
public final class Titan {
    private Titan() {}
    public static final String NAME = "TITAN";

    /** Only this engine has the voice; the older ones are other voices. */
    public static boolean in(String engine) { return engine != null && engine.startsWith("supertonic"); }

    /** The speaker to ask an engine for; an engine with one voice has only that one. */
    public static int speaker(String engine) { return in(engine) ? 5 : engine != null && engine.startsWith("kokoro") ? 43 : 0; }

    /** What the preview says: one sentence of every kind the assistant uses. */
    public static String sample(String owner) {
        String who = owner == null || owner.trim().isEmpty() ? "" : ", " + owner.trim();
        return "Olá" + who + "! Estou aqui. Posso organizar a sua agenda e abrir os seus aplicativos. O que você precisa?";
    }
}
