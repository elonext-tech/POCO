package tech.elonext.ai.storage;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Opens the database without ever losing it (module 79). A file SQLite cannot read is moved aside whole, with its
 * journal, under a name with the date, and a new one takes its place; the caller then restores the newest copy that
 * opens. Nothing is deleted. A file that opens but fails the check is only set aside when the owner asks
 * ({@link #request}), at the next start, before anything uses it.
 */
public final class DbRescue {
    private static final String[] PARTS = {"", "-wal", "-shm", "-journal"};
    public static final String MARK = ".danificado-";

    public static final class Opened<D extends Db> {
        public final D db;
        /** Where the damaged file went, or null when the database was fine. */
        public final File kept;
        public final String why;
        Opened(D db, File kept, String why) { this.db = db; this.kept = kept; this.why = why; }
        public boolean rescued() { return kept != null; }
    }

    private DbRescue() {}

    /**
     * @param open opens the file and must not delete it on damage
     * @param close releases a database that opened but cannot be used
     */
    public static <D extends Db> Opened<D> open(File file, Function<File, D> open, java.util.function.Consumer<D> close, LongSupplier clock) throws IOException {
        File ask = asked(file);
        if (ask.isFile()) {
            File kept = setAside(file, clock.getAsLong());
            Files.deleteIfExists(ask.toPath());   // the request, not the data
            if (kept != null) return new Opened<>(open.apply(file), kept, "pedido do dono");
        }
        String why = header(file);
        if (why == null) {
            D db = null;
            try {
                db = open.apply(file);
                db.query("SELECT COUNT(*) FROM sqlite_master");   // reads the first pages: an unreadable file fails here, not later
                Schema.migrate(db);
                return new Opened<>(db, null, null);
            } catch (RuntimeException e) {
                if (db != null) try { close.accept(db); } catch (RuntimeException ignored) { }
                if (!damaged(e)) throw e;   // no space, locked, newer version: not a reason to set the data aside
                why = "ilegível";
            }
        }
        File kept = setAside(file, clock.getAsLong());
        return new Opened<>(open.apply(file), kept, why);
    }

    /** Null when the file is absent, empty or starts as an SQLite database must. */
    static String header(File f) throws IOException {
        if (!f.isFile() || f.length() == 0) return null;
        byte[] want = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII), got = new byte[16];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(got); }
        catch (EOFException e) { return "arquivo cortado"; }
        return Arrays.equals(want, got) ? null : "não é um banco de dados";
    }

    /** Only what SQLite says about the file itself. */
    static boolean damaged(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getClass().getSimpleName() + " " + t.getMessage();
            if (m.contains("DatabaseCorrupt") || m.contains("malformed") || m.contains("not a database") || m.contains("SQLITE_CORRUPT") || m.contains("SQLITE_NOTADB")) return true;
        }
        return false;
    }

    private static File setAside(File file, long now) throws IOException {
        if (!file.exists()) return null;
        File to = new File(file.getPath() + MARK + now);
        for (int n = 1; to.exists(); n++) to = new File(file.getPath() + MARK + now + "-" + n);
        for (String p : PARTS) {
            File f = new File(file.getPath() + p);
            if (f.exists()) Files.move(f.toPath(), new File(to.getPath() + p).toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
        return to;
    }

    private static File asked(File file) { return new File(file.getPath() + ".recuperar"); }

    /** The owner asked: the present file is set aside at the next start and the newest copy restored. */
    public static void request(File file) throws IOException { Files.write(asked(file).toPath(), new byte[0]); }

    /** Damaged files kept, newest first; only the owner removes them. */
    public static List<File> kept(File file) {
        File[] all = file.getAbsoluteFile().getParentFile().listFiles((d, n) -> n.startsWith(file.getName() + MARK) && n.matches(".*" + MARK.replace(".", "\\.") + "[0-9-]+"));
        List<File> out = all == null ? new ArrayList<File>() : new ArrayList<>(Arrays.asList(all));
        out.sort((a, b) -> b.getName().compareTo(a.getName()));
        return out;
    }
}
