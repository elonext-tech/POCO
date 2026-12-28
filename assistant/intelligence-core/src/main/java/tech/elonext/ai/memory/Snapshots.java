package tech.elonext.ai.memory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Local encrypted recovery copies of the memories (§14 recovery, §15 at-rest encryption). The app seals each
 * snapshot with a non-exportable Android Keystore key, so a copy is useless outside this device and app; it
 * exists to restore after database corruption or an accidental wipe, not to move data (that is the
 * passphrase export, {@code security/SealedBox}).
 *
 * <p>Writes are atomic (temporary file, then rename) and only the newest {@code keep} copies stay. Restoring
 * picks the newest copy that opens; a corrupted or tampered one (GCM tag fails) is skipped, never half-read.
 * Nothing is restored automatically: emptying the memories may be the owner's intent.
 */
public final class Snapshots {
    public interface Sealer {
        byte[] seal(byte[] plain) throws Exception;
        byte[] open(byte[] sealed) throws Exception;
    }

    private final File dir;
    private final Sealer sealer;
    private final LongSupplier clock;
    private final int keep;

    public Snapshots(File dir, Sealer sealer, LongSupplier clock, int keep) {
        this.dir = dir; this.sealer = sealer; this.clock = clock; this.keep = Math.max(1, keep);
    }

    public List<File> list() {
        File[] f = dir.listFiles((d, n) -> n.matches("snap-\\d+\\.bin"));
        List<File> out = f == null ? new ArrayList<File>() : new ArrayList<>(Arrays.asList(f));
        out.sort((a, b) -> Long.compare(stamp(b), stamp(a)));   // newest first
        return out;
    }

    static long stamp(File f) { return Long.parseLong(f.getName().replaceAll("\\D", "")); }

    /** True when the newest copy is older than the interval (or there is none). */
    public boolean due(long intervalMs) {
        List<File> l = list();
        return l.isEmpty() || clock.getAsLong() - stamp(l.get(0)) >= intervalMs;
    }

    public File take(byte[] plain) throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("sem pasta para cópias");
        long now = clock.getAsLong();
        File out = new File(dir, "snap-" + now + ".bin"), tmp = new File(dir, "snap-" + now + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(sealer.seal(plain));
            o.getFD().sync();
        }
        if (!tmp.renameTo(out)) { tmp.delete(); throw new IOException("não foi possível gravar a cópia"); }
        List<File> all = list();
        for (int i = keep; i < all.size(); i++) all.get(i).delete();
        return out;
    }

    /** Newest copy that opens, or null; the skipped (unreadable) count is reported to the caller. */
    public Restored latest() {
        int skipped = 0;
        for (File f : list()) {
            try { return new Restored(sealer.open(Files.readAllBytes(f.toPath())), stamp(f), skipped); }
            catch (Exception e) { skipped++; }
        }
        return skipped == 0 ? null : new Restored(null, 0, skipped);
    }

    public static final class Restored {
        public final byte[] data;
        public final long takenAt;
        public final int skipped;
        Restored(byte[] data, long takenAt, int skipped) { this.data = data; this.takenAt = takenAt; this.skipped = skipped; }
    }
}
