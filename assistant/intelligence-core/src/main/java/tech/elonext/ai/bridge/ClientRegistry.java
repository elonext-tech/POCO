package tech.elonext.ai.bridge;

import tech.elonext.ai.core.Request;
import tech.elonext.ai.security.AuditLog;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Neural Bridge clients (MASTER §29–30). A client is identified by its package name AND the SHA-256 of
 * its signing certificate, both read by the service from the Binder caller's uid (never from what the
 * client claims). A new client starts PENDING with no capability; only the owner, in ELONEXT's own
 * interface, approves it and chooses the capabilities. Revocation is immediate. Every decision is audited.
 */
public final class ClientRegistry {
    public enum State { PENDING, APPROVED, DENIED, REVOKED }

    public static final class Client {
        public final String pkg, cert; public final State state; public final Set<String> granted, requested; public final long created, lastSeen;
        Client(Db.Row r) {
            pkg = r.str("package"); cert = r.str("cert_sha256"); state = State.valueOf(r.str("state"));
            Map<String, Object> c = Json.object(r.str("capabilities"));
            granted = new LinkedHashSet<>(Json.strings(c, "granted")); requested = new LinkedHashSet<>(Json.strings(c, "requested"));
            created = r.num("created"); lastSeen = r.num("last_seen");
        }
        @Override public String toString() { return pkg + " [" + cert.substring(0, 12) + "…] " + state + " " + granted; }
    }

    private final Db db;
    private final LongSupplier clock;
    private final AuditLog audit;
    private final Map<String, long[]> buckets = new HashMap<>();
    private final int perMinute;

    public ClientRegistry(Db db, LongSupplier clock, AuditLog audit, int requestsPerMinute) {
        this.db = db; this.clock = clock; this.audit = audit; this.perMinute = requestsPerMinute;
        migrateDocumentsRead();
    }

    /**
     * 0.6.0 split "documents.read" (the owner's own documents) from "knowledge.read" (encyclopedic packs). A client
     * the owner approved earlier with "knowledge.read" could read the library, so it keeps that once; every record
     * is then marked (rev 3) and later approvals are explicit. Nothing is widened: no other grant is added.
     */
    private void migrateDocumentsRead() {
        try {
            for (Db.Row r : db.query("SELECT package, cert_sha256, capabilities FROM client_registry")) {
                String json = r.str("capabilities");
                if (json != null && json.contains("\"rev\"")) continue;
                Client c = get(r.str("package"), r.str("cert_sha256"));
                if (c == null) continue;
                Set<String> g = new LinkedHashSet<>(c.granted);
                boolean kept = g.contains(Request.KNOWLEDGE_READ) && g.add(Request.DOCUMENTS_READ);
                db.exec("UPDATE client_registry SET capabilities = ? WHERE package = ? AND cert_sha256 = ?", caps(g, c.requested), c.pkg, c.cert);
                if (kept) audit.record("bridge.migrate", c.pkg, "documents.read mantido de knowledge.read (0.6.0)");
            }
        } catch (RuntimeException e) {
            audit.record("bridge.migrate", "app", "migração de capacidades falhou: " + e.getMessage());
        }
    }

    /**
     * False for the JARVIS package signed by anyone but the JARVIS key: such an app is an impostor or a build with the
     * lost key. Recognition grants nothing; the official JARVIS still starts PENDING and waits for the owner.
     */
    public static boolean recognized(String pkg, String cert) {
        return !IntegrationConfig.JARVIS_PACKAGE.equals(pkg) || IntegrationConfig.JARVIS_CERT.equals(cert);
    }

