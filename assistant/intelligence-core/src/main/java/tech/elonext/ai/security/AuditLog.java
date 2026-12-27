package tech.elonext.ai.security;

import tech.elonext.ai.storage.Db;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Append-only audit trail of security-relevant events (tool runs, client access, learning, deletions). Details are
 * redacted. Tamper-evident (§15): each event stores the SHA-256 of the previous event and its own, so editing or
 * removing an event in the middle is detected by {@link #verify()}. Pruning the oldest events is expected; cutting
 * the newest ones is not detectable by a chain alone (the count shown in Diagnóstico helps there).
 */
public final class AuditLog {
    private static final int KEEP = 5000;
    private final Db db;
    private final LongSupplier clock;

    public AuditLog(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    public synchronized void record(String kind, String actor, String detail) {
        final long at = clock.getAsLong();
        final String d = Redactor.redact(detail);
        db.transaction(() -> {
            Db.Row last = db.first("SELECT hash FROM audit_events ORDER BY id DESC LIMIT 1");
            String prev = last == null || last.get("hash") == null ? "" : last.str("hash");
            db.insert("INSERT INTO audit_events(at, kind, actor, detail, prev, hash) VALUES (?,?,?,?,?,?)", at, kind, actor, d, prev, hash(prev, at, kind, actor, d));
            db.update("DELETE FROM audit_events WHERE id <= (SELECT id FROM audit_events ORDER BY id DESC LIMIT 1 OFFSET " + KEEP + ")");
            return null;
        });
    }

    public List<String> recent(int n) {
        List<String> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT at, kind, actor, detail FROM audit_events ORDER BY id DESC LIMIT ?", n))
            out.add(r.num("at") + " " + r.str("kind") + " " + r.str("actor") + " " + r.str("detail"));
        return out;
    }

    /** Result of checking the chain: events checked, events from before the chain existed, and the first bad event id. */
    public static final class Verification {
        public final int checked, unchained;
        public final long brokenAt;
        Verification(int checked, int unchained, long brokenAt) { this.checked = checked; this.unchained = unchained; this.brokenAt = brokenAt; }
        public boolean intact() { return brokenAt < 0; }
        @Override public String toString() {
            return intact() ? checked + " eventos encadeados conferidos" + (unchained > 0 ? " (" + unchained + " anteriores ao encadeamento)" : "")
                            : "auditoria alterada a partir do evento " + brokenAt;
        }
    }

    public synchronized Verification verify() {
        int checked = 0, unchained = 0;
        String expectPrev = null;
        for (Db.Row r : db.query("SELECT id, at, kind, actor, detail, prev, hash FROM audit_events ORDER BY id")) {
            String h = r.str("hash");
            if (h == null) { unchained++; continue; }
            String prev = r.str("prev") == null ? "" : r.str("prev");
            if (expectPrev != null && !expectPrev.equals(prev)) return new Verification(checked, unchained, r.num("id"));
            if (!h.equals(hash(prev, r.num("at"), r.str("kind"), r.str("actor"), r.str("detail")))) return new Verification(checked, unchained, r.num("id"));
            expectPrev = h;
            checked++;
        }
        return new Verification(checked, unchained, -1);
    }

    static String hash(String prev, long at, String kind, String actor, String detail) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String part : new String[] {prev, Long.toString(at), kind, actor, detail}) {
                byte[] b = part.getBytes(StandardCharsets.UTF_8);
                md.update(new byte[] {(byte) (b.length >>> 24), (byte) (b.length >>> 16), (byte) (b.length >>> 8), (byte) b.length});
                md.update(b);
            }
            StringBuilder sb = new StringBuilder(64);
            for (byte x : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", x));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
