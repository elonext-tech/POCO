package tech.elonext.ai;

import tech.elonext.ai.core.LlmProvider;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.neural.core.Router;
import java.util.*;

/** Deterministic stand-in for the native engine: records the prompt and streams a fixed answer. */
final class FakeLlm implements LlmProvider, LlmEngine {
    String lastPrompt = "", lastGrammar = "";
    String answer = "Resposta gerada.";
    /** When not empty, each generation answers the next of these (then falls back to {@link #answer}). */
    final Deque<String> script = new ArrayDeque<>();
    final List<String> prompts = new ArrayList<>();
    int loads;
    boolean installed = true;
    /** When set, every generation fails with it (engine crash, out of memory). */
    RuntimeException fail;

    @Override public List<Router.Model> installed() {
        return installed ? Collections.singletonList(new Router.Model("fake-2b", 1600, 2, false)) : Collections.<Router.Model>emptyList();
    }
    @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { loads++; return this; }
    @Override public String template(String id) { return "chatml"; }
    @Override public String modelId() { return "fake-2b"; }
    @Override public int contextSize() { return 4096; }
    @Override public Stats generate(String prompt, int[] marks, int max, String grammar, TokenSink sink) {
        if (fail != null) throw fail;
        lastPrompt = prompt; lastGrammar = grammar;
        prompts.add(prompt);
        String a = script.isEmpty() ? answer : script.poll();
        for (String w : a.split("(?<= )")) sink.piece(w);
        return new Stats("eos", prompt.length() / 4, 0, a.length() / 4, 10, 20, 1000);
    }
    @Override public void cancel() {}
    @Override public void reset() {}
    @Override public void setThreads(int t, int tb) {}
    @Override public boolean healthy() { return true; }
    @Override public void close() {}
}
