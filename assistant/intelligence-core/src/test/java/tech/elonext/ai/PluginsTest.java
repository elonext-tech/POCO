package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.Plugins;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PluginsTest {
    Intelligence ai;
    JdbcDb db;
    FakeLlm llm = new FakeLlm();
    final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_800_000_000_000L);

    @BeforeEach void setUp() {
        db = JdbcDb.memory();
        ai = new Intelligence(db, now::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }

    static String kitchen(String version, String permissions, String expr) {
        return "{\"format\": \"elonext-plugin\", \"id\": \"org.exemplo.cozinha\", \"name\": \"Cozinha\", \"version\": \"" + version + "\","
            + " \"description\": \"Medidas de cozinha\", \"permissions\": [" + permissions + "],"
            + " \"commands\": [{\"phrase\": \"Quantos gramas tem {n} xícaras de farinha?\","
            + " \"steps\": [{\"tool\": \"math.evaluate\", \"args\": {\"expression\": \"" + expr + "\"}}]}]}";
    }

    @Test void installedPluginsStartDisabledAndRunOnlyAfterTheOwnerEnables() {
        Plugins.Plugin p = ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        assertEquals(Plugins.State.DISABLED, p.state);
        assertEquals(64, p.sha256.length());
        assertNotEquals(Response.Route.PLAN, ai.handle(Request.text("quantos gramas tem 3 xicaras de farinha"), null).route, "desativado não roda");

        assertTrue(ai.plugins.setEnabled(p.id, true));
        int loads = llm.loads;
        Response r = ai.handle(Request.text("Quantos gramas tem 2,5 xícaras de farinha?"), null);
        assertEquals(Response.Route.PLAN, r.route, r.text);
        assertEquals("1. 300", r.text);
        assertEquals(Collections.singletonList("plugin:org.exemplo.cozinha"), r.tools);
        assertEquals(loads, llm.loads, "o plugin não usa o modelo");
    }

    @Test void updatesNeedAHigherVersionAndNewPermissionsNeedApprovalAgain() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 125")));
        assertEquals(Plugins.State.ENABLED, ai.plugins.install(kitchen("1.0.1", "\"math.evaluate\"", "{n} * 125")).state, "mesmas permissões: continua aprovado");
        assertEquals(Plugins.State.DISABLED, ai.plugins.install(kitchen("1.1.0", "\"math.evaluate\", \"reminder.create\"", "{n} * 125")).state,
            "permissão nova: volta a desativado até o dono aprovar");
        assertTrue(ai.plugins.remove("org.exemplo.cozinha"));
        assertTrue(ai.plugins.list().isEmpty());
    }

    @Test void manifestsThatOverreachAreRefused() {
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("ferramenta não declarada", kitchen("1.0.0", "\"units.convert\"", "{n} * 120"));
        bad.put("ferramenta inexistente", kitchen("1.0.0", "\"math.evaluate\", \"shell.exec\"", "{n}"));
        bad.put("espaço não declarado", kitchen("1.0.0", "\"math.evaluate\"", "{x} * 2"));
        bad.put("id inválido", kitchen("1.0.0", "\"math.evaluate\"", "{n}").replace("org.exemplo.cozinha", "cozinha"));
        bad.put("não é JSON", "<script>alert(1)</script>");
        bad.put("frase só com espaço", kitchen("1.0.0", "\"math.evaluate\"", "{n}").replace("Quantos gramas tem {n} xícaras de farinha?", "{n}"));
        for (Map.Entry<String, String> e : bad.entrySet())
            assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(e.getValue()), e.getKey());
    }

    @Test void pluginValuesStillGoThroughTheToolContract() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        Response r = ai.handle(Request.text("quantos gramas tem rm rf xicaras de farinha"), null);
        // the slot accepts words, but the tool's own regex and evaluator decide; nothing outside the contract runs
        assertEquals(Response.Route.PLAN, r.route, r.text);
        assertTrue(r.text.startsWith("1. ") && r.text.contains("não deu certo"), r.text);
    }

    @Test void builtInsWinOverPlugins() {
        String shadow = "{\"format\": \"elonext-plugin\", \"id\": \"org.exemplo.sombra\", \"name\": \"Sombra\", \"version\": \"1.0.0\","
            + " \"permissions\": [\"math.evaluate\"], \"commands\": [{\"phrase\": \"quanto e {a} mais {b}\","
            + " \"steps\": [{\"tool\": \"math.evaluate\", \"args\": {\"expression\": \"666\"}}]}]}";
        ai.plugins.install(shadow);
        ai.plugins.setEnabled("org.exemplo.sombra", true);
        assertEquals("O resultado é 5.", ai.handle(Request.text("quanto é 2 mais 3"), null).text);
    }

    @Test void documentedExamplePluginInstallsAndRuns() throws Exception {
        java.nio.file.Path f = Bench.fixtures().resolve("../../app").resolve("src/main/assets/plugins/cozinha.json");
        Plugins.Plugin p = ai.plugins.install(new String(java.nio.file.Files.readAllBytes(f), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(5, p.commandCount());
        ai.plugins.setEnabled(p.id, true);
        assertEquals("1. 360", ai.handle(Request.text("quantos gramas tem duas xícaras de açúcar"), null).text);
        assertTrue(ai.handle(Request.text("forno a 350 graus fahrenheit"), null).text.startsWith("1. 350 fahrenheit = 176,6"), "conversão pela ferramenta de unidades");
    }

    // §16 completion: compatibility, integrity on load, revocation, circuit breaker, run limit, audit, capability registry.

    @Test void pluginContractVersionIsCheckedAndOversizedManifestsAreRefused() {
        String v1 = kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120").replace("\"version\"", "\"api\": 1, \"version\"");
        assertEquals(1, ai.plugins.install(v1).api);
        String v2 = kitchen("1.0.1", "\"math.evaluate\"", "{n} * 120").replace("\"version\"", "\"api\": 2, \"version\"");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(v2));
        assertTrue(e.getMessage().contains("versão mais nova do ELONEXT"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(kitchen("1.0.1", "\"math.evaluate\"", "{n}").replace("\"version\"", "\"api\": \"x\", \"version\"")));
        StringBuilder big = new StringBuilder(kitchen("1.0.2", "\"math.evaluate\"", "{n}"));
        big.insert(1, "\"pad\": \"" + new String(new char[Plugins.MAX_MANIFEST_BYTES]).replace('\0', 'a') + "\", ");
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(big.toString()));
    }

    @Test void aManifestEditedOutsideTheInstallerIsQuarantinedAndNeverRuns() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        // something with database access rewrites the stored manifest (same id, a different formula)
        db.update("UPDATE plugin_registry SET manifest = ? WHERE id = ?", kitchen("1.0.0", "\"math.evaluate\"", "{n} * 999"), "org.exemplo.cozinha");
        Response r = ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null);
        assertNotEquals(Collections.singletonList("plugin:org.exemplo.cozinha"), r.tools, r.text);
        Plugins.Plugin p = ai.plugins.get("org.exemplo.cozinha");
        assertEquals(Plugins.State.QUARANTINED, p.state);
        assertNotNull(p.reason);
        assertFalse(ai.plugins.setEnabled(p.id, true), "quarentena não se ativa");
        assertEquals(Plugins.State.DISABLED, ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120")).state, "reinstalar pelo instalador volta ao normal, desativado");
    }

    @Test void revokedPluginsStopAndCannotBeEnabledOrUpdatedUntilRemoved() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        assertTrue(ai.plugins.revoke("org.exemplo.cozinha", null));
        assertNotEquals(Response.Route.PLAN, ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null).route);
        assertFalse(ai.plugins.setEnabled("org.exemplo.cozinha", true));
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(kitchen("2.0.0", "\"math.evaluate\"", "{n} * 120")));
        assertTrue(ai.plugins.remove("org.exemplo.cozinha"));
        assertEquals(Plugins.State.DISABLED, ai.plugins.install(kitchen("2.0.0", "\"math.evaluate\"", "{n} * 120")).state);
    }

    @Test void repeatedFailuresSuspendThePluginAndTheOwnerCanEnableItAgain() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        for (int i = 0; i < Plugins.MAX_FAILURES; i++) {
            now.addAndGet(61_000);   // past the Guardian's per-plugin backoff (§20: both breakers apply), so each attempt runs
            Response r = ai.handle(Request.text("quantos gramas tem rm rf xicaras de farinha"), null);
            assertEquals(Collections.singletonList("plugin:org.exemplo.cozinha"), r.tools, r.text);
        }
        Plugins.Plugin p = ai.plugins.get("org.exemplo.cozinha");
        assertEquals(Plugins.State.SUSPENDED, p.state);
        assertTrue(p.reason.contains("falhas"), p.reason);
        Response fallback = ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null);
        assertNotEquals(Collections.singletonList("plugin:org.exemplo.cozinha"), fallback.tools, "suspenso: segue o caminho normal");
        assertTrue(ai.plugins.setEnabled(p.id, true));
        now.addAndGet(61_000);   // the executor's per-tool breaker (30 s) and the Guardian's backoff (up to 60 s) also paused it
        assertEquals("1. 240", ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null).text);
    }

    @Test void runsPerMinuteAreLimitedPerPlugin() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        for (int i = 0; i < Plugins.MAX_RUNS_PER_MINUTE; i++)
            assertEquals("1. 240", ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null).text);
        Response limited = ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null);
        assertTrue(limited.text.contains("limite"), limited.text);
        now.addAndGet(60_000);
        assertEquals("1. 240", ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null).text);
    }

    @Test void lifecycleAndRunsAreAuditedAndCapabilitiesListed() {
        ai.plugins.install(kitchen("1.0.0", "\"math.evaluate\"", "{n} * 120"));
        assertTrue(ai.plugins.capabilities().isEmpty(), "desativado não oferece nada");
        ai.plugins.setEnabled("org.exemplo.cozinha", true);
        assertEquals(Collections.singletonList("Cozinha: quantos gramas tem {n} xicaras de farinha"), ai.plugins.capabilities());
        ai.handle(Request.text("quantos gramas tem 2 xicaras de farinha"), null);
        ai.plugins.revoke("org.exemplo.cozinha", "teste");
        String trail = String.join("\n", ai.audit.recent(20));
        for (String expected : new String[] {"instalado", "ativado", ": COMPLETED", "revogado: teste"})
            assertTrue(trail.contains("org.exemplo.cozinha") && trail.contains(expected), expected + " em\n" + trail);
        assertTrue(ai.audit.verify().intact());
    }
}
