package tech.elonext.ai.models;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Model manager core (MASTER §10): resumable HTTPS download (Range), SHA-256 verification before
 * activation, atomic install (download to .part, verify, rename), rollback to the previous file,
 * local import with the same verification, and removal. A working model is never replaced by an
 * incomplete or unverified file. State lives in model_registry.
 */
public class ModelInstaller {
    public enum State { AVAILABLE, DOWNLOADING, PAUSED, VERIFYING, INSTALLED, FAILED }
    /** Result of {@link #repair}: intact, the previous verified copy restored, or a new installation needed. */
    public enum Repair { INTACT, RESTORED_PREVIOUS, NEEDS_REINSTALL }
    /** Recorded after a bundle rollback: the files are an older version than the manifest's. */
    private static final String BUNDLE_ROLLED_BACK = "bundle:rolledback";

    public interface Progress { void update(String id, long done, long total); }

    private final Db db;
    private volatile File dir;   // changes only through moveTo (T46)
    private final LongSupplier clock;
    private final Map<String, AtomicBoolean> stops = new HashMap<>();
    private final Map<String, String> inApp = new java.util.concurrent.ConcurrentHashMap<>();   // id -> where it is inside the app

    /** A model read straight from the app's own file: always there, never copied, moved or removed. Android's signature check covers it. */
    public void inApp(ModelSpec s, String path) { inApp.put(s.id, path); }
    public boolean comesInApp(String id) { return inApp.containsKey(id); }

    /** Brings a pack of the central, going on from where it stopped; false when {@code progress} asked to stop. */
    public interface PackSource {
        interface Progress { boolean at(long received, long total); }
        boolean fetch(ModelSpec.Pack p, File target, Progress progress) throws IOException;
    }
    private volatile PackSource packs;
    public ModelInstaller packs(PackSource p) { packs = p; return this; }

    public ModelInstaller(Db db, File dir, LongSupplier clock) {
        this.db = db; this.dir = dir; this.clock = clock;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("sem diretório de modelos");
    }

    public File fileFor(ModelSpec s) { return new File(dir, s.fileName()); }

    /** The folder the models live in now. */
    public File dir() { return dir; }

    // ------------------------------------------------------------------ storage and recovery (T46)

    /** Outcome of {@link #moveTo}: what moved, how many bytes, and what was left behind on purpose. */
    public static final class Move {
        public final List<String> moved; public final long bytes; public final int previousDropped;
        Move(List<String> moved, long bytes, int previousDropped) { this.moved = moved; this.bytes = bytes; this.previousDropped = previousDropped; }
    }

    /**
     * Moves every installed model to another folder chosen by the owner. Each file is copied to a ".moving" name and
     * compared byte for byte (SHA-256 of the copy against the original) before anything changes; if any copy fails or
     * the space is short, the copies are deleted and the models stay where they were. Only after every copy checks out
     * are the records switched, the old files removed and new downloads sent to the new folder. Previous versions kept
     * for rollback and unfinished downloads are not carried (they are deleted with the old files), and the report says so.
     */
    public synchronized Move moveTo(File to, List<ModelSpec> catalog) throws IOException {
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("não consegui criar a pasta " + to);
        if (to.getCanonicalFile().equals(dir.getCanonicalFile())) return new Move(Collections.<String>emptyList(), 0, 0);
        List<ModelSpec> installed = new ArrayList<>();
        long need = 0;
        for (ModelSpec s : catalog) {
            String p = comesInApp(s.id) ? null : installedPath(s.id);
            if (p == null) continue;
            installed.add(s);
            need += treeBytes(new File(p));
        }
        long margin = 64L << 20;
        if (to.getUsableSpace() < need + margin)
            throw new IOException("espaço insuficiente na pasta nova: precisa de " + (need >> 20) + " MB e tem " + (to.getUsableSpace() >> 20) + " MB");
        List<File> copies = new ArrayList<>();
        try {
            for (ModelSpec s : installed) {
                File src = new File(installedPath(s.id)), tmp = new File(to, s.fileName() + ".moving");
                deleteTree(tmp);
                copies.add(tmp);
                copyVerified(src, tmp);
            }
        } catch (IOException | RuntimeException e) {
            for (File c : copies) deleteTree(c);
            throw new IOException("nada foi movido: " + e.getMessage(), e);
        }
        // Every copy checks out: switch the records, then remove the old files.
        List<String> moved = new ArrayList<>();
        int dropped = 0;
        File old = dir;
        for (int i = 0; i < installed.size(); i++) {
            ModelSpec s = installed.get(i);
            File target = new File(to, s.fileName());
            deleteTree(target);
            Files.move(copies.get(i).toPath(), target.toPath());
            db.exec("UPDATE model_registry SET path = ?, previous = NULL WHERE id = ?", target.getAbsolutePath(), s.id);
            moved.add(s.id);
        }
        dir = to;
        for (ModelSpec s : installed) {
            deleteTree(new File(old, s.fileName()));
            File prev = new File(old, s.fileName() + ".previous");
            if (prev.exists()) { dropped++; deleteTree(prev); }
            Files.deleteIfExists(new File(old, s.fileName() + ".part").toPath());
            deleteTree(new File(old, s.id + ".staging"));
        }
        return new Move(moved, need, dropped);
    }

