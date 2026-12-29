package tech.elonext.ai.models;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.storage.TempFiles;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The files of the models and encyclopedias that left the phone in 0.21.0. They are recognized by the exact name the app
 * gave them, from the ids of the older catalogs; anything else in the same folders is left alone, and a symbolic link is
 * removed as a link, never followed. Memories, conversations, documents, account and settings are in other places and
 * are not even looked at.
 */
public final class Retired {
    private Retired() {}

    static final List<String> MODELS = Collections.unmodifiableList(Arrays.asList(
        "qwen3.5-0.8b-q4km", "qwen3.5-2b-q4km", "qwen3.5-4b-q4km", "qwen3.5-9b-q4km", "embeddinggemma-300m-q8",
        "reranker-mminilm-l12-int8", "reranker-bge-m3-int8", "qwen3.5-0.8b-vision", "qwen3.5-2b-vision"));
    static final List<String> PACKS = Collections.unmodifiableList(Arrays.asList(
        "wikipedia-pt-20231101", "wikipedia-pt-2026-05", "wikcionario-pt", "wikilivros-pt", "wikivoyage-pt", "wikiversidade-pt",
        "wikiquote-pt", "wikisource-pt", "stackoverflow-pt", "stackexchange-portugues", "ifixit-pt", "legislacao-federal-br-2026-11"));

    private static String any(List<String> ids) {
        StringBuilder b = new StringBuilder("(?:");
        for (String id : ids) b.append(b.length() > 3 ? "|" : "").append(Pattern.quote(id));
        return b.append(')').toString();
    }

    /** A model, or the file a pack was built from: installed, half downloaded, being checked or kept for going back. */
    private static final String SOURCE = any(PACKS) + "(?:-[a-z0-9-]+)?-fonte-\\d+";
    private static final Pattern MODEL_FILE = Pattern.compile("(?:" + any(MODELS) + "|" + SOURCE + ")(?:\\.staging|\\.(?:gguf|bin|d)(?:\\.(?:part|previous|moving|fabrica))?)");
    private static final Pattern MODEL_ID = Pattern.compile(any(MODELS) + "|" + SOURCE);
    private static final Pattern PACK_FILE = Pattern.compile(any(PACKS) + "(?:(?:@[a-z0-9-]+)?-\\d+\\.db(?:-journal|-wal|-shm)?|(?:@[a-z0-9-]+)?\\.pins|\\.json(?:\\.tmp)?)");

    public static final class Freed {
        /** Bytes of the files that really left, how many entries they were, and the names that would not go. */
        public long bytes; public int entries;
        public final List<String> stayed = new ArrayList<>();
    }

    /** Runs the sweep if it was never finished; "finished" is called only when nothing was left behind. Null when there was nothing to do. */
    public static Freed once(boolean done, Collection<File> modelFolders, File packs, Db db, Runnable finished) {
        if (done) return null;
        Freed f = sweep(modelFolders, packs, db);
        if (f.stayed.isEmpty()) finished.run();
        return f;
    }

    static Freed sweep(Collection<File> modelFolders, File packs, Db db) {
        Freed out = new Freed();
        for (File d : new LinkedHashSet<>(modelFolders)) clean(d, MODEL_FILE, out);
        clean(packs, PACK_FILE, out);
        // The record of what is installed follows the files: a line stays while its file would not go.
        for (Db.Row r : db.query("SELECT id FROM model_registry")) {
            String id = r.str("id");
            if (!MODEL_ID.matcher(id).matches()) continue;
            boolean here = false;
            for (String name : out.stayed) here |= name.startsWith(id + ".");
            if (!here) db.exec("DELETE FROM model_registry WHERE id = ?", id);
        }
        return out;
    }

    private static void clean(File folder, Pattern ours, Freed out) {
        if (folder == null || Files.isSymbolicLink(folder.toPath())) return;   // a folder of the app is never a link
        String[] names = folder.list();
        if (names != null) for (String n : names) if (ours.matcher(n).matches()) {
            long[] gone = {0};
            try { TempFiles.erase(folder.toPath().resolve(n), gone); out.entries++; }
            catch (IOException | RuntimeException e) { out.stayed.add(n); }
            out.bytes += gone[0];
        }
    }
}
