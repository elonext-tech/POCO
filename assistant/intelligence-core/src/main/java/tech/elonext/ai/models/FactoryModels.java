package tech.elonext.ai.models;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/**
 * Models that came inside the app. Each one is copied once to the models folder, checked against the manifest like any
 * download (size and SHA-256) and used from there; some (ModelSpec.inApp, direct) stay in the app and are read from it. One the owner removed does not come back on the next start.
 */
public final class FactoryModels {
    /** The files inside the app: "&lt;model file name&gt;" or "&lt;model folder&gt;/&lt;path&gt;". */
    public interface Source { InputStream open(String path) throws IOException; }

    /** Where a model that stays in the app is: "apk:" and the path in its assets. */
    public static final String IN_APP = "apk:modelos/";
    static final long MARGIN = 200L << 20;

    private final ModelInstaller installer;
    private final List<ModelSpec> specs = new ArrayList<>(), stay = new ArrayList<>();
    private final Source source;
    private final Set<String> done;
    private final java.util.function.Consumer<String> remember;
    private final Set<String> coming = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile long total, copied;
    private volatile String problem;

    /** names: what the app carries. done: keys already delivered (kept between starts by "remember"). */
    public FactoryModels(ModelInstaller installer, List<ModelSpec> catalog, Collection<String> names, Source source, Set<String> done, java.util.function.Consumer<String> remember) {
        this.installer = installer; this.source = source; this.done = done; this.remember = remember;
        for (ModelSpec s : catalog) if (names.contains(s.fileName())) {
            if (s.inApp || s.direct) { installer.inApp(s, IN_APP + s.fileName()); stay.add(s); } else specs.add(s);
        }
        specs.sort(Comparator.comparingLong(s -> s.sizeBytes));      // the voice is ready before the large recognizer
        for (ModelSpec s : specs) if (installer.installedPath(s.id) == null && !done.contains(key(s))) { coming.add(s.id); total += s.sizeBytes; }
    }

    static String key(ModelSpec s) { return s.id + "@" + s.version + ":" + s.sizeBytes; }

    public boolean carries(String id) { for (ModelSpec s : specs) if (s.id.equals(id)) return true; for (ModelSpec s : stay) if (s.id.equals(id)) return true; return false; }
    private boolean role(String r) { for (ModelSpec s : stay) if (s.role.equals(r)) return true; return false; }
    /** Hearing and speaking came inside: nothing has to be fetched, now or later. */
    public boolean complete() { return role("asr") && role("tts"); }
    public boolean coming(String id) { return coming.contains(id); }
    public boolean busy() { return !coming.isEmpty(); }
    public int percent() { return total == 0 ? 100 : (int) Math.min(99, copied * 100 / total); }
    /** Why something was left out, in the owner's words; null when all went well. */
    public String problem() { return problem; }

    /** Blocks until everything is in place: call it on its own thread. Returns the ids installed now. */
    public synchronized List<String> install() {
        List<String> now = new ArrayList<>();
        try {
            for (ModelSpec s : specs) {
                if (installer.installedPath(s.id) != null) { if (!done.contains(key(s))) remember.accept(key(s)); coming.remove(s.id); continue; }
                if (!coming.contains(s.id)) continue;
                File target = installer.fileFor(s), temp = new File(target.getPath() + ".fabrica");
                try {
                    if (target.getParentFile().getUsableSpace() < s.sizeBytes + MARGIN) throw new IOException("falta espaço: libere " + ((s.sizeBytes + MARGIN) >> 20) + " MB no celular e abra o aplicativo de novo");
                    delete(temp);
                    if (s.isBundle()) for (ModelSpec.FileSpec f : s.files) copy(s.fileName() + "/" + f.path, new File(temp, f.path));
                    else copy(s.fileName(), temp);
                    delete(target);
                    Files.move(temp.toPath(), target.toPath());
                    if (!installer.recover(Collections.singletonList(s)).contains(s.id)) { delete(target); throw new IOException(s.name + " não confere com o catálogo"); }
                    remember.accept(key(s));
                    now.add(s.id);
                } catch (IOException | RuntimeException e) { problem = e.getMessage(); delete(temp); }
                finally { coming.remove(s.id); }
            }
        } finally { coming.clear(); }
        return now;
    }

    private void copy(String from, File to) throws IOException {
        File parent = to.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("não consegui criar a pasta dos modelos");
        try (InputStream in = source.open(from); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[1 << 18];
            for (int n; (n = in.read(b)) > 0; copied += n) out.write(b, 0, n);
        }
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }
}
