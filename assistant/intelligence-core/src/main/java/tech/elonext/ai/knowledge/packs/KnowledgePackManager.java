package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelPacks;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Knowledge Pack Manager (§09): installs a pack by downloading each licensed source with the model installer (size and
 * SHA-256 verified, resumable), converting it into a pack part on the device, registering the part for search and
 * deleting the source. Nothing is installed automatically; parts already built are kept when installation is paused.
 *
 * <p>The owner can also bring a pack in a file ({@link #importPack}). Every pack, from the catalog or from a file, keeps
 * its manifest and the version before the current one in {@code <id>.json}, so an update can be undone.
 */
public final class KnowledgePackManager {
    public interface Listener { void status(String text); }

    private final ModelInstaller installer;
    private final File dir;
    private final Function<File, Db> opener;
    private final KnowledgePacks packs;
    private final Map<File, Db> open = new HashMap<>();

    public KnowledgePackManager(ModelInstaller installer, File dir, Function<File, Db> opener, KnowledgePacks packs) {
        this.installer = installer; this.dir = dir; this.opener = opener; this.packs = packs;
        dir.mkdirs();
    }

    private volatile Official.Fetcher fetcher;

    /**
     * Default ceiling for all installed knowledge (12 GiB): both Wikipédia bases, the law and Wikisource packs fit, and
     * the rest of the phone's 30 GB AI budget stays for the models. The owner can change it ({@link #setStorageLimit}).
     */
    public static final long DEFAULT_LIMIT = 12L << 30;
    private volatile long knowledgeLimit = DEFAULT_LIMIT;

    /** Ceiling for the space all knowledge packs may take together, in bytes; 0 or less means no ceiling. */
    public void setStorageLimit(long bytes) { knowledgeLimit = bytes; }
    public long storageLimit() { return knowledgeLimit; }

    /** Bytes the installed packs take now (every part file and its journal in the packs folder). */
    public long bytesUsed() {
        long t = 0;
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile() && (f.getName().endsWith(".db") || f.getName().contains(".db-"))) t += f.length();
        return t;
    }

    /**
     * Refuses, before any download, a pack whose expected size would take the knowledge past the ceiling; the message
     * says how much it needs, how much is left and what to do. Parts already built count as installed.
     */
    public void checkStorage(KnowledgePackSpec s) throws IOException {
        long max = knowledgeLimit;
        if (max <= 0) return;
        KnowledgePackSpec e = effective(s);
        long expected = Math.max(e.estimatedBytes, e.downloadBytes());
        long still = Math.max(0, expected - bytesOnDisk(e));
        long used = bytesUsed(), left = Math.max(0, max - used);
        if (still > left)
            throw new IOException("limite de espaço do conhecimento: " + s.title + " precisa de ≈ " + mb(still) + " MB e restam " + mb(left)
                + " MB dos " + mb(max) + " MB permitidos (" + mb(used) + " MB já em uso). Remova um pacote ou aumente o limite na central de controle.");
    }

    private static long mb(long b) { return (b + (1 << 20) - 1) >> 20; }

    /** How the app reads the publisher's checksum files (HTTPS); without it, official sources cannot be installed. */
    public void setFetcher(Official.Fetcher f) { fetcher = f; }

    private File pinFile(KnowledgePackSpec s) { return new File(dir, s.id + (s.revision.isEmpty() ? "" : "@" + s.revision) + ".pins"); }

    /** The entry with its official sources pinned, when they were pinned on this device; otherwise as given. */
    public synchronized KnowledgePackSpec effective(KnowledgePackSpec s) {
        PackManifest a = state(s.id).active;
        if (s.revision.isEmpty() && a != null && !a.url.isEmpty() && s.official.size() == 1 && !a.url.equals(s.official.get(0))) s = s.withOfficial(a.url, a.date, a.revision);
        if (!s.unresolved()) return s;
        File f = pinFile(s);
        if (!f.isFile()) return s;
        try {
            List<Official.Pin> pins = new ArrayList<>();
            for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n"))
                if (!line.trim().isEmpty()) pins.add(Official.Pin.parse(line));
            return s.pinned(pins);
        } catch (IOException | RuntimeException e) {
            return s; // unreadable pin: resolved again (and compared) at the next install
        }
    }

    /** Reads size and SHA-256 from the publisher and pins them; a pin already on the device is never replaced silently. */
    public synchronized KnowledgePackSpec pin(KnowledgePackSpec s, Listener listener) throws IOException {
        KnowledgePackSpec e = effective(s);
        if (!e.unresolved()) return e;
        s = e;
        Official.Fetcher f = fetcher;
        if (f == null) throw new IOException("sem acesso à rede para conferir o arquivo oficial");
        List<Official.Pin> pins = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (String url : s.official) {
            if (listener != null) listener.status("Conferindo tamanho e SHA-256 oficiais de " + url.substring(url.lastIndexOf('/') + 1) + "…");
            Official.Pin p = Official.resolve(url, f);
            pins.add(p);
            b.append(p.line()).append('\n');
        }
        KnowledgePackSpec pinned = s.pinned(pins);
        Files.write(pinFile(s).toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        return pinned;
    }

    public File partFile(KnowledgePackSpec s, int part) { return partFile(s.id, s.revision, part); }
    private File partFile(String id, String revision, int part) { return new File(dir, id + (revision.isEmpty() ? "" : "@" + revision) + "-" + part + ".db"); }

    private synchronized Db db(File f) { return open.computeIfAbsent(f, opener); }

    /** Parts of this pack fully built. */
    public synchronized int builtParts(KnowledgePackSpec s) {
        s = effective(s);
        int n = 0;
        for (int p = 1; p <= s.sources.size(); p++) if (complete(partFile(s, p))) n++;
        return n;
    }

    private boolean complete(File f) {
        if (!f.isFile()) return false;
        try { return "complete".equals(PackBuilder.get(db(f), "state")); } catch (RuntimeException e) { return false; }
    }

    /** Registers every complete part on disk (at start-up). */
    public synchronized int loadInstalled(List<KnowledgePackSpec> catalog) {
        int n = 0;
        for (KnowledgePackSpec entry : catalog) {
            if (!state(entry.id).enabled) continue;
            KnowledgePackSpec s = effective(entry);
            n += register(s.id, s.revision, s.parts());
        }
        for (PackState st : imported()) if (st.enabled && st.active != null) n += register(st.id, st.active.revision, 1);
        return n;
    }

    /** What each part really is: on disk, built, format, registered for search, articles, and whether its index answers. */
    public synchronized List<String> status(KnowledgePackSpec s) {
        s = effective(s);
        List<String> out = new ArrayList<>();
        Set<String> registered = new HashSet<>();
        for (KnowledgePacks.Pack p : packs.list()) registered.add(p.id);
        for (int p = 1; p <= s.sources.size(); p++) {
            File f = partFile(s, p);
            if (!f.isFile()) { out.add("Parte " + p + ": não baixada"); continue; }
            try {
                Db d = db(f);
                String state = PackBuilder.get(d, "state"), format = PackBuilder.get(d, "format");
                long articles = d.count("SELECT COUNT(*) FROM articles");
                boolean answers = "complete".equals(state) && PackBuilder.indexAnswers(d);
                out.add("Parte " + p + ": " + (f.length() >> 20) + " MB, " + articles + " artigos, estado " + state + ", formato " + format
                    + (registered.contains(s.partId(p)) ? ", registrada para busca" : ", NÃO registrada para busca")
                    + (answers ? ", índice responde" : ", índice NÃO responde")
                    + (d.first("SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'articles_title'") != null ? ", busca por título" : ", sem índice de títulos (Reparar adiciona)"));
            } catch (RuntimeException e) {
                out.add("Parte " + p + ": arquivo não abre (" + e.getMessage() + ")");
            }
        }
        return out;
    }

    /**
     * Non-destructive repair: rebuilds the index of every built part whose index does not answer (or that was left
     * "repairing"), from the chunks already on the device, and registers the parts. No download.
     */
    public boolean repair(KnowledgePackSpec s, Listener listener, BooleanSupplier cancelled) throws IOException {
        s = effective(s);
        for (int p = 1; p <= s.sources.size(); p++) {
            File f = partFile(s, p);
            if (!f.isFile()) continue;
            Db d = db(f);
            String state = PackBuilder.get(d, "state");
            boolean broken = "repairing".equals(state) || "complete".equals(state) && !PackBuilder.indexAnswers(d);
            if (broken) {
                final int fp = p;
                packs.remove(s.partId(p));
                if (!PackBuilder.repairIndex(d, pr -> { if (listener != null) listener.status("Reparando índice da parte " + fp + ": " + pr.chunks + " de " + pr.groups + " trechos"); }, cancelled)) return false;
            }
            if ("complete".equals(PackBuilder.get(d, "state")) && state(s.id).enabled) {
                if (listener != null) listener.status("Parte " + p + ": índice de títulos");
                PackBuilder.titleIndex(d); // packs built by 0.3.0 lack it; minutes, not a rebuild
                packs.add(d);
            }
        }
        if (listener != null) listener.status("Reparo concluído: " + s.title);
        return true;
    }

    public long bytesOnDisk(KnowledgePackSpec s) {
        s = effective(s);
        long t = 0;
        for (int p = 1; p <= s.sources.size(); p++) t += partFile(s, p).length();
        return t;
    }

    /**
     * Installs the missing parts, one source at a time. Returns true when all parts are built, false if cancelled.
     * Needs free space for one source plus one part at a time, checked before each download.
     */
    public boolean install(KnowledgePackSpec spec, Listener listener, BooleanSupplier cancelled) throws IOException {
        checkStorage(spec);   // before the publisher is even asked: nothing is fetched for a pack that cannot fit
        final KnowledgePackSpec s = pin(spec, listener);
        for (int p = 1; p <= s.sources.size(); p++) {
            File part = partFile(s, p);
            if (complete(part)) continue;
            // An index repair that was interrupted resumes from the chunks on the device: never a new download.
            if (part.isFile() && "repairing".equals(PackBuilder.get(db(part), "state"))) {
                if (!PackBuilder.repairIndex(db(part), null, cancelled)) return false;
                if (state(s.id).enabled) packs.add(db(part));
                continue;
            }
            if (cancelled.getAsBoolean()) return false;
            ModelSpec src = s.sources.get(p - 1);
            // A Parquet source grows about 3× into the pack; a ZIM (HTML) shrinks, so the estimate of the pack counts.
            long need = src.url.endsWith(".zim") ? src.sizeBytes + s.estimatedBytes / s.sources.size() * 6 / 5
                : src.sizeBytes + Math.max(src.sizeBytes * 3, s.estimatedBytes / s.sources.size());
            checkBudget(Math.max(0, s.estimatedBytes / s.sources.size() - part.length()));
            if (dir.getUsableSpace() < need) throw new IOException("espaço insuficiente: são necessários " + (need >> 20) + " MB livres para a parte " + p);
            final int fp = p;
            if (installer.state(src.id) != ModelInstaller.State.INSTALLED) {
                if (listener != null) listener.status("Baixando arquivo-fonte " + p + " de " + s.sources.size() + "…");
                installer.download(src, (id, done, total) -> { if (listener != null) listener.status("Arquivo-fonte " + fp + "/" + s.sources.size() + ": " + (done >> 20) + " de " + (total >> 20) + " MB"); });
                if (installer.state(src.id) != ModelInstaller.State.INSTALLED) return false; // paused
            }
            if (listener != null) listener.status("Construindo a parte " + p + " de " + s.sources.size() + "…");
            Db db = db(part);
            boolean done = PackBuilder.build(db, Collections.singletonList(installer.fileFor(src)), s.meta(p),
                pr -> { if (listener != null) listener.status("Parte " + fp + "/" + s.sources.size() + ": " + pr); }, cancelled);
            if (!done) return false;
            if (state(s.id).enabled) packs.add(db);
            installer.remove(src); // the source is no longer needed: frees its space before the next one
        }
        activate(manifest(s));
        if (listener != null) listener.status("Pacote instalado: " + s.title);
        return true;
    }

    /** Unregisters and deletes every part, the version kept for undoing, and any downloaded source of this pack. */
    public synchronized void remove(KnowledgePackSpec s) throws IOException {
        s = effective(s);
        for (int p = 1; p <= s.sources.size(); p++) {
            packs.remove(s.partId(p));
            deletePart(partFile(s, p));
            if (installer.state(s.sources.get(p - 1).id) != ModelInstaller.State.AVAILABLE) installer.remove(s.sources.get(p - 1));
        }
        removeState(s.id);
    }

    private void deletePart(File f) {
        Db d = open.remove(f);
        if (d instanceof AutoCloseable) try { ((AutoCloseable) d).close(); } catch (Exception ignored) { }
        for (String suffix : new String[] {"", "-journal", "-wal", "-shm"}) new File(f.getPath() + suffix).delete();
    }

    // ------------------------------------------------------------------ versions, state and budget

    /** What the device knows of one pack besides its files: on or off, the current version and the one before it. */
    private static final class PackState {
        final String id;
        boolean imported, enabled = true;
        PackManifest active, previous, pending;
        /** File name (in the import folder) the pending version is being built from. */
        String file = "";
        PackState(String id) { this.id = id; }
    }

    private final Map<String, PackState> states = new HashMap<>();

    private File stateFile(String id) { return new File(dir, id + ".json"); }

    private synchronized PackState state(String id) {
        PackState st = states.get(id);
        if (st != null) return st;
        st = new PackState(id);
        File f = stateFile(id);
        if (f.isFile()) try {
            Map<String, Object> m = Json.object(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            st.imported = Json.bool(m, "imported", false); st.enabled = Json.bool(m, "enabled", true); st.file = Json.str(m, "file", "");
            st.active = PackManifest.of(Json.map(m, "active")); st.previous = PackManifest.of(Json.map(m, "previous")); st.pending = PackManifest.of(Json.map(m, "pending"));
        } catch (IOException | RuntimeException e) { /* unreadable: the parts on disk still say what is installed */ }
        states.put(id, st);
        return st;
    }

    private void save(PackState st) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1); m.put("imported", st.imported); m.put("enabled", st.enabled);
        if (st.active != null) m.put("active", st.active.map());
        if (st.previous != null) m.put("previous", st.previous.map());
        if (st.pending != null) { m.put("pending", st.pending.map()); m.put("file", st.file); }
        File f = stateFile(st.id), tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), Json.write(m).getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private void removeState(String id) {
        PackState st = state(id);
        for (File f : files(id)) deletePart(f);
        if (!st.file.isEmpty()) new File(importDir(), st.file).delete();
        File[] pins = dir.listFiles((d, n) -> n.equals(id + ".pins") || n.startsWith(id + "@") && n.endsWith(".pins"));
        if (pins != null) for (File p : pins) p.delete();
        stateFile(id).delete();
        states.remove(id);
    }

    /** Part files of this pack on disk, of any version. */
    private File[] files(String id) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(id) + "(@[a-z0-9-]+)?-\\d+\\.db");
        File[] f = dir.listFiles((d, n) -> p.matcher(n).matches());
        return f == null ? new File[0] : f;
    }

    /** Every pack file on the device, kept versions included. */
    public List<File> usedFiles() {
        File[] f = dir.listFiles((d, n) -> n.endsWith(".db"));
        if (f == null) return Collections.emptyList();
        Arrays.sort(f);
        return Arrays.asList(f);
    }

    private boolean of(PackManifest m, File f) { if (m != null) for (int p = 1; p <= m.parts; p++) if (partFile(m.id, m.revision, p).equals(f)) return true; return false; }

    private void deleteVersion(PackManifest m) { for (int p = 1; p <= m.parts; p++) deletePart(partFile(m.id, m.revision, p)); }

    private boolean complete(PackManifest m) { for (int p = 1; p <= m.parts; p++) if (!complete(partFile(m.id, m.revision, p))) return false; return true; }

    private int register(String id, String revision, int parts) {
        int n = 0;
        for (int p = 1; p <= parts; p++) {
            File f = partFile(id, revision, p);
            if (complete(f)) try { packs.add(db(f)); n++; } catch (RuntimeException ignored) { }
        }
        return n;
    }

    private List<PackState> imported() {
        List<PackState> out = new ArrayList<>();
        File[] f = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (f == null) return out;
        Arrays.sort(f);
        for (File x : f) { PackState st = state(x.getName().substring(0, x.getName().length() - 5)); if (st.imported) out.add(st); }
        return out;
    }

    private PackManifest manifest(KnowledgePackSpec s) {
        Map<String, Object> m = new LinkedHashMap<>();
        StringBuilder sha = new StringBuilder();
        for (ModelSpec x : s.sources) sha.append(sha.length() == 0 ? "" : " ").append(x.sha256);
        String date = PackBuilder.get(db(partFile(s, 1)), "snapshot");
        m.put("id", s.id); m.put("name", s.title); m.put("source", s.source); m.put("license", s.license); m.put("date", date == null ? s.snapshot : date);
        m.put("version", date == null ? s.snapshot : date); m.put("language", s.language); m.put("sha256", sha.toString());
        m.put("url", s.official.isEmpty() ? s.sources.get(0).url : s.official.get(0)); m.put("revision", s.revision); m.put("parts", s.parts());
        m.put("sourceBytes", s.downloadBytes());
        return PackManifest.of(m);
    }

    /** Makes a fully built version the current one; the one it replaces is kept for undoing and the older one deleted. */
    private synchronized void activate(PackManifest m) throws IOException {
        PackState st = state(m.id);
        long bytes = 0, articles = 0;
        String date = null;
        for (int p = 1; p <= m.parts; p++) {
            File f = partFile(m.id, m.revision, p);
            bytes += f.length(); articles += db(f).count("SELECT COUNT(*) FROM articles");
            date = PackBuilder.get(db(f), "snapshot");
        }
        m = m.built(bytes, articles, date);
        if (st.active != null && !st.active.revision.equals(m.revision)) {
            if (st.previous != null && !st.previous.revision.equals(m.revision)) deleteVersion(st.previous);
            st.previous = st.active;
        }
        st.active = m;
        st.pending = null;
        st.file = "";
        save(st);
        for (File f : files(m.id)) if (!of(st.active, f) && !of(st.previous, f)) deletePart(f);   // versions given up half-way
        if (st.enabled) register(m.id, m.revision, m.parts);
    }

    /** Turns a pack on or off for answers. Its files stay on the device. */
    public synchronized void setEnabled(String id, boolean on, List<KnowledgePackSpec> catalog) throws IOException {
        PackState st = state(id);
        st.enabled = on;
        save(st);
        KnowledgePackSpec s = entry(id, catalog);
        int parts = s != null ? effective(s).parts() : st.active == null ? 0 : st.active.parts;
        String rev = s != null ? effective(s).revision : st.active == null ? "" : st.active.revision;
        if (on) register(id, rev, parts); else for (int p = 1; p <= parts; p++) packs.remove(id + "#" + p);
    }

    /** Out of the answers without touching the files or the owner's choice (the light app leaves the encyclopedias resting). */
    public synchronized void unload(KnowledgePackSpec spec) {
        KnowledgePackSpec s = effective(spec);
        for (int p = 1; p <= s.parts(); p++) packs.remove(s.partId(p));
    }

    public boolean enabled(String id) { return state(id).enabled; }

    private static KnowledgePackSpec entry(String id, List<KnowledgePackSpec> catalog) { for (KnowledgePackSpec s : catalog) if (s.id.equals(id)) return s; return null; }

    /** Goes back to the version kept before the current one. False when there is none to go back to. */
    public synchronized boolean rollback(String id) throws IOException {
        PackState st = state(id);
        if (st.previous == null || !complete(st.previous)) return false;
        PackManifest now = st.active;
        st.active = st.previous;
        st.previous = now;
        save(st);
        if (st.enabled) register(id, st.active.revision, st.active.parts);
        return true;
    }

    /** Removes a pack by id: from the catalog or brought by the owner. */
    public synchronized void remove(String id, List<KnowledgePackSpec> catalog) throws IOException {
        KnowledgePackSpec s = entry(id, catalog);
        if (s != null) { remove(s); return; }
        PackState st = state(id);
        for (int p = 1; p <= (st.active == null ? 1 : st.active.parts); p++) packs.remove(id + "#" + p);
        removeState(id);
    }

    public enum Update { DONE, CURRENT, PAUSED }

    /**
     * Looks in the publisher's listing for a newer file of the same series and, when there is one, installs it beside the
     * current version, which keeps answering until the new one is ready and stays available for {@link #rollback}.
     */
    public Update update(KnowledgePackSpec entry, Listener listener, BooleanSupplier cancelled) throws IOException {
        KnowledgePackSpec cur = effective(entry);
        if (cur.official.size() != 1) return Update.CURRENT; // pinned to one revision: a newer one arrives with the app
        Official.Fetcher f = fetcher;
        if (f == null) throw new IOException("sem acesso à rede para procurar atualização");
        String mine = cur.official.get(0), folder = mine.substring(0, mine.lastIndexOf('/') + 1), name = mine.substring(folder.length());
        String newest = Official.newestListed(f.text(folder), name.replaceFirst("\\d{4}-\\d{2}\\.zim$", ""));
        if (newest == null || newest.compareTo(name) <= 0) {
            if (listener != null) listener.status("Já é a versão mais recente publicada.");
            return Update.CURRENT;
        }
        String month = newest.substring(newest.length() - 11, newest.length() - 4);
        KnowledgePackSpec next = entry.withOfficial(folder + newest, month + "-01", month.replace("-", ""));
        synchronized (this) {   // a pack installed before manifests existed gets one now, so it can be brought back
            PackState st = state(entry.id);
            if (st.active == null && builtParts(cur) == cur.parts() && !cur.unresolved()) { st.active = manifest(cur); save(st); }
        }
        return install(next, listener, cancelled) ? Update.DONE : Update.PAUSED;
    }

    private volatile long limit;

    /** Storage the owner allows for models, knowledge and memories together (30 GB unless changed). */
    public long limitBytes() {
        if (limit == 0) {
            long l = ModelPacks.GLOBAL_LIMIT_BYTES;
            try { l = Long.parseLong(new String(Files.readAllBytes(new File(dir, "limite.txt").toPath()), StandardCharsets.UTF_8).trim()); } catch (IOException | NumberFormatException e) { /* default */ }
            limit = l;
        }
        return limit;
    }

    public void setLimitBytes(long bytes) throws IOException {
        if (bytes < 4L << 30 || bytes > 2048L << 30) throw new IllegalArgumentException("o limite vai de 4 GB a 2 TB");
        Files.write(new File(dir, "limite.txt").toPath(), String.valueOf(bytes).getBytes(StandardCharsets.UTF_8));
        limit = bytes;
    }

    /** Bytes of the packs on the device, unfinished ones and kept versions included. */
    public long usedBytes() { return tree(dir); }

    private static long tree(File f) {
        if (f.isFile()) return f.length();
        long t = 0;
        File[] k = f.listFiles();
        if (k != null) for (File x : k) t += tree(x);
        return t;
    }

    /** What still fits in the limit, after models, packs and the share kept for memories. */
    public long remainingBytes() { return limitBytes() - ModelPacks.MEMORY_RESERVE_BYTES - installer.usedBytes() - usedBytes(); }

    /** The finished pack must fit the limit; the source file exists only while it is converted and is checked against the free space. */
    private void checkBudget(long pack) throws IOException {
        long left = remainingBytes();
        if (pack > left) throw new IOException("passaria do limite de " + PackManifest.size(limitBytes()) + " para o assistente: faltam " + PackManifest.size(pack - left) + ". Remova algo ou aumente o limite.");
    }

    // ------------------------------------------------------------------ packs the owner brings in a file

    private File importDir() { return new File(dir, "import"); }

    /**
     * Installs a pack from a file: a Kiwix ZIM of any project, or a {@link TextPack}. The file is copied in blocks (a
     * copy cut half-way continues when the same file is chosen again), its structure and checksum are verified, its
     * origin, license, date and size are read from it, and only then it is converted. Nothing in it is ever executed.
     * Returns the manifest, or null when it was paused ({@link #resumeImport} goes on from there).
     */
    public PackManifest importPack(PackSource src, Listener listener, BooleanSupplier cancelled) throws IOException {
        byte[] head = new byte[80];
        int got = 0;
        try (InputStream in = src.open(0)) { for (int n; got < 80 && (n = in.read(head, got, 80 - got)) > 0; ) got += n; }
        long declared = ZimReader.declaredLength(Arrays.copyOf(head, got)), size = src.size();
        boolean zim = got >= 4 && ZimReader.le32(head, 0) == ZimReader.MAGIC;
        if (zim && declared < 0) throw new IOException("o arquivo ZIM está danificado (cabeçalho inválido)");
        if (zim && size >= 0 && size != declared) throw new IOException("o arquivo ZIM está incompleto: deveria ter " + PackManifest.size(declared) + " e tem " + PackManifest.size(size));
        if (!zim && !TextPack.isTextPack(new File(src.name()))) throw new IOException("formato não aceito: traga um arquivo ZIM do Kiwix ou um pacote de texto (.txt, .md ou .elxpack)");
        if (!zim && size > TextPack.MAX_BYTES) throw new IOException("pacote de texto maior que " + (TextPack.MAX_BYTES >> 20) + " MB");
        long expected = zim ? declared : Math.max(size, 0), pack = zim ? expected * 6 / 10 : expected * 3;
        File folder = importDir();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("sem pasta para importar");
        File part = new File(folder, slug(src.name(), 40) + "-" + expected + (zim ? ".zim" : ".elxpack") + ".part");
        if (!zim) part.delete();
        checkBudget(pack);
        long need = expected - part.length() + pack + (256L << 20);
        if (dir.getUsableSpace() < need) throw new IOException("espaço insuficiente: são necessários " + PackManifest.size(need) + " livres");
        long have = part.length(), max = zim ? declared : TextPack.MAX_BYTES;
        if (have > max) { part.delete(); have = 0; }
        if (!zim || have < declared) try (InputStream in = src.open(have); OutputStream out = new FileOutputStream(part, true)) {
            byte[] b = new byte[1 << 18];
            long shown = have;
            for (int n; (n = in.read(b)) > 0; ) {
                if (cancelled.getAsBoolean()) return null;
                have += n;
                if (have > max) break;
                out.write(b, 0, n);
                if (listener != null && have - shown >= 8 << 20) { shown = have; listener.status("Copiando: " + (have >> 20) + (expected > 0 ? " de " + (expected >> 20) : "") + " MB"); }
            }
        }
        if (have > max) { part.delete(); throw new IOException("o arquivo é maior do que deveria"); }
        if (zim && have != declared) throw new IOException("a cópia parou antes do fim; escolha o mesmo arquivo de novo para continuar");
        if (listener != null) listener.status("Conferindo o arquivo…");
        File file = new File(part.getPath().substring(0, part.getPath().length() - 5));
        PackManifest m;
        try { m = inspect(part, zim, src.name()); }
        catch (IOException | RuntimeException e) { part.delete(); throw e instanceof IOException ? (IOException) e : new IOException("arquivo danificado: " + e.getMessage(), e); }
        synchronized (this) {
            PackState st = state(m.id);
            if (st.active != null && st.active.sha256.equals(m.sha256) && complete(st.active)) {
                part.delete();
                if (listener != null) listener.status("Este pacote já está instalado: " + st.active.name);
                return st.active;
            }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (st.pending != null && !st.pending.sha256.equals(m.sha256)) { deleteVersion(st.pending); if (!st.file.equals(file.getName())) new File(folder, st.file).delete(); }
            st.imported = true; st.pending = m; st.file = file.getName();
            save(st);
        }
        return resumeImport(m.id, listener, cancelled);
    }

    /** Builds (or goes on building) an import whose file is already copied and checked. Null when paused again. */
    public PackManifest resumeImport(String id, Listener listener, BooleanSupplier cancelled) throws IOException {
        PackState st = state(id);
        PackManifest m = st.pending;
        File file = new File(importDir(), st.file);
        if (m == null) return st.active;
        if (!file.isFile()) throw new IOException("o arquivo copiado não está mais no aparelho; escolha-o de novo");
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("id", id + "#1"); meta.put("title", m.name); meta.put("source", m.source); meta.put("license", m.license);
        meta.put("language", m.language); meta.put("imported", "1"); meta.put("sha256", m.sha256);
        if (!m.date.isEmpty()) meta.put("snapshot", m.date);
        Db db = db(partFile(id, m.revision, 1));
        if (!PackBuilder.build(db, Collections.singletonList(file), meta, pr -> { if (listener != null) listener.status("Organizando " + m.name + ": " + pr.articles + " textos"); }, cancelled)) return null;
        if (db.count("SELECT COUNT(*) FROM articles") == 0) {
            synchronized (this) { deleteVersion(m); file.delete(); st.pending = null; st.file = ""; if (st.active == null) removeState(id); else save(st); }
            throw new IOException("o arquivo não tem textos que eu consiga ler");
        }
        activate(m);
        file.delete();
        if (listener != null) listener.status("Pacote instalado: " + m.name);
        return state(id).active;
    }

    /** Verifies the copied file and reads its manifest from its own metadata. */
    private static PackManifest inspect(File f, boolean zim, String shownName) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        String[] sums = digests(f, zim ? f.length() - 16 : -1);
        m.put("sha256", sums[0]);
        m.put("sourceBytes", f.length());
        String name, date, version, key;
        if (zim) {
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                byte[] want = new byte[16];
                r.seek(f.length() - 16);
                r.readFully(want);
                if (!hex(want).equals(sums[1])) throw new IOException("a soma de verificação do arquivo ZIM não confere; copie-o de novo");
            }
            try (ZimReader z = new ZimReader(f)) {
                if (z.articles().length == 0) throw new IOException("o arquivo ZIM não tem textos");
                name = or(z.metadata("Title"), shownName);
                key = or(z.metadata("Name"), name);
                date = or(z.metadata("Date"), "");
                version = date;
                String site = z.site(), by = z.metadata("Publisher"), who = z.metadata("Creator"), lic = z.metadata("License");
                String from = site != null ? site : who;
                m.put("source", from == null && by == null ? PackManifest.UNSTATED : (from == null ? "" : from) + (by == null ? "" : (from == null ? "" : ", arquivo de ") + by));
                m.put("license", lic != null ? lic : site != null && ZimReader.wiki(site) && !site.endsWith("vikidia.org") && !site.contains("wikinews") ? "CC BY-SA 4.0 / GFDL (licença do projeto Wikimedia; o arquivo não traz esse campo)" : PackManifest.UNSTATED);
                m.put("language", or(z.metadata("Language"), ""));
                if (site != null) m.put("url", "https://" + site + "/");
            }
        } else {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            Map<String, String> h = TextPack.header(text);
            TextPack.parse(text);
            name = or(h.get("titulo"), shownName.replaceFirst("\\.[^.]+$", ""));
            key = or(h.get("id"), name);
            date = or(h.get("data"), "");
            version = or(h.get("versao"), date);
            m.put("source", or(h.get("origem"), or(h.get("fonte"), PackManifest.UNSTATED)));
            m.put("license", or(h.get("licenca"), PackManifest.UNSTATED));
            m.put("language", or(h.get("idioma"), "pt"));
        }
        if (!date.matches("\\d{4}-\\d{2}-\\d{2}")) date = "";
        m.put("id", "meu-" + slug(key, 48));
        m.put("name", Text.clip(name, 120)); m.put("date", date); m.put("version", Text.clip(version, 40));
        m.put("revision", (date.replace("-", "") + "-" + sums[0].substring(0, 10)).replaceFirst("^-", ""));
        return PackManifest.of(m);
    }

    private static String or(String a, String b) { return a == null || a.trim().isEmpty() ? b : a.trim(); }

    static String slug(String s, int max) {
        String x = Text.fold(s).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+", "");
        x = (x.length() > max ? x.substring(0, max) : x).replaceAll("-+$", "");
        return x.isEmpty() ? "pacote" : x;
    }

    /** SHA-256 of the file and, when md5Bytes ≥ 0, MD5 of its first bytes (the ZIM's own checksum), in one reading. */
    private static String[] digests(File f, long md5Bytes) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256"), md5 = MessageDigest.getInstance("MD5");
            byte[] b = new byte[1 << 18];
            long left = md5Bytes;
            for (int n; (n = in.read(b)) > 0; ) {
                sha.update(b, 0, n);
                if (left > 0) { int k = (int) Math.min(left, n); md5.update(b, 0, k); left -= k; }
            }
            return new String[] {hex(sha.digest()), md5Bytes < 0 ? "" : hex(md5.digest())};
        } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    private static String hex(byte[] d) { StringBuilder b = new StringBuilder(); for (byte x : d) b.append(String.format("%02x", x)); return b.toString(); }

    // ------------------------------------------------------------------ what the screen shows

    /** One line per pack: the built-in knowledge, the owner's packs, then the catalog. */
    public synchronized List<PackView> views(List<KnowledgePackSpec> catalog) {
        List<PackView> out = new ArrayList<>();
        Set<String> on = new HashSet<>();
        for (KnowledgePacks.Pack p : packs.list()) {
            on.add(p.id);
            if (p.id.equals(EssentialPack.ID)) out.add(new PackView(p.id, p.title, PackView.State.BUILT_IN, 0, "", false, false));
        }
        for (PackState st : imported()) {
            PackManifest m = st.active != null ? st.active : st.pending;
            if (m == null) continue;
            boolean building = st.pending != null;
            PackView.State s = st.active == null ? PackView.State.PARTIAL : !st.enabled ? PackView.State.DISABLED : !on.contains(st.id + "#1") ? PackView.State.BROKEN : building ? PackView.State.PARTIAL : PackView.State.INSTALLED;
            out.add(new PackView(st.id, m.name, s, st.active == null ? m.sourceBytes : m.packBytes, action(s), true, st.previous != null));
        }
        for (KnowledgePackSpec entry : catalog) {
            KnowledgePackSpec s = effective(entry);
            int built = builtParts(s), ready = 0;
            for (int p = 1; p <= s.parts(); p++) if (on.contains(s.partId(p))) ready++;
            boolean on1 = state(s.id).enabled;
            PackView.State st = built == 0 ? PackView.State.AVAILABLE : built < s.parts() ? PackView.State.PARTIAL : !on1 ? PackView.State.DISABLED : ready < built ? PackView.State.BROKEN : PackView.State.INSTALLED;
            out.add(new PackView(s.id, s.title, st, built == 0 ? s.downloadBytes() : bytesOnDisk(s), action(st), false, state(s.id).previous != null));
        }
        return out;
    }

    private static String action(PackView.State s) {
        switch (s) {
            case AVAILABLE: return "Instalar";
            case PARTIAL: return "Continuar";
            case DISABLED: return "Ativar";
            case BROKEN: return "Reparar";
            default: return "";
        }
    }

    /** Label and value pairs about one pack, for its own screen: origin, license, date, version, sizes and SHA-256. */
    public synchronized List<String[]> details(String id, List<KnowledgePackSpec> catalog) {
        PackState st = state(id);
        KnowledgePackSpec s = entry(id, catalog);
        PackManifest m = st.active != null ? st.active : st.pending;
        if (m == null && s != null) { KnowledgePackSpec e = effective(s); if (!e.sources.isEmpty() && builtParts(e) == e.parts()) m = manifest(e).built(bytesOnDisk(e), 0, null); }
        List<String[]> out = new ArrayList<>();
        if (m != null) out.addAll(m.lines());
        else if (s != null) {
            out.add(new String[] {"Origem", s.source});
            out.add(new String[] {"Licença", s.license});
            out.add(new String[] {"Data do conteúdo", s.snapshot});
            out.add(new String[] {"Tamanho para baixar", (s.unresolved() ? "cerca de " : "") + PackManifest.size(s.downloadBytes())});
            out.add(new String[] {"Tamanho no aparelho", "cerca de " + PackManifest.size(s.estimatedBytes) + " (estimativa)"});
        }
        for (KnowledgePacks.Pack p : packs.list()) if (m == null && s == null && p.id.equals(id)) {
            out.add(new String[] {"Origem", p.source}); out.add(new String[] {"Licença", p.license});
            out.add(new String[] {"Data do conteúdo", p.snapshot}); out.add(new String[] {"Textos", String.valueOf(p.articles)});
        }
        if (s != null) { out.add(new String[] {"Autoria", s.attribution}); if (!s.notes.isEmpty()) out.add(new String[] {"Observações", s.notes}); }
        if (st.previous != null) out.add(new String[] {"Versão anterior guardada", st.previous.version});
        return out;
    }

    /** Checks and repairs the index of a pack the owner brought (the catalog ones use {@link #repair(KnowledgePackSpec, Listener, BooleanSupplier)}). */
    public boolean repair(String id, Listener listener, BooleanSupplier cancelled) throws IOException {
        PackManifest m = state(id).active;
        if (m == null) return false;
        File f = partFile(id, m.revision, 1);
        if (!f.isFile()) throw new IOException("o arquivo do pacote sumiu; importe-o de novo");
        Db d = db(f);
        if (!"complete".equals(PackBuilder.get(d, "state")) || !PackBuilder.indexAnswers(d)) {
            packs.remove(id + "#1");
            if (!PackBuilder.repairIndex(d, pr -> { if (listener != null) listener.status("Reparando: " + pr.chunks + " de " + pr.groups); }, cancelled)) return false;
        }
        if (state(id).enabled) packs.add(d);
        return true;
    }
}
