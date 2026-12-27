package tech.elonext.ai.context;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * ChatML prompt (Qwen family; Gemma templates are mapped by the model registry's "template" field).
 * Records byte offsets after the system block and after each history turn: the engine keeps state
 * checkpoints there, so the next turn reuses the computed prefix (prefix/prompt caching).
 */
public final class PromptBuilder {
    public enum Template {
        CHATML, GEMMA, GEMMA4;

        /** Template of a model by its registry name; an unknown name is ChatML. */
        public static Template of(String name) { return "gemma4".equals(name) ? GEMMA4 : "gemma".equals(name) ? GEMMA : CHATML; }
    }

    private final Template template;
    private final StringBuilder b = new StringBuilder();
    private final List<Integer> marks = new ArrayList<>();
    private int bytes;

    public PromptBuilder(Template t) { this.template = t; }

    private void add(String s) { b.append(s); bytes += s.getBytes(StandardCharsets.UTF_8).length; }

    public PromptBuilder system(String text) {
        if (template == Template.CHATML) add("<|im_start|>system\n" + text.trim() + "<|im_end|>\n");
        else if (template == Template.GEMMA4) add("<|turn>system\n" + text.trim() + "<turn|>\n");
        else add("<start_of_turn>user\n" + text.trim() + "\n\n");  // Gemma has no system role: prefix of the first user turn
        marks.add(bytes);
        return this;
    }

    public PromptBuilder turn(String role, String text) {
        if (template == Template.CHATML) add("<|im_start|>" + role + "\n" + text.trim() + "<|im_end|>\n");
        else if (template == Template.GEMMA4) add("<|turn>" + (role.equals("assistant") ? "model" : role) + "\n" + text.trim() + "<turn|>\n");
        else if (role.equals("user")) add((b.length() == 0 || !b.toString().endsWith("\n\n") ? "<start_of_turn>user\n" : "") + text.trim() + "<end_of_turn>\n");
        else add("<start_of_turn>model\n" + text.trim() + "<end_of_turn>\n");
        marks.add(bytes);
        return this;
    }

    /** Opens the assistant turn. With thinking=false Qwen3/3.5 hybrid-reasoning models answer directly. */
    public String open(boolean thinking) {
        if (template == Template.CHATML) add("<|im_start|>assistant\n" + (thinking ? "<think>\n" : "<think>\n\n</think>\n\n"));
        else if (template == Template.GEMMA4) add("<|turn>model\n");
        else add("<start_of_turn>model\n");
        return b.toString();
    }

    public int[] marks() {
        // The last mark must stay inside the prompt (the engine rejects offsets ≥ prompt size).
        // The engine takes 8. The system block and the newest turns: the next prompt continues from the last of them. The
        // first 8 were sent before, and in a longer conversation the model went back to the fourth question every time (T67).
        List<Integer> m = marks.size() <= 8 ? new ArrayList<>(marks) : new ArrayList<>(marks.subList(marks.size() - 7, marks.size()));
        if (marks.size() > 8) m.add(0, marks.get(0));
        int[] out = new int[m.size()];
        for (int i = 0; i < out.length; i++) out[i] = m.get(i);
        return out;
    }

    /** An answer written without passages cites nothing: "[fonte: …]", "Fonte: …" and invented addresses go. */
    public static String withoutMadeUpSource(String text) {
        return text.replaceAll("(?i)\\[\\s*(?:fontes?|source)\\s*:?[^\\]\\n]*\\](?:\\([^)\\n]*\\))?", "").replaceAll("(?im)^\\W*fontes?\\W*:.*$", "")
            .replaceAll("(?i)\\s*\\(?https?://\\S+", "").replaceAll("[ \\t]+\\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
    }

    public static String stopCleanup(String text) {
        String t = text.replaceAll("(?s)<think>.*?</think>", "").replaceAll("(?s)<\\|channel>.*?<channel\\|>", "");
        int open = t.indexOf("<|channel>");
        if (open >= 0) t = t.substring(0, open);
        open = t.indexOf("<think>");
        if (open >= 0) t = t.substring(0, open);
        return t.replace("<|im_end|>", "").replace("<end_of_turn>", "").replace("<turn|>", "").trim();
    }
}
