package tech.elonext.ai.engine;

import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.VisionLanguageModel;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * LlmEngine backed by an elxengine process. UTF-8 pieces are reassembled across token boundaries.
 * Started with a vision projector (mmproj), the same process also answers about images (IMG requests);
 * the projector is loaded only for each image and freed after it, so text turns keep their memory.
 */
public final class NativeLlm implements LlmEngine, VisionLanguageModel {
    /** Image tokens one picture may take: bounds encoder time and context use on a phone. */
    public static final int IMAGE_TOKENS = 256;
    private final String modelId;
    private final EngineProcess process;
    private final boolean images;
    private final int gpuLayers;
    private final SpeculationPolicy speculation;   // null: this engine never speculates
    private int specNow;                           // last SPEC the engine accepted (0 after the probe)
    private volatile Stats last;

    public NativeLlm(String modelId, EngineProcess process) { this(modelId, process, false, 0, null); }

    /** With a policy, for an engine started with its {@link SpeculationPolicy#startArguments()}. */
    public NativeLlm(String modelId, EngineProcess process, SpeculationPolicy policy) { this(modelId, process, false, 0, policy); }

    private NativeLlm(String modelId, EngineProcess process, boolean images, int gpuLayers, SpeculationPolicy policy) {
        this.modelId = modelId; this.process = process; this.images = images; this.gpuLayers = gpuLayers;
        this.speculation = policy != null && policy.enabled() && acceptsSpec(process) ? policy : null;
    }

    public static NativeLlm start(String modelId, String engineBinary, String modelPath, int ctx, int threads, float temperature, long timeoutMs) throws IOException {
        return start(modelId, engineBinary, modelPath, null, ctx, threads, temperature, timeoutMs);
    }

    /** mmprojPath: vision projector matching this model, or null for text only. */
    public static NativeLlm start(String modelId, String engineBinary, String modelPath, String mmprojPath, int ctx, int threads, float temperature, long timeoutMs) throws IOException {
        return start(modelId, engineBinary, modelPath, mmprojPath, ctx, threads, temperature, timeoutMs, 0);
    }

    /** gpuLayers: layers offloaded to the GPU build of the engine (T45, governor/GpuOffload); 0 keeps everything on the CPU. */
    public static NativeLlm start(String modelId, String engineBinary, String modelPath, String mmprojPath, int ctx, int threads, float temperature, long timeoutMs, int gpuLayers) throws IOException {
        return start(modelId, engineBinary, modelPath, mmprojPath, ctx, threads, temperature, timeoutMs, gpuLayers, null);
    }

    /** policy: selective speculation, or null for the plain loop. Never used on the GPU build, where it was not measured. */
    public static NativeLlm start(String modelId, String engineBinary, String modelPath, String mmprojPath, int ctx, int threads, float temperature, long timeoutMs, int gpuLayers, SpeculationPolicy policy) throws IOException {
        SpeculationPolicy spec = gpuLayers > 0 ? null : policy;
        List<String> cmd = new ArrayList<>(Arrays.asList(engineBinary, "-m", modelPath, "-c", Integer.toString(ctx), "-t", Integer.toString(threads),
            "-tb", Integer.toString(threads), "-b", "256", "-temp", Float.toString(temperature)));
        if (mmprojPath != null) cmd.addAll(Arrays.asList("--mmproj", mmprojPath, "-imgtok", Integer.toString(IMAGE_TOKENS)));
        if (gpuLayers > 0) cmd.addAll(Arrays.asList("-ngl", Integer.toString(gpuLayers)));
        if (spec != null) cmd.addAll(spec.startArguments());
        return new NativeLlm(modelId, EngineProcess.start(cmd, timeoutMs), mmprojPath != null, gpuLayers, spec);
    }

    /**
     * Turns speculation off and asks whether the engine knows the command. The engine's reader answers in order:
     * a build without SPEC says ERR before the PONG, and is then used exactly as before.
     */
    private static boolean acceptsSpec(EngineProcess p) {
        p.sendUrgent("SPEC 0");
        p.sendUrgent("PING");
        try {
            boolean ok = true;
            for (String l = p.readLine(); l != null; l = p.readLine()) {
                if ("PONG".equals(l)) return ok;
                if (l.startsWith("ERR ")) ok = false;
            }
        } catch (IOException ignored) { }   // a dead process is reported by the next request
        return false;
    }

    /** True when this engine takes speculation requests (new enough binary and a policy that allows some kind). */
    public boolean speculates() { return speculation != null; }

    @Override public String modelId() { return modelId; }
    @Override public int contextSize() { return process.contextSize; }
    public long loadedRssKb() { return process.readyRssKb; }
    /** Layers this process offloaded to the GPU (0 = CPU only). */
    public int gpuLayers() { return gpuLayers; }
    /** Numbers of the last finished answer, or null before the first one. */
    public Stats lastStats() { return last; }
    /** True when this process was started with a vision projector. */
    public boolean seesImages() { return images; }