    private static void check(String pkg, String cert) {
        if (pkg == null || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+") || pkg.length() > 200) throw new IllegalArgumentException("pacote inválido");
        if (cert == null || !cert.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("certificado inválido");
    }

    public synchronized Client get(String pkg, String cert) {
        Db.Row r = db.first("SELECT * FROM client_registry WHERE package = ? AND cert_sha256 = ?", pkg, cert);
        return r == null ? null : new Client(r);
    }

    /** First contact registers the client as PENDING with what it asks for; nothing is granted here. */
    public synchronized Client hello(String pkg, String cert, Collection<String> requested) {
        check(pkg, cert);
        Client c = get(pkg, cert);
        Set<String> req = new LinkedHashSet<>(requested == null ? Collections.<String>emptySet() : requested);
        req.retainAll(Request.ALL);
        if (c == null) {
            db.exec("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created, last_seen) VALUES (?,?,?,?,?,?)",
                pkg, cert, caps(Collections.<String>emptySet(), req), State.PENDING.name(), clock.getAsLong(), clock.getAsLong());
            audit.record("bridge.register", pkg, "novo cliente pendente; pede " + req);
        } else {
            req.addAll(c.requested);
            db.exec("UPDATE client_registry SET capabilities = ?, last_seen = ? WHERE package = ? AND cert_sha256 = ?", caps(c.granted, req), clock.getAsLong(), pkg, cert);
        }
        if (!recognized(pkg, cert)) {
            if (c == null || c.state != State.DENIED) audit.record("bridge.reject", pkg, "certificado diferente do oficial: " + cert.substring(0, 12) + "…");
            db.exec("UPDATE client_registry SET state = ?, capabilities = ? WHERE package = ? AND cert_sha256 = ?", State.DENIED.name(), caps(Collections.<String>emptySet(), req), pkg, cert);
        }
        return get(pkg, cert);
    }

    private static String caps(Set<String> granted, Set<String> requested) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("granted", new ArrayList<>(granted)); m.put("requested", new ArrayList<>(requested));
        m.put("rev", 3);
        return Json.write(m);
    }

    /** Owner decision (UI only). Never for a client that is not {@link #recognized}. */
    public synchronized boolean approve(String pkg, String cert, Collection<String> capabilities) {
        Client c = get(pkg, cert);
        if (c == null || !recognized(pkg, cert)) return false;
        Set<String> g = new LinkedHashSet<>(capabilities);
        g.retainAll(Request.ALL);
        db.exec("UPDATE client_registry SET state = ?, capabilities = ? WHERE package = ? AND cert_sha256 = ?", State.APPROVED.name(), caps(g, c.requested), pkg, cert);
        audit.record("bridge.approve", pkg, "aprovado com " + g);
        return true;
    }

    public synchronized boolean deny(String pkg, String cert) { return setState(pkg, cert, State.DENIED); }
    public synchronized boolean revoke(String pkg, String cert) { return setState(pkg, cert, State.REVOKED); }

    private boolean setState(String pkg, String cert, State s) {
        Client c = get(pkg, cert);
        if (c == null) return false;
        db.exec("UPDATE client_registry SET state = ?, capabilities = ? WHERE package = ? AND cert_sha256 = ?", s.name(), caps(Collections.<String>emptySet(), c.requested), pkg, cert);
        audit.record("bridge." + s.name().toLowerCase(Locale.ROOT), pkg, "sem capacidades");
        return true;
    }

    /** Capabilities usable right now; empty unless APPROVED and {@link #recognized}. */
    public synchronized Set<String> grants(String pkg, String cert) {
        Client c = get(pkg, cert);
        if (c == null || c.state != State.APPROVED || !recognized(pkg, cert)) return Collections.emptySet();
        db.exec("UPDATE client_registry SET last_seen = ? WHERE package = ? AND cert_sha256 = ?", clock.getAsLong(), pkg, cert);
        return Collections.unmodifiableSet(c.granted);
    }

    /** Fixed one-minute window per client, so a misbehaving app cannot monopolize the engine. */
    public synchronized boolean allowRequest(String pkg) {
        long now = clock.getAsLong();
        long[] b = buckets.get(pkg);
        if (b == null || now - b[0] >= 60_000) { buckets.put(pkg, new long[] {now, 1}); return true; }
        if (b[1] >= perMinute) return false;
        b[1]++;
        return true;
    }

    public synchronized List<Client> list() {
        List<Client> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT * FROM client_registry ORDER BY state = 'PENDING' DESC, last_seen DESC")) out.add(new Client(r));
        return out;
    }

    public synchronized boolean forget(String pkg, String cert) {
        boolean ok = db.update("DELETE FROM client_registry WHERE package = ? AND cert_sha256 = ?", pkg, cert) > 0;
        if (ok) audit.record("bridge.remove", pkg, "registro removido");
        return ok;
    }
}
