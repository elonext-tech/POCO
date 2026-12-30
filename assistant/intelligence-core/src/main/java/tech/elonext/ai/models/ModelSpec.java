package tech.elonext.ai.models;

import tech.elonext.ai.util.Json;
import java.util.*;

/** One installable model as declared by the signed manifest (MASTER §10 registry fields). */
public final class ModelSpec {
    public final String id, name, family, version, source, license, licenseUrl, modality, architecture, quantization, url, sha256, runtime, template;
    public final long sizeBytes;
    public final int ramMb, contextLength, quality;
    public final List<String> languages, capabilities;
    public final String role;        // fast | main | advanced | embedding | asr | tts | vision
    public final boolean experimental;
    public final String notes;
    /** Multi-file models (voice, OCR): installed as a directory; empty for single-file models. */
    public final List<FileSpec> files;
    /** Ids of models that must be installed too (e.g. a voice needs the shared espeak-ng data). */
    public final List<String> dependsOn;
    /** Packs that include this model: lite, standard, pro, ultra. */
    public final List<String> packs;
    /** Comes only inside the app and is read from there: no address to download from, no second copy on the phone. */
    public final boolean inApp;
    /** When the app brings it, it is read from the app too; without it, it is a download like the others. */
    public final boolean direct;
    /** Hardware gate: minimum total device RAM and the ARM features the runtime was built for. */
    public final int minDeviceRamMb;
    /** Rerankers: calibrated abstention logit (RAG_BENCHMARK.md); 0 for other roles. */
    public final double threshold;

    /** The whole model as one file served by the central, for the models made here; null for the ones their authors serve. */
    public final Pack pack;

    /** Fixed inside the app: what the central serves must match it. */
    public static final class Pack {
        public final String name, sha256;
        public final long sizeBytes;
        Pack(Map<String, Object> m, String owner) {
            name = req(m, "name"); sha256 = req(m, "sha256").toLowerCase(Locale.ROOT); sizeBytes = Json.num(m, "sizeBytes", -1);
            if (!name.matches("[a-z0-9][a-z0-9-]{1,63}")) throw new IllegalArgumentException(owner + ": nome de pacote inválido");
            if (!sha256.matches("[0-9a-f]{64}") || sizeBytes <= 0) throw new IllegalArgumentException(owner + ": pacote sem tamanho ou SHA-256");
        }
    }

    /** One file of a multi-file model, at a relative path inside the model directory. */
    public static final class FileSpec {
        public final String path, url, sha256;
        public final long sizeBytes;
        FileSpec(Map<String, Object> m, String owner, boolean noAddress) {
            path = req(m, "path"); url = noAddress ? "" : req(m, "url"); sha256 = req(m, "sha256").toLowerCase(Locale.ROOT);
            sizeBytes = Json.num(m, "sizeBytes", -1);
            if (!path.matches("[A-Za-z0-9._!-]+(/[A-Za-z0-9._!-]+)*") || path.contains("..")) throw new IllegalArgumentException(owner + ": caminho inválido " + path);
            if (!sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException(owner + ": sha256 inválido em " + path);
            if (!noAddress && !url.startsWith("https://")) throw new IllegalArgumentException(owner + ": somente HTTPS");
            if (sizeBytes < 0) throw new IllegalArgumentException(owner + ": tamanho ausente em " + path);
        }
    }

    ModelSpec(Map<String, Object> m) {
        id = req(m, "id"); name = req(m, "name"); family = Json.str(m, "family", ""); version = Json.str(m, "version", "");
        source = req(m, "source"); license = req(m, "license"); licenseUrl = Json.str(m, "licenseUrl", "");
        modality = Json.str(m, "modality", "text"); architecture = Json.str(m, "architecture", ""); quantization = Json.str(m, "quantization", "");
        inApp = Json.bool(m, "inApp", false);
        direct = Json.bool(m, "direct", false);
        @SuppressWarnings("unchecked") Map<String, Object> pm = (Map<String, Object>) m.get("pack");
        pack = pm == null ? null : new Pack(pm, id);
        List<FileSpec> fs = new ArrayList<>();
        for (Object o : Json.list(m, "files")) {
            @SuppressWarnings("unchecked") Map<String, Object> fm = (Map<String, Object>) o;
            fs.add(new FileSpec(fm, Json.str(m, "id", "?"), inApp || pack != null));
        }
        files = Collections.unmodifiableList(fs);
        dependsOn = Json.strings(m, "dependsOn"); packs = Json.strings(m, "packs");
        minDeviceRamMb = (int) Json.num(m, "minDeviceRamMb", 0);
        threshold = Json.dbl(m, "threshold", 0);
        url = files.isEmpty() ? req(m, "url") : Json.str(m, "url", "");
        sha256 = files.isEmpty() ? req(m, "sha256").toLowerCase(Locale.ROOT) : Json.str(m, "sha256", "");
        runtime = Json.str(m, "runtime", "llama.cpp");
        template = Json.str(m, "template", "chatml");
        long sum = 0;
        for (FileSpec f : files) sum += f.sizeBytes;
        sizeBytes = files.isEmpty() ? Json.num(m, "sizeBytes", -1) : sum; ramMb = (int) Json.num(m, "ramMb", 0); contextLength = (int) Json.num(m, "contextLength", 4096);
        quality = (int) Json.num(m, "quality", 0);
        languages = Json.strings(m, "languages"); capabilities = Json.strings(m, "capabilities");
        role = Json.str(m, "role", "main"); experimental = Json.bool(m, "experimental", false); notes = Json.str(m, "notes", "");
        if (!id.matches("[a-z0-9][a-z0-9._-]{1,63}")) throw new IllegalArgumentException("model id inválido: " + id);
        if (pack != null && files.isEmpty()) throw new IllegalArgumentException(id + ": pacote sem a lista de arquivos");
        if (files.isEmpty() && !sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException(id + ": sha256 inválido");
        if (files.isEmpty() && !url.startsWith("https://")) throw new IllegalArgumentException(id + ": somente HTTPS");
        Set<String> paths = new HashSet<>();
        for (FileSpec f : files) if (!paths.add(f.path)) throw new IllegalArgumentException(id + ": arquivo repetido " + f.path);
        if (sizeBytes <= 0) throw new IllegalArgumentException(id + ": tamanho ausente");
    }

    static String req(Map<String, Object> m, String k) {
        String v = Json.str(m, k, null);
        if (v == null || v.isEmpty()) throw new IllegalArgumentException("manifesto: campo obrigatório " + k);
        return v;
    }

    /** What crosses the network to have it. */
    public long downloadBytes() { return pack == null ? sizeBytes : pack.sizeBytes; }

    public boolean isBundle() { return !files.isEmpty(); }

    public String fileName() { return isBundle() ? id + ".d" : id + (url.endsWith(".gguf") ? ".gguf" : ".bin"); }

    public static List<ModelSpec> parseManifest(String json) {
        Map<String, Object> root = Json.object(json);
        if (Json.num(root, "schema", 0) != 1) throw new IllegalArgumentException("manifesto: schema desconhecido");
        List<ModelSpec> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object o : Json.list(root, "models")) {
            @SuppressWarnings("unchecked") ModelSpec s = new ModelSpec((Map<String, Object>) o);
            if (!ids.add(s.id)) throw new IllegalArgumentException("manifesto: id repetido " + s.id);
            out.add(s);
        }
        for (ModelSpec s : out) for (String d : s.dependsOn)
            if (!ids.contains(d)) throw new IllegalArgumentException("manifesto: " + s.id + " depende de " + d + ", ausente");
        return out;
    }
}
