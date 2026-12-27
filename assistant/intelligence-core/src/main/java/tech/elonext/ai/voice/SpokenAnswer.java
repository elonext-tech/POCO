package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * Chooses what of an answer is said, and when. Generated text is said sentence by sentence as it arrives; but once a
 * command starts to be carried out nothing more is said until it ended, so "abri" is never heard before (or without)
 * the action. What is said at the end is the result.
 */
public final class SpokenAnswer {
    private final SpeechPlanner.Incremental sentences = new SpeechPlanner.Incremental();
    private boolean acting, spoke;

    /** A command is being carried out: hold the voice until it ended or the answer is complete. */
    public void acting(boolean on) { acting = on; }

    /** Text generated just now; returns the sentences that can be said already. */
    public List<String> piece(String text) {
        if (acting) return new ArrayList<>();
        List<String> out = sentences.push(text);
        if (!out.isEmpty()) spoke = true;
        return out;
    }

    /**
     * The answer is complete. {@code note} says the final text got a note after the generated one (the source, a
     * correction), separated by a blank line: it is said too.
     */
    public List<String> finish(String text, boolean note) {
        List<String> out = new ArrayList<>();
        String rest = sentences.finish();
        String t = text == null ? "" : text;
        if (acting || !spoke && rest.isEmpty()) { add(out, t); return out; }
        add(out, rest);
        int cut = t.lastIndexOf("\n\n");
        if (note && cut >= 0) add(out, t.substring(cut + 2));
        return out;
    }

    private static void add(List<String> out, String s) { if (!s.trim().isEmpty()) out.add(s); }
}
