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
            assertFalse(first.complete(), "copiados não contam: a edição completa lê a voz e a escuta de dentro do aplicativo");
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

    static String inside(String entry) { return entry.replace("{\"id\"", "{\"inApp\":true,\"id\"").replaceAll("\"url\":\"[^\"]*\",", ""); }

    /** Came as a download once, comes in the app now: the copy in the app is used and the old one counts as space to free. */
    @Test void aModelReadFromTheAppWhenItComesAndDownloadedWhenItDoesNot() throws Exception {
        Map<String, byte[]> f = Collections.singletonMap("m.onnx", new byte[9000]);
        List<ModelSpec> catalog = ModelSpec.parseManifest("{\"schema\":1,\"models\":[" + entry("leitura", "ocr", f).replace("{\"id\"", "{\"direct\":true,\"id\"") + "]}");
        FactoryModels.Source source = p -> new ByteArrayInputStream(new byte[9000]);
        JdbcDb db = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(db);
        try {
            ModelInstaller installer = new ModelInstaller(db, dir, () -> 1L);
            new FactoryModels(installer, catalog, Collections.emptyList(), source, new HashSet<>(), x -> { }).install();
            assertEquals(ModelInstaller.State.AVAILABLE, installer.state("leitura"));
            assertTrue(new File(dir, "leitura.d").mkdirs());
            java.nio.file.Files.write(new File(dir, "leitura.d/m.onnx").toPath(), new byte[9000]);
            assertEquals(0, installer.leftovers(false));
            new FactoryModels(installer, catalog, Arrays.asList("leitura.d"), source, new HashSet<>(), x -> { }).install();
            assertEquals("apk:modelos/leitura.d", installer.installedPath("leitura"));
            assertEquals(9000, installer.leftovers(true));
            assertFalse(new File(dir, "leitura.d").exists());
            assertEquals(ModelInstaller.State.INSTALLED, installer.state("leitura"));
        } finally { db.close(); }
    }

    @Test void theLargeOnesAreReadFromTheAppWithoutASecondCopyAndTheOldOnesCanGo() throws Exception {
        Map<String, byte[]> f = Collections.singletonMap("m.onnx", new byte[9000]);
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest("{\"schema\":1,\"models\":[" + entry("a1", "asr", f).replaceAll("\"url\":\"[^\"]*\",", "") + "]}"), "sem endereço só dentro do aplicativo");
        List<ModelSpec> catalog = ModelSpec.parseManifest("{\"schema\":1,\"models\":[" + inside(entry("escuta", "asr", f)) + "," + inside(entry("fala", "tts", f)) + ","
            + entry("escuta-antiga", "asr", f) + "," + entry("fonemas", "phonemes", f) + "," + entry("grande", "advanced", f) + "," + entry("leitura", "ocr", f) + "]}");
        FactoryModels.Source source = p -> new ByteArrayInputStream(new byte[9000]);
        JdbcDb db = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(db);
        try {
            ModelInstaller installer = new ModelInstaller(db, dir, () -> 1L);
            Set<String> done = new HashSet<>();
            FactoryModels app = new FactoryModels(installer, catalog, Arrays.asList("escuta.d", "fala.d", "escuta-antiga.d", "fonemas.d", "grande.d", "leitura.d"), source, done, done::add);
            assertTrue(app.complete());
            assertFalse(app.coming("escuta"));
            assertEquals(4, app.install().size(), "só os que precisam de arquivo são copiados");
            ModelSpec in = catalog.get(0);
            assertEquals("apk:modelos/escuta.d", installer.installedPath("escuta"));
            assertEquals(ModelInstaller.State.INSTALLED, installer.state("escuta"));
            assertTrue(installer.quickCheck(in) && installer.verifyInstalled(in).isEmpty() && !installer.updateAvailable(in));
            assertFalse(new File(dir, "escuta.d").exists());
            assertThrows(IOException.class, () -> installer.remove(in));
            assertEquals(4 * 9000, installer.usedBytes());
            // What the app covers now, and the large ones, may go; what reads text stays.
            List<String> spare = new ArrayList<>();
            for (ModelSpec s : installer.spare(catalog)) spare.add(s.id);
            assertEquals(Arrays.asList("escuta-antiga", "fonemas", "grande"), spare);
            java.nio.file.Files.write(new File(dir, "grande.bin.part").toPath(), new byte[500]);
            java.nio.file.Files.write(new File(dir, "leitura.d.previous").toPath(), new byte[700]);
            assertEquals(1200, installer.leftovers(false));
            assertEquals(1200, installer.leftovers(true));
            assertEquals(0, installer.leftovers(false));
            assertEquals(4, installer.moveTo(new File(dir, "outra"), catalog).moved.size(), "o que está no aplicativo não é movido");
            assertEquals("apk:modelos/escuta.d", installer.installedPath("escuta"));
            assertEquals(ModelInstaller.State.INSTALLED, installer.state("leitura"));
        } finally { db.close(); }
    }
}
