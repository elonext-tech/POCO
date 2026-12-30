package tech.elonext.ai.app;

import android.content.Context;
import tech.elonext.ai.core.LlmProvider;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.engine.NativeEmbedder;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.engine.SpeculationPolicy;
import tech.elonext.ai.governor.Guardian;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.onnx.OnnxPairModel;
import tech.elonext.ai.rag.CrossEncoder;
import tech.elonext.ai.rag.Embedder;
import tech.elonext.ai.rag.RerankCost;
import tech.elonext.ai.rag.Reranker;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Loads models on demand, one generative model at a time, and unloads them when idle (keep-alive from
 * the Resource Governor), on memory pressure (onTrimMemory) or on request. Each model runs in its own
 * elxengine process, so unloading returns all of its memory to Android and a native crash cannot take
 * the app down (the Guardian counts failures and stops retrying after repeated ones).
 */
final class Engines implements LlmProvider, IdleModels {
    private final Context context;
    private final List<ModelSpec> catalog;
    private final ModelInstaller installer;
    private final Guardian guardian;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "elx-engines"); t.setDaemon(true); return t; });
    private NativeLlm llm;
    /** Module 17: which answers may speculate; outlives each engine so a paused kind stays paused. */
    private final SpeculationPolicy speculation = new SpeculationPolicy();
    private long llmLastUse, llmKeepAlive = 120_000;
    private NativeEmbedder embedder;
    private long embLastUse;
    final LazyEmbedder lazyEmbedder = new LazyEmbedder();
    private volatile java.util.function.Supplier<tech.elonext.ai.governor.DeviceSnapshot> device;
    /** Why the loaded model runs on the CPU or the GPU, for the Diagnóstico (T45). */
    volatile String accelWhy = "CPU";

    void deviceSource(java.util.function.Supplier<tech.elonext.ai.governor.DeviceSnapshot> d) { device = d; }

    Engines(Context c, List<ModelSpec> catalog, ModelInstaller installer, Guardian guardian) {
        context = c.getApplicationContext(); this.catalog = catalog; this.installer = installer; this.guardian = guardian;
        timer.scheduleWithFixedDelay(() -> { try { unloadIdle(); relieve(); } catch (RuntimeException e) { guardian.failure("engines", "liberação de memória: " + e.getMessage()); } }, 15, 15, TimeUnit.SECONDS);
    }

    ModelSpec spec(String id) {
        for (ModelSpec s : catalog) if (s.id.equals(id)) return s;
        return null;
    }

    @Override public List<Router.Model> installed() {
        List<Router.Model> out = new ArrayList<>();
        if (!EngineBinary.available(context)) return out;
        for (ModelSpec s : catalog)
            if (isLanguageModel(s) && installer.state(s.id) == ModelInstaller.State.INSTALLED && installer.installedPath(s.id) != null)
                out.add(new Router.Model(s.id, s.ramMb, s.quality, s.experimental));
        return out;
    }

    /** Voice, phoneme and embedding models share the catalog but are never offered to the router. */
    static boolean isLanguageModel(ModelSpec s) { return "fast".equals(s.role) || "main".equals(s.role) || "advanced".equals(s.role); }

    @Override public synchronized String loadedModelId() { return llm != null && llm.healthy() ? llm.modelId() : null; }

    /** Frees the voice models when nobody is talking (set by Core). */
    volatile java.util.function.BooleanSupplier voiceRelease;

    @Override public boolean reclaim() {
        boolean freed = unloadEmbedderIfIdle();
        java.util.function.BooleanSupplier v = voiceRelease;
        if (v != null && v.getAsBoolean()) freed = true;
        return freed;
    }

    @Override public String template(String id) { ModelSpec s = spec(id); return s == null ? "chatml" : s.template; }

    @Override public synchronized LlmEngine acquire(String id, ResourceGovernor.Budget budget) throws Exception {
        llmKeepAlive = budget.keepAliveMs;
        llmLastUse = System.currentTimeMillis();
        learnSpeed();
        if (llm != null && llm.modelId().equals(id) && llm.healthy()) {
            llm.setThreads(budget.threads, promptThreads(budget));
            return llm;
        }
        unloadLlm();
        // The embedder (~450 MB) stays only if it fits next to this model in the governor's budget.
        ModelSpec target = spec(id), emb = installedEmbeddingSpec();
        if (embedder != null && (target == null || emb == null || target.ramMb + emb.ramMb > budget.maxModelRamMb)) unloadEmbedder();
        if (target != null && !installer.quickCheck(target)) recover(target);
        String path = installer.installedPath(id);
        if (path == null) throw new IOException("modelo " + id + " não está instalado");
        makeRoom(target);
        int ctx = Math.min(budget.contextTokens, spec(id) == null ? 4096 : spec(id).contextLength);
        llm = start(id, path, ctx, budget.threads);
        llm.setThreads(budget.threads, promptThreads(budget));
        changed("model.loaded", "llm");
        return llm;
    }

    private int promptThreads(ResourceGovernor.Budget b) { return device == null ? b.threads : ResourceGovernor.promptThreads(device.get(), b); }

    /** The voice recognizer while a spoken question is being answered: what it would give back, and the order to leave. */
    interface VoiceMemory { int reclaimableMb(); void release(); }
    volatile VoiceMemory voiceMemory;

    @Override public int reclaimableMb() { VoiceMemory v = voiceMemory; return v == null ? 0 : v.reclaimableMb(); }

    /**
     * T67: the recognizer used to leave before every spoken answer and took 4 s to come back for the next sentence. It
     * leaves only when a model is really being loaded and both do not fit.
     */
    private void makeRoom(ModelSpec target) {
        VoiceMemory v = voiceMemory;
        if (v == null || target == null || device == null || v.reclaimableMb() == 0) return;
        tech.elonext.ai.governor.DeviceSnapshot d = device.get();
        if (d.availRamMb - target.ramMb < ResourceGovernor.reserveMb(d)) v.release();
    }

    /**
     * Automatic recovery (capability 139): a model whose files fail the size check is hashed; if damaged, the
     * previous verified copy is restored, otherwise it is marked failed and the owner is told to reinstall it.
     */
    private void recover(ModelSpec s) throws IOException {
        ModelInstaller.Repair r = installer.repair(s);
        if (r == ModelInstaller.Repair.RESTORED_PREVIOUS) guardian.failure("model." + s.id, "arquivo danificado; versão anterior restaurada");
        else if (r == ModelInstaller.Repair.NEEDS_REINSTALL) {
            guardian.failure("model." + s.id, "arquivo danificado e sem cópia anterior; baixe de novo em Ajustes › Dispositivos e atualizações › Armazenamento");
            throw new IOException(s.name + " está danificado: baixe de novo em Ajustes › Dispositivos e atualizações › Armazenamento");
        }
    }

    private NativeLlm start(String id, String path, int ctx, int threads) throws IOException {
        String bin = EngineBinary.path(context);
        // With an installed projector for this model the same process also answers about images; the projector
        // is read from disk only for each image and freed after it (elxengine IMG), so text turns cost nothing more.
        ModelSpec v = visionFor(id);
        String mmproj = v == null ? null : installer.installedPath(v.id);
        // T45: the GPU build only when GpuOffload allows it; any failure falls back to the CPU at once and is remembered.
        tech.elonext.ai.governor.GpuOffload.Choice gpu = tech.elonext.ai.governor.GpuOffload.choose(EngineBinary.gpuOn(context),
            EngineBinary.gpuPath(context) != null, device == null ? null : device.get(), EngineBinary.gpuRecord(context, id));
        accelWhy = gpu.why;
        if (gpu.gpu()) {
            try {
                return NativeLlm.start(id, EngineBinary.gpuPath(context), path, mmproj, ctx, threads, 0.6f, 120_000, gpu.layers);
            } catch (IOException e) {
                EngineBinary.saveGpuRecord(context, id, tech.elonext.ai.governor.GpuOffload.afterFailure("não carregou"));
                guardian.failure("engine.gpu", "a GPU não carregou o modelo; usando a CPU");
                accelWhy = "CPU (a GPU não carregou o modelo)";
            }
        }
        try {
            return NativeLlm.start(id, bin, path, mmproj, ctx, threads, 0.6f, 120_000, 0, speculation);
        } catch (IOException e) {
            if (EngineBinary.optimized(bin) && String.valueOf(e.getMessage()).contains("132")) {
                EngineBinary.markOptimizedFailed(context);
                guardian.failure("engine.i8mm", "instrução ilegal; usando o motor básico");
                return NativeLlm.start(id, EngineBinary.path(context), path, mmproj, ctx, threads, 0.6f, 120_000, 0, speculation);
            }
            throw e;
        }
    }

    /**
     * After an answer: the CPU speed of a model is kept per device, and a GPU answer is compared with it (GpuOffload).
     * A GPU process that died is recorded as a failure, so the next load goes to the CPU.
     */
    private void learnSpeed() {
        if (llm == null) return;
        String id = llm.modelId();
        if (llm.gpuLayers() > 0 && !llm.healthy()) {
            EngineBinary.saveGpuRecord(context, id, tech.elonext.ai.governor.GpuOffload.afterFailure("o motor da GPU encerrou"));
            guardian.failure("engine.gpu", "o motor da GPU encerrou; a próxima carga usa a CPU");
            return;
        }
        LlmEngine.Stats st = llm.lastStats();
        if (st == null || st.drafted > 0 || st.generated < tech.elonext.ai.governor.GpuOffload.MIN_TOKENS) return;  // speculation would inflate the CPU speed the GPU is compared with
        if (llm.gpuLayers() == 0) { EngineBinary.saveCpuTps(context, id, st.tokensPerSecond()); return; }
        tech.elonext.ai.governor.GpuOffload.Record before = EngineBinary.gpuRecord(context, id);
        tech.elonext.ai.governor.GpuOffload.Record after = tech.elonext.ai.governor.GpuOffload.afterGpuAnswer(before, st.tokensPerSecond(), st.generated, EngineBinary.cpuTps(context, id));
        if (after != before) EngineBinary.saveGpuRecord(context, id, after);
    }

    /** Installed vision projector made for this language model (its dependsOn names the model), or null. */
    ModelSpec visionFor(String llmId) {
        for (ModelSpec s : catalog)
            if ("vision".equals(s.role) && s.dependsOn.contains(llmId) && installer.state(s.id) == ModelInstaller.State.INSTALLED
                    && installer.installedPath(s.id) != null) return s;
        return null;
    }

    /** True when some projector and the language model it belongs to are both installed. */
    boolean visionAvailable() {
        for (ModelSpec s : catalog)
            if ("vision".equals(s.role)) for (String base : s.dependsOn)
                if (visionFor(base) != null && installer.state(base) == ModelInstaller.State.INSTALLED && installer.installedPath(base) != null) return true;
        return false;
    }

    /**
     * The language model that reads images: the loaded one if it already has its projector, otherwise the best
     * installed pair (model + projector) whose measured memory fits the Governor's budget, or the smallest pair.
     */
    synchronized NativeLlm acquireVision(ResourceGovernor.Budget budget) throws Exception {
        if (llm != null && llm.seesImages() && llm.healthy()) {
            llmLastUse = System.currentTimeMillis();
            return llm;
        }
        ModelSpec best = null, smallest = null;
        for (ModelSpec base : catalog) {
            if (!isLanguageModel(base) || installer.state(base.id) != ModelInstaller.State.INSTALLED || installer.installedPath(base.id) == null) continue;
            ModelSpec v = visionFor(base.id);
            if (v == null) continue;
            int need = base.ramMb + v.ramMb;
            if (need <= budget.maxModelRamMb && (best == null || base.quality > best.quality)) best = base;
            if (smallest == null || need < smallest.ramMb + visionFor(smallest.id).ramMb) smallest = base;
        }
        ModelSpec pick = best != null ? best : smallest;
        if (pick == null) throw new IOException("descrever imagens não faz parte desta versão");
        if (llm != null && llm.modelId().equals(pick.id)) unloadLlm();  // loaded before the projector was installed
        LlmEngine e = acquire(pick.id, budget);
        if (!(e instanceof NativeLlm) || !((NativeLlm) e).seesImages()) throw new IOException("motor sem projetor de visão");
        return (NativeLlm) e;
    }

    synchronized String loaded() { return llm == null ? null : llm.modelId() + " (" + (llm.loadedRssKb() >> 10) + " MB)"; }
    synchronized String embedderLoaded() { return embedder == null ? null : embedder.modelId(); }

    synchronized void unloadLlm() { if (llm != null) { llm.close(); llm = null; changed(tech.elonext.ai.core.EventBus.MODEL_UNLOADED, "llm"); } }
    synchronized void unloadEmbedder() { if (embedder != null) { embedder.close(); embedder = null; changed(tech.elonext.ai.core.EventBus.MODEL_UNLOADED, "embedder"); } }

    /** Model loads and unloads on the event bus (T24/T47): the Guardian's memory trend restarts on each. */
    volatile tech.elonext.ai.core.EventBus bus;
    private void changed(String topic, String which) { tech.elonext.ai.core.EventBus b = bus; if (b != null) b.publish(topic, "engines", "model", which); }
    synchronized void unloadAll() { unloadLlm(); unloadEmbedder(); }

    /** Under memory pressure: frees the language model only if no answer used it in the last 15 s. */
    synchronized boolean unloadLlmIfIdle() {
        if (llm == null || System.currentTimeMillis() - llmLastUse < 15_000) return false;
        unloadLlm();
        return true;
    }

    /** Frees the embedder unless a search or an indexing used it in the last 5 s. */
    synchronized boolean unloadEmbedderIfIdle() {
        if (embedder == null || System.currentTimeMillis() - embLastUse < 5_000) return false;
        unloadEmbedder();
        return true;
    }

    // The Smart RAM (pilar 05) asks for these when the phone is short of memory; what is in use stays.
    @Override public synchronized long heldBytes() { return llm == null ? 0 : llm.loadedRssKb() << 10; }
    @Override public synchronized long releaseIdle() {
        long held = heldBytes();
        unloadEmbedderIfIdle();
        return unloadLlmIfIdle() ? held : 0;
    }

    private synchronized void unloadIdle() {
        long now = System.currentTimeMillis();
        if (llm != null && now - llmLastUse > llmKeepAlive) unloadLlm();
        if (embedder != null && now - embLastUse > 60_000) unloadEmbedder();
    }

    /**
     * T67: HyperOS closed the app in the middle of a conversation with no warning (Android 14+ sends none while the app is
     * on screen). Short of memory, what is idle leaves in order of what costs less to bring back.
     */
    private void relieve() {
        if (device == null || !shortOfMemory()) return;
        StringBuilder freed = new StringBuilder();
        if (unloadEmbedderIfIdle()) freed.append("embedder");
        java.util.function.BooleanSupplier v = voiceRelease;
        if (shortOfMemory() && v != null && v.getAsBoolean()) freed.append(freed.length() == 0 ? "" : "+").append("voice");   // refused while in use
        if (shortOfMemory() && unloadLlmIfIdle()) freed.append(freed.length() == 0 ? "" : "+").append("llm");
        tech.elonext.ai.core.EventBus b = bus;
        if (freed.length() > 0 && b != null) b.publish(tech.elonext.ai.core.EventBus.MEMORY_PRESSURE, "engines", "level", -1, "freed", freed.toString());
    }

    private boolean shortOfMemory() {
        tech.elonext.ai.governor.DeviceSnapshot d = device.get();
        return d.lowMemory || d.availRamMb < ResourceGovernor.shortageMb(d);
    }

    private ModelSpec installedEmbeddingSpec() {
        for (ModelSpec s : catalog)
            if ("embedding".equals(s.role) && installer.state(s.id) == ModelInstaller.State.INSTALLED && installer.installedPath(s.id) != null) return s;
        return null;
    }

    boolean embeddingAvailable() { return installedEmbeddingSpec() != null; }

    /**
     * Embedder handed to memory and knowledge: starts the embedding process on first use and lets the idle
     * timer stop it. If no embedding model is installed it throws, and retrieval stays lexical (FTS4/BM25).
     */
    final class LazyEmbedder implements Embedder {
        @Override public String modelId() { ModelSpec s = installedEmbeddingSpec(); return s == null ? "none" : s.id; }
        @Override public int dimension() { return 768; }
        @Override public float[] embedQuery(String text) throws Exception { return get().embedQuery(text); }
        @Override public float[] embedDocument(String text) throws Exception { return get().embedDocument(text); }

        private NativeEmbedder get() throws IOException {
            synchronized (Engines.this) {
                embLastUse = System.currentTimeMillis();
                if (embedder != null && embedder.healthy()) return embedder;
                ModelSpec s = installedEmbeddingSpec();
                if (s == null) throw new IOException("nenhum modelo de embeddings instalado");
                if (!guardian.allow("embedder")) throw new IOException("embeddings em pausa de segurança");
                try {
                    embedder = NativeEmbedder.start(s.id, s.family.contains("qwen") ? "qwen3-embedding" : "embeddinggemma",
                        EngineBinary.path(context), installer.installedPath(s.id), 2, 60_000);
                    guardian.success("embedder");
                    changed("model.loaded", "embedder");
                    return embedder;
                } catch (IOException e) {
                    guardian.failure("embedder", e.getMessage());
                    throw e;
                }
            }
        }
    }

    /**
     * Second-stage reranker for the library (KnowledgeBase): per query, the best installed cross-encoder whose memory
     * fits the Governor's budget next to the language model that may still be loaded; the network is opened for that
     * query and closed right after. With none installed or none fitting it throws, and retrieval keeps the RRF order.
     */
    final class AppReranker implements Reranker {
        private final Supplier<ResourceGovernor.Budget> budget;
        private final Map<String, CrossEncoder> encoders = new HashMap<>();
        private volatile String last = "nenhum";

        AppReranker(Supplier<ResourceGovernor.Budget> budget) { this.budget = budget; }

        @Override public String modelId() { return last; }

        @Override public float[] score(String query, List<String> passages) throws Exception { return score(query, passages, Long.MAX_VALUE); }

        @Override public float[] score(String query, List<String> passages, long maxMs) throws Exception {
            CrossEncoder ce = pick(passages.size(), maxMs);
            if (!guardian.allow("reranker")) throw new IOException("reranker em pausa de segurança");
            try {
                long t0 = android.os.SystemClock.elapsedRealtime();
                float[] s = ce.score(query, passages);
                ModelSpec m = spec(ce.modelId());
                if (m != null) costs().edit().putString(m.id, cost(m).after(passages.size(), android.os.SystemClock.elapsedRealtime() - t0).toString()).apply();
                guardian.success("reranker");
                return s;
            } catch (IOException e) {
                guardian.failure("reranker", e.getMessage());
                throw e;
            }
        }

        private android.content.SharedPreferences costs() { return context.getSharedPreferences("rerank", Context.MODE_PRIVATE); }
        private RerankCost cost(ModelSpec s) { return RerankCost.parse(costs().getString(s.id, ""), s.ramMb); }

        private synchronized CrossEncoder pick(int passages, long maxMs) throws IOException {
            ResourceGovernor.Budget b = budget.get();
            int free = b.maxModelRamMb;
            synchronized (Engines.this) { if (llm != null) { ModelSpec l = spec(llm.modelId()); free -= l == null ? 0 : l.ramMb; } }
            ModelSpec best = null;
            boolean any = false, slow = false;
            for (ModelSpec s : catalog) {
                if (!"reranker".equals(s.role) || installer.state(s.id) != ModelInstaller.State.INSTALLED) continue;
                any = true;
                if (cost(s).estimate(passages) > maxMs) { slow = true; continue; }   // it would make the person wait
                if (s.ramMb <= free && (best == null || s.quality > best.quality)) best = s;
            }
            if (best == null) throw new IOException(slow ? "sem tempo para o reranker nesta pergunta" : any ? "sem memória livre para o reranker agora" : "nenhum reranker instalado");
            CrossEncoder ce = encoders.get(best.id);
            if (ce == null) {
                File dir = installer.fileFor(best);
                ce = new CrossEncoder(best.id, new File(dir, "tokenizer.json"), OnnxPairModel.opener(new File(dir, "model.onnx"), Math.max(1, Math.min(4, b.threads))), best.threshold);
                encoders.put(best.id, ce);
            }
            last = best.id;
            return ce;
        }
    }
}
