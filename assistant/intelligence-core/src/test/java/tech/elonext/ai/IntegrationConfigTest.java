package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.bridge.BridgeContract;
import tech.elonext.ai.bridge.IntegrationConfig;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.diagnostics.InstallReport;
import tech.elonext.ai.util.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** T57: the public integration file handed to the JARVIS is the code's own contract and holds nothing secret. */
class IntegrationConfigTest {
    private static final Path FILE = Paths.get("..", "integration", "elonext-bridge.json");

    private static String version() throws Exception {
        return new String(Files.readAllBytes(Paths.get("..", "..", "app", "VERSION")), StandardCharsets.UTF_8).trim();
    }

    private static int code(String v) {
        String[] p = v.split("[.-]");
        return Integer.parseInt(p[0]) * 10000 + Integer.parseInt(p[1]) * 100 + Integer.parseInt(p[2]);
    }

    private static String expected() throws Exception { return IntegrationConfig.json(version(), code(version())); }

    @Test void committedFileEqualsTheCode() throws Exception {
        if (Boolean.getBoolean("elx.writeIntegration")) Files.write(FILE, expected().getBytes(StandardCharsets.UTF_8));
        String file = new String(Files.readAllBytes(FILE), StandardCharsets.UTF_8);
        assertEquals(expected(), file, "integration/elonext-bridge.json ficou diferente do código: rode o teste com -Delx.writeIntegration=true");
    }

    @Test void identityAuthenticationAndContractMatchTheService() throws Exception {
        Map<String, Object> m = Json.object(expected());
        Map<String, Object> e = Json.map(m, "elonext");
        assertEquals("tech.elonext.ai", e.get("package"));
        assertEquals("tech.elonext.ai.action.NEURAL_BRIDGE", e.get("action"));
        assertEquals(InstallReport.OFFICIAL_CERT, e.get("certSha256"));
        assertEquals(64 + 31, ((String) e.get("certSha256Colons")).length());
        assertEquals(code(version()), ((Number) e.get("versionCode")).intValue());
        Map<String, Object> a = Json.map(m, "authentication");
        assertEquals(Boolean.FALSE, a.get("apiKey"), "a ponte não usa chave de API");
        assertEquals(Boolean.FALSE, a.get("token"));
        assertEquals(Json.object(BridgeContract.json(false)), Json.map(m, "contract"));
        assertEquals(((Number) Json.map(m, "contract").get("revision")).intValue(), BridgeContract.REVISION);
        // every capability the service knows is described, and nothing else
        assertEquals(Request.ALL, new HashSet<>(Json.map(m, "capabilities").keySet()));
        Map<String, Object> j = Json.map(m, "jarvis");
        assertEquals(IntegrationConfig.JARVIS_CERT, j.get("certSha256"));
        assertNotEquals(InstallReport.OFFICIAL_CERT, j.get("certSha256"), "cada app tem a própria chave");
        assertEquals(Boolean.FALSE, j.get("integrationEnabledByDefault"));
        for (String list : new String[] {"recommended", "optional"})
            for (String c : Json.strings(j, list)) assertTrue(Request.ALL.contains(c), c);
    }

    @Test void publicCertificateFilesAreTheOnesTheCodeTrusts() throws Exception {
        String[][] files = {{"elonext-cert.pem", InstallReport.OFFICIAL_CERT}, {"jarvis-cert.pem", IntegrationConfig.JARVIS_CERT}};
        for (String[] f : files) try (java.io.InputStream in = Files.newInputStream(Paths.get("..", "integration", f[0]))) {
            byte[] der = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in).getEncoded();
            StringBuilder hex = new StringBuilder();
            for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(der)) hex.append(String.format("%02x", b));
            assertEquals(f[1], hex.toString(), f[0]);
        }
    }

    @Test void everyResourceStatesHowAndWithWhatAndNothingSecretIsInside() throws Exception {
        String json = expected();
        List<Object> res = Json.list(Json.object(json), "resources");
        assertEquals(16, res.size(), "os 16 recursos pedidos para o JARVIS");
        for (Object o : res) {
            @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) o;
            for (String k : new String[] {"name", "state", "via", "capability", "note"}) assertFalse(String.valueOf(r.get(k)).trim().isEmpty(), r + " sem " + k);
        }
        String low = json.toLowerCase(java.util.Locale.ROOT);
        for (String secret : new String[] {"password", "senha:", "storepassword", "keypassword", "begin private key", ".jks"})
            assertFalse(low.contains(secret), "arquivo público com " + secret);
    }
}