    private static void copyVerified(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.mkdirs() && !dst.isDirectory()) throw new IOException("não consegui criar " + dst);
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyVerified(k, new File(dst, k.getName()));
            return;
        }
        Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (dst.length() != src.length() || !sha256(dst).equals(sha256(src))) throw new IOException("a cópia de " + src.getName() + " não confere com o original");
    }

    /**
     * Recovery (T46): a model already in this folder but not on record (the app's data was cleared, the owner copied the
     * file by USB, an install was cut after the rename) is taken back only if it matches the manifest exactly: size and
     * SHA-256 of the file, or of every file of a multi-file model. Returns the ids adopted.
     */
    public synchronized List<String> recover(List<ModelSpec> catalog) throws IOException {
        List<String> found = new ArrayList<>();
        for (ModelSpec s : catalog) {
            if (installedPath(s.id) != null) continue;
            File target = fileFor(s);
            if (!target.exists() || !matchesManifest(target, s)) continue;
            setState(s, State.INSTALLED, target.getAbsolutePath(), s.isBundle() ? bundleDigest(s) : s.sha256);
            found.add(s.id);
        }
        File[] leftovers = dir.listFiles((d, n) -> n.endsWith(".moving"));   // a move cut by the end of the process
        if (leftovers != null) for (File f : leftovers) deleteTree(f);
        return found;
    }

    private static boolean matchesManifest(File target, ModelSpec s) throws IOException {
        if (!s.isBundle()) return target.isFile() && target.length() == s.sizeBytes && sha256(target).equals(s.sha256);
        for (ModelSpec.FileSpec f : s.files) {
            File x = new File(target, f.path);
            if (!x.isFile() || x.length() != f.sizeBytes || !sha256(x).equals(f.sha256)) return false;
        }
        return true;
    }
    File partFor(ModelSpec s) { return new File(dir, s.fileName() + ".part"); }
    File previousFor(ModelSpec s) { return new File(dir, s.fileName() + ".previous"); }

    public State state(String id) {
        if (comesInApp(id)) return State.INSTALLED;
        Db.Row r = db.first("SELECT state FROM model_registry WHERE id = ?", id);
        return r == null ? State.AVAILABLE : State.valueOf(r.str("state"));
    }

    public String installedPath(String id) {
        if (comesInApp(id)) return inApp.get(id);
        Db.Row r = db.first("SELECT path, state FROM model_registry WHERE id = ?", id);
        if (r == null || !"INSTALLED".equals(r.str("state"))) return null;
        String p = r.str("path");
        return p != null && new File(p).exists() ? p : null;
    }

    private void setState(ModelSpec s, State st, String path, String sha) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("id", s.id); manifest.put("name", s.name); manifest.put("role", s.role); manifest.put("sizeBytes", s.sizeBytes);
        manifest.put("ramMb", s.ramMb); manifest.put("license", s.license); manifest.put("source", s.source); manifest.put("quantization", s.quantization);
        // Two steps in place of "ON CONFLICT ... DO UPDATE", which the SQLite of Android 10 and older does not have.
        String text = Json.write(manifest); Long at = st == State.INSTALLED ? clock.getAsLong() : null;
        db.exec("INSERT OR IGNORE INTO model_registry(id, manifest, state) VALUES (?,?,?)", s.id, text, st.name());
        db.exec("UPDATE model_registry SET manifest = ?, state = ?, path = COALESCE(?, path), sha256 = COALESCE(?, sha256), installed = COALESCE(?, installed) WHERE id = ?",
            text, st.name(), path, sha, at, s.id);
    }

    /** Where to download from. The manifest only admits HTTPS; tests override this to serve from loopback. */
    protected URL source(ModelSpec s) throws IOException { return new URL(s.url); }

    /** Source of one file of a multi-file model (tests override it). */
    protected URL source(ModelSpec s, ModelSpec.FileSpec f) throws IOException { return new URL(f.url); }

    /** After a process death mid-download: the .part file stays and the download is resumable. */
    public void markPaused(ModelSpec s) { setState(s, State.PAUSED, null, null); }

    public void pause(String id) { synchronized (stops) { AtomicBoolean b = stops.get(id); if (b != null) b.set(true); } }

    /** Downloads (resuming a .part if present), verifies and installs. Blocks; run it off the UI thread. */
    public File download(ModelSpec s, Progress progress) throws IOException {
        long free = dir.getUsableSpace();
        File part = partFor(s);
        long have = part.isFile() ? part.length() : 0;
        long need = s.pack == null ? s.sizeBytes - have : s.pack.sizeBytes + s.sizeBytes - packBytes(s);     // the pack and what comes out of it, until it is deleted
        if (free < need + 256L * 1024 * 1024) throw new IOException("falta espaço: precisa de " + ((need + (256L << 20)) >> 20) + " MB livres e há " + (free >> 20) + " MB");
        AtomicBoolean stop = new AtomicBoolean(false);
        synchronized (stops) { stops.put(s.id, stop); }
        setState(s, State.DOWNLOADING, null, null);
        try {
            if (s.pack != null) return downloadPack(s, progress, stop);
            if (s.isBundle()) return downloadBundle(s, progress, stop);
            have = fetch(s, source(s), part, s.sizeBytes, stop, progress, 0, s.sizeBytes);
            if (progress != null) progress.update(s.id, have, s.sizeBytes);
            return installVerified(s, part);
        } catch (InterruptedIOException e) {
            keepInstalledVersion(s); // an update paused: the verified older version stays usable; the .part stays for resuming
            throw e;
        } catch (IOException e) {
            failed(s);
            throw e;
        } finally {
            synchronized (stops) { stops.remove(s.id); }
        }
    }

    /** Range-resumed HTTPS transfer of one file into part (appending to what is there). Returns its length. */
    private long fetch(ModelSpec s, URL url, File part, long size, AtomicBoolean stop, Progress progress, long base, long total) throws IOException {
        long have = part.isFile() ? part.length() : 0;
        if (have > size) { Files.delete(part.toPath()); have = 0; }
        int redirects = 0;
        while (true) {
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20_000);
            c.setReadTimeout(60_000);
            c.setRequestProperty("User-Agent", "elonext-ai-model-manager");
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            if (code / 100 == 3) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || ++redirects > 8) throw new IOException("redirecionamento inválido");
                url = new URL(url, loc);
                if (!"https".equals(url.getProtocol())) throw new IOException("redirecionamento para conexão insegura recusado");
                continue;
            }
            if (code == 416 && have == size) { c.disconnect(); return have; }  // already complete
            boolean append = code == 206;
            if (!append && code != 200) throw new IOException("HTTP " + code);
            if (!append) have = 0;
            try (InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 16);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(part, append), 1 << 16)) {
                byte[] buf = new byte[1 << 16];
                int n;
                long lastReport = 0;
                while ((n = in.read(buf)) > 0) {
                    if (stop.get()) { setState(s, State.PAUSED, null, null); throw new InterruptedIOException("pausado"); }
                    out.write(buf, 0, n);
                    have += n;
                    if (have > size) throw new IOException("arquivo maior que o declarado no manifesto");
                    if (progress != null && have - lastReport > (4 << 20)) { progress.update(s.id, base + have, total); lastReport = have; }
                }
            } finally { c.disconnect(); }
            return have;
        }
    }

    File stagingFor(ModelSpec s) { return new File(dir, s.id + ".staging"); }

    /**
     * Multi-file model: every file is downloaded (resumable per file) and verified into a staging
     * directory; only when all of them match the manifest does the directory replace the installed one
     * (which is kept as .previous for rollback). A partially downloaded bundle is never activated.
     */
    private File downloadBundle(ModelSpec s, Progress progress, AtomicBoolean stop) throws IOException {
        File staging = stagingFor(s);
        if (!staging.isDirectory() && !staging.mkdirs()) throw new IOException("sem diretório temporário");
        long base = 0;
        for (ModelSpec.FileSpec f : s.files) {
            File target = new File(staging, f.path);
            File parent = target.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("sem diretório para " + f.path);
            if (!(target.isFile() && target.length() == f.sizeBytes && sha256(target).equals(f.sha256))) {
                File part = new File(target.getPath() + ".part");
                long got = fetch(s, source(s, f), part, f.sizeBytes, stop, progress, base, s.sizeBytes);
                if (got != f.sizeBytes) throw new IOException(f.path + ": tamanho incorreto " + got + " ≠ " + f.sizeBytes);
                setState(s, State.VERIFYING, null, null);
                if (!sha256(part).equals(f.sha256)) { Files.deleteIfExists(part.toPath()); throw new IOException("um arquivo chegou com defeito e foi descartado; tente de novo"); }
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                setState(s, State.DOWNLOADING, null, null);
            }
            base += f.sizeBytes;
            if (progress != null) progress.update(s.id, base, s.sizeBytes);
        }
        return activate(s, staging);
    }

    /** The verified folder takes the place of the installed one, kept for going back. */
    private File activate(ModelSpec s, File staging) throws IOException {
        File target = fileFor(s), previous = previousFor(s);
        deleteTree(previous);
        if (target.exists()) Files.move(target.toPath(), previous.toPath());
        Files.move(staging.toPath(), target.toPath());
        db.exec("UPDATE model_registry SET previous = ? WHERE id = ?", previous.exists() ? previous.getAbsolutePath() : null, s.id);
        setState(s, State.INSTALLED, target.getAbsolutePath(), bundleDigest(s));
        return target;
    }

    private static final String PACK = ".pacote";
    private File packFor(ModelSpec s) { return new File(dir, s.id + PACK); }
    /** The pack and its unfinished part, whose name also carries the digest. */
    private File[] packFiles(ModelSpec s) { File[] l = dir.listFiles((d, n) -> n.equals(s.id + PACK) || n.startsWith(s.id + PACK + ".")); return l == null ? new File[0] : l; }
    private long packBytes(ModelSpec s) { long n = 0; for (File f : packFiles(s)) n += f.length(); return n; }

    /** One file of the central with every file of the model inside: the pack is checked, then each file, and only then it is used. */
    private File downloadPack(ModelSpec s, Progress progress, AtomicBoolean stop) throws IOException {
        PackSource from = packs;
        if (from == null) throw new IOException("conecte o aplicativo à NEXUS para baixar este pacote");
        File zip = packFor(s), staging = stagingFor(s);
        for (File f : packFiles(s)) if (!f.getName().contains(s.pack.sha256.substring(0, 16)) && !f.equals(zip)) Files.deleteIfExists(f.toPath());    // of an older version of the pack
        if (!(zip.length() == s.pack.sizeBytes && sha256(zip).equals(s.pack.sha256))) {
            long[] told = {-(4L << 20)};
            boolean whole = from.fetch(s.pack, zip, (n, total) -> {
                if (progress != null && n - told[0] >= 1 << 20) { told[0] = n; progress.update(s.id, n, s.pack.sizeBytes); }
                return !stop.get();
            });
            if (!whole) { setState(s, State.PAUSED, null, null); throw new InterruptedIOException("pausado"); }
        }
        if (progress != null) progress.update(s.id, s.pack.sizeBytes, s.pack.sizeBytes);
        setState(s, State.VERIFYING, null, null);
        deleteTree(staging);
        try { unpack(s, zip, staging); } catch (IOException e) { deleteTree(staging); if (dir.getUsableSpace() > 64L << 20) Files.deleteIfExists(zip.toPath()); throw e; }
        File done = activate(s, staging);
        Files.deleteIfExists(zip.toPath());
        return done;
    }

    /** Only the files of the catalog, each with its size and digest. */
    private static void unpack(ModelSpec s, File zip, File to) throws IOException {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(zip)) {
            if (z.size() != s.files.size()) throw new IOException("o pacote não tem os arquivos esperados");
            for (ModelSpec.FileSpec f : s.files) {
                java.util.zip.ZipEntry e = z.getEntry(f.path);
                if (e == null) throw new IOException("falta " + f.path + " no pacote");
                File out = new File(to, f.path), parent = out.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("sem diretório para " + f.path);
                long n = 0;
                try (InputStream in = z.getInputStream(e); OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                    byte[] b = new byte[1 << 16];
                    for (int k; (k = in.read(b)) > 0; ) { if ((n += k) > f.sizeBytes) throw new IOException(f.path + ": maior que o declarado"); o.write(b, 0, k); }
                }
                if (n != f.sizeBytes || !sha256(out).equals(f.sha256)) throw new IOException("um arquivo do pacote chegou com defeito e foi descartado; tente de novo");
            }
        }
    }

    static void deleteTree(File f) throws IOException {
        if (!f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        Files.deleteIfExists(f.toPath());
    }

    /** Imports a user-provided file: copied to .part, then the same verification as a download. */
    public File importLocal(ModelSpec s, InputStream source) throws IOException {
        if (s.isBundle()) throw new IOException("modelo de vários arquivos: importe pelo download verificado");
        File part = partFor(s);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
            byte[] buf = new byte[1 << 16];
            long total = 0;
            int n;
            while ((n = source.read(buf)) > 0) {
                total += n;
                if (total > s.sizeBytes) throw new IOException("arquivo maior que o declarado no manifesto");
                out.write(buf, 0, n);
            }
        }
        return installVerified(s, part);
    }

    private File installVerified(ModelSpec s, File part) throws IOException {
        setState(s, State.VERIFYING, null, null);
        if (part.length() != s.sizeBytes) {
            failed(s);
            throw new IOException("tamanho incorreto: " + part.length() + " ≠ " + s.sizeBytes);
        }
        String sha = sha256(part);
        if (!sha.equals(s.sha256)) {
            Files.deleteIfExists(part.toPath());
            failed(s);
            throw new IOException("o arquivo chegou com defeito e foi descartado; tente de novo");
        }
        File target = fileFor(s), previous = previousFor(s);
        if (target.isFile()) Files.move(target.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        db.exec("UPDATE model_registry SET previous = ? WHERE id = ?", previous.isFile() ? previous.getAbsolutePath() : null, s.id);
        setState(s, State.INSTALLED, target.getAbsolutePath(), sha);
        return target;
    }

    /** Restores the previous verified file of this model, if one was kept. */
    public boolean rollback(ModelSpec s) throws IOException {
        File previous = previousFor(s), target = fileFor(s);
        if (s.isBundle()) {
            if (!previous.isDirectory()) return false;
            deleteTree(target);
            Files.move(previous.toPath(), target.toPath());
            setState(s, State.INSTALLED, target.getAbsolutePath(), BUNDLE_ROLLED_BACK);
            return true;
        }
        if (!previous.isFile()) return false;
        Files.move(previous.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        setState(s, State.INSTALLED, target.getAbsolutePath(), sha256(target));
        return true;
    }

    public void remove(ModelSpec s) throws IOException {
        if (comesInApp(s.id)) throw new IOException("faz parte do aplicativo");
        deleteTree(fileFor(s));
        Files.deleteIfExists(partFor(s).toPath());
        deleteTree(previousFor(s));
        deleteTree(stagingFor(s));
        for (File f : packFiles(s)) Files.deleteIfExists(f.toPath());
        db.exec("DELETE FROM model_registry WHERE id = ?", s.id);
    }

    /**
     * Checks an installed model against the manifest again: size and SHA-256 of the file, or of every file
     * of a multi-file model. Returns the problems found (empty when intact).
     */
    public List<String> verifyInstalled(ModelSpec s) throws IOException {
        List<String> problems = new ArrayList<>();
        if (comesInApp(s.id)) return problems;
        String path = installedPath(s.id);
        if (path == null) { problems.add("não instalado"); return problems; }
        File target = new File(path);
        boolean older = updateAvailable(s);
        if (!s.isBundle()) {
            // An older installed version is checked against the digest recorded when it was verified.
            String expected = older ? recordedSha(s.id) : s.sha256;
            if (!target.isFile()) problems.add("arquivo ausente");
            else if (!older && target.length() != s.sizeBytes) problems.add("tamanho " + target.length() + " ≠ " + s.sizeBytes);
            else if (!sha256(target).equals(expected)) problems.add("SHA-256 não confere");
            return problems;
        }
        for (ModelSpec.FileSpec f : s.files) {
            File x = new File(target, f.path);
            if (!x.isFile()) problems.add(f.path + ": ausente");
            else if (older) { if (x.length() == 0) problems.add(f.path + ": vazio"); }
            else if (x.length() != f.sizeBytes) problems.add(f.path + ": tamanho " + x.length() + " ≠ " + f.sizeBytes);
            else if (!sha256(x).equals(f.sha256)) problems.add(f.path + ": SHA-256 não confere");
        }
        // Every file matches the manifest: record its digest (also upgrades records from before the digest existed).
        if (problems.isEmpty() && !older) db.exec("UPDATE model_registry SET sha256 = ? WHERE id = ?", bundleDigest(s), s.id);
        return problems;
    }

    /**
     * A failed update must not take away the version that works: the installed file is only replaced by the
     * atomic move after verification, so while it and its recorded digest exist the model stays INSTALLED.
     */
    private void failed(ModelSpec s) {
        if (!keepInstalledVersion(s)) setState(s, State.FAILED, null, null);
    }

    private boolean keepInstalledVersion(ModelSpec s) {
        File target = fileFor(s);
        if (!target.exists() || recordedSha(s.id) == null) return false;
        setState(s, State.INSTALLED, target.getAbsolutePath(), null);
        return true;
    }

    /** Digest of a bundle's file list (path and SHA-256 of each file), recorded at installation. */
    static String bundleDigest(ModelSpec s) {
        StringBuilder b = new StringBuilder();
        for (ModelSpec.FileSpec f : s.files) b.append(f.path).append(':').append(f.sha256).append('\n');
        try {
            StringBuilder h = new StringBuilder("bundle:");
            for (byte x : java.security.MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))) h.append(String.format("%02x", x));
            return h.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String recordedSha(String id) {
        Db.Row r = db.first("SELECT sha256 FROM model_registry WHERE id = ?", id);
        return r == null ? null : r.str("sha256");
    }

    /**
     * True when an installed model differs from the manifest (a new version was published, or the owner
     * rolled back). Records from before bundle digests existed ("bundle:N") are not reported, to avoid a
     * false update; verifying the model records the digest.
     */
    public boolean updateAvailable(ModelSpec s) {
        if (state(s.id) != State.INSTALLED) return false;
        String rec = recordedSha(s.id);
        if (rec == null) return false;
        if (s.isBundle()) return !rec.matches("bundle:\\d+") && !rec.equals(bundleDigest(s));
        return !rec.equals(s.sha256);
    }

    /**
     * Cheap check before loading (no hashing): the installed files exist with the expected sizes. A failure
     * should lead to {@link #repair}, which hashes.
     */
    public boolean quickCheck(ModelSpec s) {
        if (comesInApp(s.id)) return true;
        String path = installedPath(s.id);
        if (path == null) return false;
        File target = new File(path);
        boolean older = updateAvailable(s);
        if (!s.isBundle()) return target.isFile() && (older ? target.length() > 0 : target.length() == s.sizeBytes);
        for (ModelSpec.FileSpec f : s.files) {
            File x = new File(target, f.path);
            if (!x.isFile() || (older ? x.length() == 0 : x.length() != f.sizeBytes)) return false;
        }
        return true;
    }

    /**
     * Automatic recovery of a damaged model: verifies it; if damaged, restores the previous copy (verified
     * when it was installed) or, without one, marks it FAILED so no engine is offered a corrupt file.
     */
    public Repair repair(ModelSpec s) throws IOException {
        if (verifyInstalled(s).isEmpty()) return Repair.INTACT;
        if (rollback(s)) return Repair.RESTORED_PREVIOUS;
        setState(s, State.FAILED, null, null);
        db.exec("UPDATE model_registry SET sha256 = NULL WHERE id = ?", s.id); // damaged: never treated as an installed version again
        return Repair.NEEDS_REINSTALL;
    }

    public void recordBenchmark(String id, String json) { db.exec("UPDATE model_registry SET benchmark = ? WHERE id = ?", json, id); }

    public long partialBytes(ModelSpec s) {
        if (s.pack != null) return packBytes(s);
        if (s.isBundle()) return treeBytes(stagingFor(s));
        File p = partFor(s); return p.isFile() ? p.length() : 0;
    }

    static long treeBytes(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) n += treeBytes(k);
        return n;
    }

    /** Bytes used by installed models, previous versions and partial downloads: the global storage budget. */
    public long usedBytes() { return treeBytes(dir); }

    /**
     * Installed models the phone can do without: those whose job is done by one that came in the app (hearing and voice),
     * and the large ones for free conversation and long documents. Only a list: removing them is the owner's decision.
     */
    public List<ModelSpec> spare(List<ModelSpec> catalog) {
        Set<String> covered = new HashSet<>();
        for (ModelSpec s : catalog) if (comesInApp(s.id)) covered.add(s.role);
        if (covered.contains("tts")) covered.add("phonemes");
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : catalog)
            if (!comesInApp(s.id) && installedPath(s.id) != null && (covered.contains(s.role) || Edition.heavy(s))) out.add(s);
        return out;
    }

    private static final String[] LEFT = {".previous", ".moving", ".fabrica", ".part", ".staging", PACK};
    private static boolean left(String name) { for (String end : LEFT) if (name.endsWith(end)) return true; return false; }

    /** Unfinished downloads, old copies kept for going back and copies of what now comes in the app: bytes they take; with delete, they are erased. Nothing is touched while a download runs. */
    public synchronized long leftovers(boolean delete) {
        synchronized (stops) { if (!stops.isEmpty()) return 0; }
        long bytes = 0;
        File[] all = dir.listFiles();
        Set<String> twice = new HashSet<>();
        for (String p : inApp.values()) twice.add(p.substring(p.lastIndexOf('/') + 1));
        if (all != null) for (File f : all) if (twice.contains(f.getName()) || left(f.getName())) {
            long size = treeBytes(f);
            if (delete) try { deleteTree(f); } catch (IOException e) { continue; }   // counted only what really left
            bytes += size;
        }
        return bytes;
    }

    public static String sha256(File f) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder b = new StringBuilder();
            for (byte x : md.digest()) b.append(String.format("%02x", x));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }
}
