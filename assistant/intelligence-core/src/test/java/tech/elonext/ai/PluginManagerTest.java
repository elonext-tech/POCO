package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.Plugins;
import tech.elonext.ai.core.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** §16 plugin manager: signatures with a pinned key, dependencies, compatibility, catalog, isolation, diagnostics. */
class PluginManagerTest {
    Intelligence ai;

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.plugins.setAppVersion("0.2.0-dev");
    }

    static String manifest(String id, String version, String extra, String expr) {
        return "{\"format\": \"elonext-plugin\", \"id\": \"" + id + "\", \"name\": \"" + id.substring(id.lastIndexOf('.') + 1) + "\", \"version\": \"" + version + "\","
            + extra + " \"permissions\": [\"math.evaluate\"],"
            + " \"commands\": [{\"phrase\": \"medida de {n} xicaras " + id.substring(id.lastIndexOf('.') + 1) + "\","
            + " \"steps\": [{\"tool\": \"math.evaluate\", \"args\": {\"expression\": \"" + expr + "\"}}]}]}";
    }

    static KeyPair key() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    static String signed(String manifest, KeyPair k) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k.getPrivate());
        s.update(manifest.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder b = Base64.getEncoder();
        return "{\"format\": \"elonext-plugin-signed\", \"manifest\": " + quote(manifest) + ", \"key\": \"" + b.encodeToString(k.getPublic().getEncoded())
            + "\", \"signature\": \"" + b.encodeToString(s.sign()) + "\"}";
    }

    static String quote(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    @Test void signedPluginsAreVerifiedAndTheirKeyIsPinned() throws Exception {
        KeyPair publisher = key(), other = key();
        Plugins.Plugin p = ai.plugins.install(signed(manifest("org.ex.forno", "1.0.0", "", "{n} * 2"), publisher));
        assertNotNull(p.signer);
        assertEquals(64, p.signer.length());

        String tampered = signed(manifest("org.ex.forno", "1.1.0", "", "{n} * 2"), publisher).replace("{n} * 2", "{n} * 3");
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(tampered), "manifest changed after signing");
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(signed(manifest("org.ex.forno", "1.1.0", "", "{n} * 2"), other)), "another key");
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(manifest("org.ex.forno", "1.1.0", "", "{n} * 2")), "unsigned update of a signed plugin");
        ai.plugins.setEnabled("org.ex.forno", true);
        Plugins.Plugin up = ai.plugins.install(signed(manifest("org.ex.forno", "1.1.0", "", "{n} * 4"), publisher));
        assertEquals("1.1.0", up.version);
        assertEquals(Plugins.State.ENABLED, up.state, "same key, same permissions: stays approved");
    }

    @Test void unsignedPluginThatBecomesSignedNeedsApprovalAgain() throws Exception {
        ai.plugins.install(manifest("org.ex.forno", "1.0.0", "", "{n} * 2"));
        ai.plugins.setEnabled("org.ex.forno", true);
        assertEquals(Plugins.State.DISABLED, ai.plugins.install(signed(manifest("org.ex.forno", "1.0.1", "", "{n} * 2"), key())).state);
    }

    @Test void dependenciesGateEnablingDisablingAndRemoval() {
        ai.plugins.install(manifest("org.ex.base", "1.0.0", "", "{n} * 2"));
        ai.plugins.install(manifest("org.ex.extra", "1.0.0", " \"requires\": {\"org.ex.base\": \"1.0.0\"},", "{n} * 3"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ai.plugins.setEnabled("org.ex.extra", true));
        assertTrue(e.getMessage().contains("ative antes"), e.getMessage());
        ai.plugins.setEnabled("org.ex.base", true);
        assertTrue(ai.plugins.setEnabled("org.ex.extra", true));
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.setEnabled("org.ex.base", false), "extra relies on it");
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.remove("org.ex.base"));
        ai.plugins.setEnabled("org.ex.extra", false);
        assertTrue(ai.plugins.remove("org.ex.base"));

        ai.plugins.install(manifest("org.ex.base", "1.0.0", "", "{n} * 2"));
        ai.plugins.install(manifest("org.ex.nova", "1.0.0", " \"requires\": {\"org.ex.base\": \"2.0.0\"},", "{n}"));
        ai.plugins.setEnabled("org.ex.base", true);
        e = assertThrows(IllegalArgumentException.class, () -> ai.plugins.setEnabled("org.ex.nova", true));
        assertTrue(e.getMessage().contains("2.0.0"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(manifest("org.ex.eu", "1.0.0", " \"requires\": {\"org.ex.eu\": \"1.0.0\"},", "{n}")));
    }

    @Test void compatibilityWithTheAppVersion() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ai.plugins.install(manifest("org.ex.futuro", "1.0.0", " \"minApp\": \"0.3.0\",", "{n}")));
        assertTrue(e.getMessage().contains("0.3.0"), e.getMessage());
        assertEquals("org.ex.atual", ai.plugins.install(manifest("org.ex.atual", "1.0.0", " \"minApp\": \"0.2.0\",", "{n}")).id);
    }

    @Test void catalogOffersOnlyValidPluginsAndShowsUpdates() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("a.json", manifest("org.ex.base", "1.1.0", "", "{n} * 2"));
        files.put("b.json", "{\"format\": \"elonext-plugin\", \"id\": \"org.ex.mau\", \"name\": \"Mau\", \"version\": \"1.0.0\", \"permissions\": [\"shell.exec\"], \"commands\": []}");
        ai.plugins.install(manifest("org.ex.base", "1.0.0", "", "{n} * 2"));
        List<Plugins.CatalogEntry> cat = ai.plugins.catalog(files);
        assertEquals(1, cat.size(), "invalid entries are never offered");
        assertTrue(cat.get(0).installed());
        assertTrue(cat.get(0).updatable());
        assertEquals("1.1.0", ai.plugins.install(cat.get(0).text).version);
        assertFalse(ai.plugins.catalog(files).get(0).updatable());
    }

    @Test void aFailingPluginPausesAloneAndRunsAreDiagnosed() {
        ai.plugins.install(manifest("org.ex.quebra", "1.0.0", "", "{n} / 0"));
        ai.plugins.setEnabled("org.ex.quebra", true);
        Response r = ai.handle(Request.text("medida de 2 xicaras quebra"), null);
        assertEquals(Response.Route.PLAN, r.route, r.text);
        Response paused = ai.handle(Request.text("medida de 2 xicaras quebra"), null);
        assertEquals(Response.Route.REFUSE, paused.route, "backoff after a failure: the plugin pauses, the rest keeps working");
        assertTrue(paused.text.contains("parou depois de falhas"), paused.text);
        assertEquals("O resultado é 5.", ai.handle(Request.text("quanto é 2 mais 3"), null).text);
        Plugins.Plugin p = ai.plugins.get("org.ex.quebra");
        assertEquals(1, p.runs);
        assertEquals(1, p.failTotal);
        assertFalse(p.lastResult.isEmpty());
        assertNotEquals(tech.elonext.ai.governor.Guardian.Health.OK, ai.guardian.health("plugin:org.ex.quebra"));
    }

    @Test void theCatalogShippedWithTheAppValidatesAndAnswersWithoutTheModel() throws Exception {
        java.nio.file.Path dir = Bench.fixtures().resolve("../../app").resolve("src/main/assets/plugins");
        Map<String, String> files = new TreeMap<>();
        try (java.nio.file.DirectoryStream<java.nio.file.Path> ds = java.nio.file.Files.newDirectoryStream(dir, "*.json")) {
            for (java.nio.file.Path f : ds) files.put(f.getFileName().toString(), new String(java.nio.file.Files.readAllBytes(f), StandardCharsets.UTF_8));
        }
        assertFalse(files.isEmpty(), "catalog folder " + dir.toAbsolutePath());
        List<Plugins.CatalogEntry> cat = ai.plugins.catalog(files);
        assertEquals(files.size(), cat.size(), "every shipped file must validate; invalid ones would be silently hidden");
        for (Plugins.CatalogEntry e : cat) {
            assertFalse(e.installed());
            assertEquals(Plugins.State.DISABLED, ai.plugins.install(e.text).state, "installing from the catalog never enables");
            ai.plugins.setEnabled(e.offered.id, true);
        }
        FakeLlm llm = new FakeLlm();
        ai.setLlmProvider(llm);
        assertEquals("1. 300", ai.handle(Request.text("Quantos gramas tem 2,5 xícaras de farinha?"), null).text);
        assertEquals("1. 45", ai.handle(Request.text("Quantos ml tem 3 colheres de sopa?"), null).text);
        assertEquals(0, llm.loads, "the catalog plugins never load a model");
    }
}
