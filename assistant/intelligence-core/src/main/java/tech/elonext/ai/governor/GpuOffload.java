package tech.elonext.ai.governor;

import java.util.Locale;

/**
 * Optional GPU offload of the language model (T45). The CPU stays the default and the fallback: the GPU is tried only
 * when the owner turned it on, a GPU build of the engine is packaged, the phone is not warm and not saving power, and
 * it has not already failed or lost to the CPU on this device for this model. A load failure, a crash or a GPU that is
 * not clearly faster sends the model back to the CPU and is remembered, so it is never retried by itself; the owner
 * can clear the record. Nothing here is measured on the phone yet (B1): the threshold is a rule, not a result.
 */
public final class GpuOffload {
    private GpuOffload() {}

    /** All layers: llama.cpp keeps on the CPU what the GPU backend cannot take. */
    public static final int ALL_LAYERS = 99;
    /** The GPU must be at least this much faster than the CPU to stay, or it is not worth the battery and heat. */
    public static final double MIN_SPEEDUP = 1.15;
    /** Answers shorter than this say too little about speed to judge. */
    public static final int MIN_TOKENS = 24;

    public enum Verdict { UNTRIED, FASTER, NOT_FASTER, FAILED }

    /** What this device learned about one model on the GPU, kept by the app per model and engine build. */
    public static final class Record {
        public final Verdict verdict;
        public final double gpuTps, cpuTps;
        public final String reason;

        public Record(Verdict verdict, double gpuTps, double cpuTps, String reason) {
            this.verdict = verdict; this.gpuTps = gpuTps; this.cpuTps = cpuTps; this.reason = reason == null ? "" : reason;
        }

        public static final Record NONE = new Record(Verdict.UNTRIED, 0, 0, "");

        public String line() {
            return verdict + "\t" + String.format(Locale.ROOT, "%.2f\t%.2f", gpuTps, cpuTps) + "\t" + reason.replace('\t', ' ').replace('\n', ' ');
        }

        public static Record parse(String line) {
            if (line == null || line.isEmpty()) return NONE;
            String[] p = line.split("\t", 4);
            try {
                return new Record(Verdict.valueOf(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), p.length > 3 ? p[3] : "");
            } catch (RuntimeException e) {
                return NONE;   // an unreadable record means "not tried", never "use the GPU"
            }
        }
    }

    /** Layers to offload (0 = CPU only) and why, for the Diagnóstico. */
    public static final class Choice {
        public final int layers;
        public final String why;

        Choice(int layers, String why) { this.layers = layers; this.why = why; }

        public boolean gpu() { return layers > 0; }
    }

    public static Choice choose(boolean ownerOn, boolean gpuBuild, DeviceSnapshot s, Record r) {
        if (!ownerOn) return new Choice(0, "CPU (GPU desligada nos ajustes)");
        if (!gpuBuild) return new Choice(0, "CPU (esta versão não traz o motor para GPU)");
        if (r.verdict == Verdict.FAILED) return new Choice(0, "CPU (a GPU falhou neste aparelho: " + r.reason + ")");
        if (r.verdict == Verdict.NOT_FASTER) return new Choice(0, String.format(Locale.ROOT, "CPU (a GPU não foi mais rápida: %.1f contra %.1f tokens/s)", r.gpuTps, r.cpuTps));
        if (s != null && s.thermal >= 2) return new Choice(0, "CPU (aparelho aquecido)");
        if (s != null && (s.powerSave || (!s.charging && s.batteryPct < 20))) return new Choice(0, "CPU (economia de bateria)");
        return new Choice(ALL_LAYERS, r.verdict == Verdict.FASTER
            ? String.format(Locale.ROOT, "GPU (%.1f contra %.1f tokens/s na CPU)", r.gpuTps, r.cpuTps) : "GPU (em teste: comparando com a CPU)");
    }

    /**
     * The record after one GPU answer, given the CPU speed of the same model on this device (0 when not known yet).
     * Undecided until both speeds exist and the answer was long enough.
     */
    public static Record afterGpuAnswer(Record before, double gpuTps, int tokens, double cpuTps) {
        if (tokens < MIN_TOKENS || cpuTps <= 0 || gpuTps <= 0) return before;
        Verdict v = gpuTps >= cpuTps * MIN_SPEEDUP ? Verdict.FASTER : Verdict.NOT_FASTER;
        return new Record(v, gpuTps, cpuTps, v == Verdict.FASTER ? "" : "não compensou");
    }

    /** The record after the GPU process failed to load or died: back to the CPU and never retried by itself. */
    public static Record afterFailure(String reason) {
        return new Record(Verdict.FAILED, 0, 0, reason == null || reason.isEmpty() ? "erro do motor" : reason);
    }
}
