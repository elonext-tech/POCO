package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.storage.Db;
import java.io.*;
import java.util.*;
import java.util.function.Function;

/**
 * The knowledge that comes inside the app: short explanations of everyday and school topics, written for ELONEXT, so a
 * common question has a real answer on the first run, offline, with no download and no language model. It is an ordinary
 * pack ({@link TextPack} source, {@link PackBuilder} file), built once on the device and again when its text changes.
 */
public final class EssentialPack {
    private EssentialPack() {}

    public static final String ID = "elonext-essencial", TITLE = "Conhecimento essencial do ELONEXT", SNAPSHOT = "2026-12-22";
    /** Every text of the built-in knowledge; {@link tech.elonext.ai.learning.RealWords} reads the same list. */
    public static List<String> files() { return Collections.unmodifiableList(Arrays.asList(FILES)); }
    private static final String[] FILES = {"exatas.txt", "vida.txt", "humanas.txt", "sociedade.txt", "tecnologia.txt", "ciencias.txt", "saude.txt", "mundo.txt", "cidadania.txt", "cotidiano.txt", "saberes.txt", "brasil.txt"};

    static byte[] resource(String name) throws IOException {
        try (InputStream in = EssentialPack.class.getResourceAsStream("/tech/elonext/ai/knowledge/essencial/" + name)) {
            if (in == null) throw new IOException("recurso ausente: " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    static Map<String, String> meta(String version) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", ID); m.put("title", TITLE); m.put("source", "Textos próprios do ELONEXT, redigidos com IA, com conhecimento geral consolidado");
        m.put("license", "Texto próprio do ELONEXT"); m.put("snapshot", SNAPSHOT); m.put("language", "pt"); m.put("version", version);
        return m;
    }

    private static String version() throws IOException {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        for (String f : FILES) c.update(resource(f));
        return PackBuilder.FORMAT + "-" + Long.toHexString(c.getValue());
    }

    /** Builds the pack into dir when it is missing or its text changed, and registers it for search. */
    public static void install(File dir, Function<File, Db> opener, KnowledgePacks packs) throws IOException {
        String version = version();
        dir.mkdirs();
        String name = "essencial-" + version + ".db";
        File f = new File(dir, name);
        Db db = opener.apply(f);
        if (!isComplete(db)) build(db, dir);
        packs.add(db);
        File[] old = dir.listFiles((d, n) -> n.startsWith("essencial-") && !n.startsWith(name));
        if (old != null) for (File o : old) o.delete();   // the pack of an earlier version of the app
    }

    /** Builds the pack into an open database (tests and tools). */
    public static void build(Db db, File scratch) throws IOException {
        List<File> shards = new ArrayList<>();
        for (String r : FILES) {
            File t = new File(scratch, "essencial-" + r);
            java.nio.file.Files.write(t.toPath(), resource(r));
            shards.add(t);
        }
        try { PackBuilder.build(db, shards, meta(version()), null, () -> false); }
        finally { for (File t : shards) t.delete(); }
    }

    private static boolean isComplete(Db db) {
        try { return "complete".equals(PackBuilder.get(db, "state")); } catch (RuntimeException e) { return false; }
    }
}
