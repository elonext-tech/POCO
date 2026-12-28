package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.bridge.ClientRegistry;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.security.AuditLog;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.storage.Schema;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class BridgeRegistryTest {
    static final String CERT = "ab".repeat(32), OTHER = "cd".repeat(32);

    @Test void newClientsGetNothingUntilTheOwnerApproves() {
        Db db = JdbcDb.memory(); Schema.migrate(db);
        AtomicLong now = new AtomicLong(1_000_000);
        AuditLog audit = new AuditLog(db, now::get);
        ClientRegistry reg = new ClientRegistry(db, now::get, audit, 3);
        ClientRegistry.Client c = reg.hello("com.exemplo.it", CERT, Arrays.asList(Request.CHAT, Request.MEMORY_READ, "root.shell"));
        assertEquals(ClientRegistry.State.PENDING, c.state);
        assertEquals(new LinkedHashSet<>(Arrays.asList(Request.CHAT, Request.MEMORY_READ)), c.requested, "capacidade desconhecida descartada");
        assertTrue(reg.grants("com.exemplo.it", CERT).isEmpty());

        assertTrue(reg.approve("com.exemplo.it", CERT, Collections.singleton(Request.CHAT)));
        assertEquals(Collections.singleton(Request.CHAT), reg.grants("com.exemplo.it", CERT));
        // Same package signed by a different key is a different, unapproved client.
        assertTrue(reg.grants("com.exemplo.it", OTHER).isEmpty());
        reg.hello("com.exemplo.it", OTHER, Collections.singleton(Request.CHAT));
        assertEquals(ClientRegistry.State.PENDING, reg.get("com.exemplo.it", OTHER).state);

        assertTrue(reg.revoke("com.exemplo.it", CERT));
        assertTrue(reg.grants("com.exemplo.it", CERT).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> reg.hello("x", CERT, null));
        assertThrows(IllegalArgumentException.class, () -> reg.hello("com.a.b", "zz", null));
        assertTrue(audit.recent(10).stream().anyMatch(s -> s.contains("bridge.approve")));
    }

    @Test void jarvisIsAcceptedOnlyWithItsOfficialCertificate() {
        Db db = JdbcDb.memory(); Schema.migrate(db);
        AtomicLong now = new AtomicLong(1_000_000);
        AuditLog audit = new AuditLog(db, now::get);
        String jarvis = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE, official = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_CERT;
        String lost = "ae9345690c4238deaa85ffd15c2a94f33938b3ddb062d625f56aad87b778a94e";
        // An approval given to the lost key by an earlier version is worth nothing.
        db.exec("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created, last_seen) VALUES (?,?,?,?,?,?)",
            jarvis, lost, "{\"granted\":[\"chat\",\"memory.read\"],\"requested\":[\"chat\"],\"rev\":3}", "APPROVED", 1L, 1L);
        ClientRegistry reg = new ClientRegistry(db, now::get, audit, 30);
        assertTrue(reg.grants(jarvis, lost).isEmpty());
        for (String wrong : new String[] {lost, OTHER, tech.elonext.ai.diagnostics.InstallReport.OFFICIAL_CERT}) {
            assertEquals(ClientRegistry.State.DENIED, reg.hello(jarvis, wrong, Collections.singleton(Request.CHAT)).state, wrong);
            assertFalse(reg.approve(jarvis, wrong, Collections.singleton(Request.CHAT)), "nem o proprietário aprova por engano");
            assertTrue(reg.grants(jarvis, wrong).isEmpty());
        }
        assertTrue(audit.recent(20).stream().anyMatch(s -> s.contains("bridge.reject")));
        // The official one is recognized but still waits for the owner, capability by capability.
        assertEquals(ClientRegistry.State.PENDING, reg.hello(jarvis, official, Arrays.asList(Request.CHAT, Request.MEMORY_READ)).state);
        assertTrue(reg.grants(jarvis, official).isEmpty());
        assertTrue(reg.approve(jarvis, official, Collections.singleton(Request.CHAT)));
        assertEquals(Collections.singleton(Request.CHAT), reg.grants(jarvis, official));
        assertEquals(ClientRegistry.State.APPROVED, reg.hello(jarvis, official, Collections.singleton(Request.CHAT)).state);
    }

    @Test void documentsReadIsSeparateAndOldApprovalsKeepTheLibraryOnce() {
        Db db = JdbcDb.memory(); Schema.migrate(db);
        AtomicLong now = new AtomicLong(1_000_000);
        AuditLog audit = new AuditLog(db, now::get);
        // A record as 0.5.0 wrote it: knowledge.read approved, no "rev" marker.
        db.exec("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created, last_seen) VALUES (?,?,?,?,?,?)",
            "com.exemplo.antigo", CERT, "{\"granted\":[\"chat\",\"knowledge.read\"],\"requested\":[\"chat\",\"knowledge.read\"]}", "APPROVED", 1L, 1L);
        db.exec("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created, last_seen) VALUES (?,?,?,?,?,?)",
            "com.exemplo.chat", CERT, "{\"granted\":[\"chat\"],\"requested\":[\"chat\"]}", "APPROVED", 1L, 1L);
        ClientRegistry reg = new ClientRegistry(db, now::get, audit, 30);
        assertTrue(reg.grants("com.exemplo.antigo", CERT).contains(Request.DOCUMENTS_READ), "mantém o que já via");
        assertEquals(Collections.singleton(Request.CHAT), reg.grants("com.exemplo.chat", CERT), "nada é ampliado");
        // Once: a later explicit approval without documents.read stays without it, across restarts.
        reg.approve("com.exemplo.antigo", CERT, Arrays.asList(Request.CHAT, Request.KNOWLEDGE_READ));
        ClientRegistry again = new ClientRegistry(db, now::get, audit, 30);
        assertFalse(again.grants("com.exemplo.antigo", CERT).contains(Request.DOCUMENTS_READ));
    }

    @Test void libraryNeedsDocumentsReadButPacksDoNot() throws Exception {
        tech.elonext.ai.core.Intelligence ai = new tech.elonext.ai.core.Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(new FakeLlm());
        ai.knowledge.importDocument("contrato.txt", "O aluguel do apartamento da rua Aurora custa 2350 reais por mês.".getBytes(java.nio.charset.StandardCharsets.UTF_8), "arquivo local", null, null);
        Set<String> packsOnly = new LinkedHashSet<>(Arrays.asList(Request.CHAT, Request.KNOWLEDGE_READ));
        tech.elonext.ai.core.Response r = ai.handle(new Request("b1", "quanto custa o aluguel do apartamento da rua Aurora?", "com.exemplo.it", "s", true, 64, packsOnly), null);
        assertFalse(r.text.contains("2350") || r.sources.stream().anyMatch(x -> x.contains("contrato")), "sem documents.read: " + r.text + " " + r.sources);
        Set<String> withDocs = new LinkedHashSet<>(packsOnly);
        withDocs.add(Request.DOCUMENTS_READ);
        tech.elonext.ai.core.Response ok = ai.handle(new Request("b2", "quanto custa o aluguel do apartamento da rua Aurora?", "com.exemplo.it", "s", true, 64, withDocs), null);
        assertTrue(ok.sources.stream().anyMatch(x -> x.contains("contrato")), ok.sources.toString());
    }

    @Test void rateLimitPerClient() {
        Db db = JdbcDb.memory(); Schema.migrate(db);
        AtomicLong now = new AtomicLong(0);
        ClientRegistry reg = new ClientRegistry(db, now::get, new AuditLog(db, now::get), 3);
        assertTrue(reg.allowRequest("a.b")); assertTrue(reg.allowRequest("a.b")); assertTrue(reg.allowRequest("a.b"));
        assertFalse(reg.allowRequest("a.b"));
        assertTrue(reg.allowRequest("c.d"));
        now.addAndGet(60_000);
        assertTrue(reg.allowRequest("a.b"));
    }
}