    @Override
    public Stats generate(String prompt, int[] marks, int maxTokens, String grammar, TokenSink sink) throws Exception {
        return generate(Task.CHAT, prompt, marks, maxTokens, grammar, sink);
    }

    @Override
    public synchronized Stats generate(Task task, String prompt, int[] marks, int maxTokens, String grammar, TokenSink sink) throws Exception {
        byte[] p = prompt.getBytes(StandardCharsets.UTF_8);
        byte[] g = grammar == null ? new byte[0] : grammar.getBytes(StandardCharsets.UTF_8);
        StringBuilder line = new StringBuilder("GEN ").append(maxTokens).append(' ').append(p.length).append(' ').append(g.length);
        if (marks != null && marks.length > 0) {
            line.append(' ');
            for (int i = 0; i < marks.length; i++) { if (i > 0) line.append(','); line.append(marks[i]); }
        }
        int spec = speculation == null ? 0 : speculation.draftFor(task);
        if (spec != specNow) { process.send("SPEC " + spec); specNow = spec; }
        process.send(line.toString(), p, g);
        Stats st = answer(sink);
        if (spec > 0) speculation.observe(task, st.drafted, st.accepted);
        return st;
    }

    /**
     * Answers about one image. The prompt holds the media marker once ({@link VisionLanguageModel#MEDIA_MARKER}),
     * where the picture goes. Pixels travel as raw RGB bytes; the engine never decodes image files.
     */
    @Override
    public synchronized Stats describe(String prompt, RgbImage image, int maxTokens, TokenSink sink) throws Exception {
        if (!images) throw new IOException("motor iniciado sem projetor de visão");
        int at = prompt.indexOf(MEDIA_MARKER);
        if (at < 0 || prompt.indexOf(MEDIA_MARKER, at + 1) >= 0) throw new IllegalArgumentException("o prompt precisa de exatamente um marcador de imagem");
        if (image.width < 16 || image.height < 16 || image.width > 4096 || image.height > 4096) throw new IllegalArgumentException("imagem fora de 16..4096 px");
        byte[] p = prompt.getBytes(StandardCharsets.UTF_8);
        byte[] rgb = new byte[image.width * image.height * 3];
        for (int i = 0, j = 0; i < image.argb.length; i++) {
            int c = image.argb[i];
            rgb[j++] = (byte) (c >> 16); rgb[j++] = (byte) (c >> 8); rgb[j++] = (byte) c;
        }
        process.send("IMG " + maxTokens + " " + p.length + " " + image.width + " " + image.height, p, rgb);
        return answer(sink);
    }

    private Stats answer(TokenSink sink) throws IOException {
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        while (true) {
            String l = process.readLine();
            if (l == null) throw new IOException("motor encerrou durante a geração");
            if (l.startsWith("T ")) {
                pending.write(process.readBytes(Integer.parseInt(l.substring(2))));
                String text = completeUtf8(pending);
                if (!text.isEmpty() && sink != null) sink.piece(text);
            } else if (l.startsWith("END ")) {
                String rest = completeUtf8Final(pending);
                if (!rest.isEmpty() && sink != null) sink.piece(rest);
                String[] f = l.split(" ");
                Stats st = new Stats(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]), Long.parseLong(f[5]), Long.parseLong(f[6]),
                    f.length > 10 ? Long.parseLong(f[10]) : 0, f.length > 11 ? Long.parseLong(f[11]) : 0,
                    f.length > 13 ? Integer.parseInt(f[12]) : 0, f.length > 13 ? Integer.parseInt(f[13]) : 0);
                last = st;
                return st;
            } else if (l.startsWith("ERR ")) {
                throw new IOException("motor: " + l.substring(4));
            }
        }
    }

    /** Emits the longest prefix of complete UTF-8 sequences and keeps the incomplete tail. */
    static String completeUtf8(ByteArrayOutputStream buf) {
        byte[] b = buf.toByteArray();
        int end = b.length, i = b.length - 1, back = 0;
        while (i >= 0 && back < 4 && (b[i] & 0xC0) == 0x80) { i--; back++; }
        if (i >= 0) {
            int lead = b[i] & 0xFF;
            int need = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1;
            if (b.length - i < need) end = i;
        }
        String s = new String(b, 0, end, StandardCharsets.UTF_8);
        buf.reset();
        buf.write(b, end, b.length - end);
        return s;
    }

    static String completeUtf8Final(ByteArrayOutputStream buf) {
        String s = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        buf.reset();
        return s;
    }

    @Override public void cancel() { process.sendUrgent("CANCEL"); }
    @Override public void reset() { process.sendUrgent("RESET"); }
    @Override public void setThreads(int t, int tb) { process.sendUrgent("THREADS " + t + " " + tb); }
    @Override public boolean healthy() { return process.alive(); }
    @Override public void close() { process.close(); }
}
