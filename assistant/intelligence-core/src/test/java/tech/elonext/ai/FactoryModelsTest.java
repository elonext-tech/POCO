package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.models.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The models that come inside the app: installed once, checked, and gone for good when the owner removes them. */
class FactoryModelsTest {
    @TempDir File dir;

    static String sha(byte[] b) throws Exception { StringBuilder s = new StringBuilder(); for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x)); return s.toString(); }

    static String entry(String id, String role, Map<String, byte[]> files) throws Exception {
        StringBuilder f = new StringBuilder();
        for (Map.Entry<String, byte[]> e : files.entrySet()) f.append(f.length() == 0 ? "" : ",").append("{\"path\":\"").append(e.getKey()).append("\",\"url\":\"https://exemplo.test/").append(e.getKey()).append("\",\"sha256\":\"").append(sha(e.getValue())).append("\",\"sizeBytes\":").append(e.getValue().length).append("}");
        return "{\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"version\":\"1\",\"source\":\"teste\",\"license\":\"MIT\",\"runtime\":\"sherpa-onnx\",\"role\":\"" + role + "\",\"ramMb\":10,\"files\":[" + f + "]}";
    }

    @Test void whatCameInTheAppIsInstalledOnceCheckedAndStaysRemovedWhenTheOwnerRemovesIt() throws Exception {
        Map<String, byte[]> voice = new LinkedHashMap<>(), ear = new LinkedHashMap<>();
        voice.put("voz.onnx", "voz".getBytes(StandardCharsets.UTF_8)); voice.put("estilo/voz.bin", new byte[5000]);
        ear.put("ouvido.onnx", new byte[9000]);
        List<ModelSpec> catalog = ModelSpec.parseManifest("{\"schema\":1,\"models\":[" + entry("ouvido", "asr", ear) + "," + entry("voz", "tts", voice) + "]}");
        Map<String, byte[]> app = new HashMap<>();
        for (Map.Entry<String, byte[]> e : voice.entrySet()) app.put("voz.d/" + e.getKey(), e.getValue());
        byte[] wrong = new byte[9000]; wrong[7] = 1;
        app.put("ouvido.d/ouvido.onnx", wrong);
        FactoryModels.Source source = p -> { byte[] b = app.get(p); if (b == null) throw new FileNotFoundException(p); return new ByteArrayInputStream(b); };
        Set<String> done = new HashSet<>();
        List<String> names = Arrays.asList("voz.d", "ouvido.d");
        JdbcDb db = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(db);
        try {
            ModelInstaller installer = new ModelInstaller(db, dir, () -> 1L);
            FactoryModels first = new FactoryModels(installer, catalog, names, source, done, done::add);
            assertTrue(first.busy() && first.coming("voz") && first.carries("ouvido"));
            assertEquals(Collections.singletonList("voz"), first.install(), "o arquivo adulterado não entra");
            assertFalse(first.busy());
            assertTrue(first.problem().contains("não confere"), first.problem());
            assertEquals(ModelInstaller.State.INSTALLED, installer.state("voz"));
            assertEquals(ModelInstaller.State.AVAILABLE, installer.state("ouvido"));
            assertTrue(new File(dir, "voz.d/estilo/voz.bin").isFile());
            // Started again: what is there is not copied; the one that failed is tried again and now matches.
            app.put("ouvido.d/ouvido.onnx", new byte[9000]);
            FactoryModels second = new FactoryModels(installer, catalog, names, source, done, done::add);
            assertFalse(second.coming("voz"));
            assertEquals(Collections.singletonList("ouvido"), second.install());
            // Removed by the owner: it does not come back by itself.
            installer.remove(catalog.get(1));
            FactoryModels third = new FactoryModels(installer, catalog, names, source, done, done::add);
            assertFalse(third.busy());
            assertTrue(third.install().isEmpty());
            assertEquals(ModelInstaller.State.AVAILABLE, installer.state("voz"));
        } finally { db.close(); }
    }
}
