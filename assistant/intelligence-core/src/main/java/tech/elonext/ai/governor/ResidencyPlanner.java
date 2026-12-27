package tech.elonext.ai.governor;

import java.util.*;

/**
 * Decides which models stay loaded through a voice turn so that heavy engines are never resident
 * together beyond the Governor's budget (MASTER: never LLM + vision + ASR + TTS heavy at once without
 * authorization). A turn has phases: LISTEN (detector, recognizer, optional speaker check), THINK
 * (language model, embeddings) and SPEAK (voice, plus the detector for barge-in). A model stays loaded
 * The query embedding is computed before generation starts (RETRIEVE), so the embedder and the
 * language model never need to be loaded together. A model stays loaded
 * across phases only while the largest phase still fits; otherwise the lowest-priority model is loaded
 * only for the phases that need it, which costs a reload (reported, so the latency is visible).
 */
public final class ResidencyPlanner {
    public enum Phase { LISTEN, RETRIEVE, THINK, SPEAK }

    public static final class Model {
        public final String id; public final int ramMb; public final int priority; public final EnumSet<Phase> needs;
        /** priority: higher stays resident longer (detector and voice: latency critical and small). */
        public Model(String id, int ramMb, int priority, EnumSet<Phase> needs) { this.id = id; this.ramMb = ramMb; this.priority = priority; this.needs = needs; }
    }

    public static final class Plan {
        public final boolean feasible;
        public final Map<Phase, List<String>> resident = new EnumMap<>(Phase.class);
        public final Map<Phase, Integer> ramMb = new EnumMap<>(Phase.class);
        public final List<String> reloadedEachTurn = new ArrayList<>();
        public final String reason;
        Plan(boolean feasible, String reason) { this.feasible = feasible; this.reason = reason; }
        public int peakMb() { int p = 0; for (int v : ramMb.values()) p = Math.max(p, v); return p; }
        @Override public String toString() { return (feasible ? "" : "INVIÁVEL: ") + resident + " pico " + peakMb() + " MB; recarregados " + reloadedEachTurn + (reason.isEmpty() ? "" : " — " + reason); }
    }

    public static Plan plan(int budgetMb, List<Model> models) {
        Map<String, EnumSet<Phase>> loadedIn = new LinkedHashMap<>();
        for (Model m : models) loadedIn.put(m.id, EnumSet.allOf(Phase.class));
        List<Model> byPriority = new ArrayList<>(models);
        byPriority.sort(Comparator.comparingInt((Model m) -> m.priority).thenComparingInt(m -> -m.ramMb));
        List<String> reloaded = new ArrayList<>();
        for (Model m : byPriority) {
            if (peak(models, loadedIn) <= budgetMb) break;
            if (!loadedIn.get(m.id).equals(m.needs)) { loadedIn.put(m.id, EnumSet.copyOf(m.needs)); reloaded.add(m.id); }
        }
        int peak = peak(models, loadedIn);
        String why = "";
        if (peak > budgetMb) {
            Phase worst = null; int w = -1;
            for (Phase p : Phase.values()) { int v = phaseRam(models, loadedIn, p); if (v > w) { w = v; worst = p; } }
            why = "a fase " + worst + " sozinha precisa de " + w + " MB e o orçamento é " + budgetMb + " MB: use um modelo menor";
        }
        Plan plan = new Plan(peak <= budgetMb, why);
        for (Phase p : Phase.values()) {
            List<String> ids = new ArrayList<>();
            for (Model m : models) if (loadedIn.get(m.id).contains(p)) ids.add(m.id);
            plan.resident.put(p, ids);
            plan.ramMb.put(p, phaseRam(models, loadedIn, p));
        }
        plan.reloadedEachTurn.addAll(reloaded);
        return plan;
    }

    private static int phaseRam(List<Model> models, Map<String, EnumSet<Phase>> in, Phase p) {
        int s = 0;
        for (Model m : models) if (in.get(m.id).contains(p)) s += m.ramMb;
        return s;
    }

    private static int peak(List<Model> models, Map<String, EnumSet<Phase>> in) {
        int p = 0;
        for (Phase ph : Phase.values()) p = Math.max(p, phaseRam(models, in, ph));
        return p;
    }

    /** Phases and priority of a model role from the manifest. */
    public static Model forRole(String id, String role, int ramMb) {
        switch (role) {
            case "vad": return new Model(id, ramMb, 100, EnumSet.of(Phase.LISTEN, Phase.SPEAK));
            case "phonemes": return new Model(id, ramMb, 95, EnumSet.of(Phase.SPEAK));
            case "tts": return new Model(id, ramMb, 90, EnumSet.of(Phase.SPEAK));
            case "speaker": return new Model(id, ramMb, 20, EnumSet.of(Phase.LISTEN));
            case "denoise": return new Model(id, ramMb, 25, EnumSet.of(Phase.LISTEN));
            case "asr": return new Model(id, ramMb, 50, EnumSet.of(Phase.LISTEN));
            case "sounds": return new Model(id, ramMb, 10, EnumSet.of(Phase.LISTEN));    // opened for one recording, closed after
            case "embedding": return new Model(id, ramMb, 30, EnumSet.of(Phase.RETRIEVE));
            case "reranker": return new Model(id, ramMb, 10, EnumSet.of(Phase.RETRIEVE));   // opened per query, closed after
            default: return new Model(id, ramMb, 40, EnumSet.of(Phase.THINK));    // language models
        }
    }
}
