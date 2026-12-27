package tech.elonext.ai;

import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.models.*;
import tech.elonext.ai.storage.Schema;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real HttpURLConnection path (Range resume) against a loopback server via the source() hook. */
class ModelInstallerTest {
    @TempDir Path dir;
    HttpServer server;
    byte[] blob = new byte[3 * 1024 * 1024 + 123];
    AtomicInteger requests = new AtomicInteger();
    volatile int failAfter = -1;

    @BeforeEach void start() throws Exception {
        new Random(7).nextBytes(blob);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/m.gguf", ex -> {
            requests.incrementAndGet();
            String range = ex.getRequestHeaders().getFirst("Range");
            int from = range == null ? 0 : Integer.parseInt(range.replaceAll("bytes=(\\d+)-.*", "$1"));
            int len = blob.length - from;
            if (range != null) ex.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + (blob.length - 1) + "/" + blob.length);
            ex.sendResponseHeaders(range == null ? 200 : 206, len);
            try (OutputStream o = ex.getResponseBody()) {
                int limit = failAfter > 0 ? Math.min(len, failAfter) : len;
                o.write(blob, from, limit);
                if (limit < len) { failAfter = -1; throw new IOException("simulated drop"); }
            }
        });
        server.start();
    }

    @AfterEach void stop() { server.stop(0); }

    static String hex(byte[] d) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(d)) b.append(String.format("%02x", x));
        return b.toString();
    }

    ModelSpec spec(String sha) {
        String url = "https://example.invalid/m.gguf";
        ModelSpec s = ModelSpec.parseManifest("{\"schema\":1,\"models\":[{\"id\":\"tiny\",\"name\":\"Tiny\",\"source\":\"test\",\"license\":\"MIT\",\"url\":\"" + url + "\",\"sha256\":\"" + sha + "\",\"sizeBytes\":" + blob.length + "}]}").get(0);
        return s;
    }

    ModelInstaller installer(JdbcDb db) {
        return new ModelInstaller(db, dir.toFile(), System::currentTimeMillis);
    }

    @Test void manifestValidation() {
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest("{\"schema\":1,\"models\":[{\"id\":\"x\",\"name\":\"X\",\"source\":\"s\",\"license\":\"MIT\",\"url\":\"http://a/b\",\"sha256\":\"" + "0".repeat(64) + "\",\"sizeBytes\":1}]}"));
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest("{\"schema\":1,\"models\":[{\"id\":\"x\",\"name\":\"X\",\"source\":\"s\",\"license\":\"MIT\",\"url\":\"https://a/b\",\"sha256\":\"zz\",\"sizeBytes\":1}]}"));
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest("{\"schema\":2,\"models\":[]}"));
    }

    @Test void importVerifiesAndRollsBack() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = installer(db);
        ModelSpec good = spec(hex(blob));
        File f = mi.importLocal(good, new ByteArrayInputStream(blob));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("tiny"));
        assertEquals(f.getAbsolutePath(), mi.installedPath("tiny"));
        // A corrupted import never replaces the working file.
        byte[] bad = blob.clone(); bad[100] ^= 1;
        assertThrows(IOException.class, () -> mi.importLocal(good, new ByteArrayInputStream(bad)));
        assertEquals(hex(blob), ModelInstaller.sha256(f));
        assertFalse(new File(dir.toFile(), "tiny.gguf.part").exists(), "unverified data discarded");
        // Reinstall the same model: previous copy kept, rollback restores it.
        mi.importLocal(good, new ByteArrayInputStream(blob));
        assertTrue(mi.rollback(good));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("tiny"));
        mi.remove(good);
        assertEquals(ModelInstaller.State.AVAILABLE, mi.state("tiny"));
        assertFalse(f.exists());
    }

    @Test void resumableDownloadOverHttp() throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        java.net.URL local = new java.net.URL("http://127.0.0.1:" + server.getAddress().getPort() + "/m.gguf");
        ModelInstaller mi2 = new ModelInstaller(db, dir.toFile(), System::currentTimeMillis) {
            @Override protected java.net.URL source(ModelSpec x) { return local; }
        };
        ModelSpec s = spec(hex(blob));
        failAfter = 1024 * 1024;
        assertThrows(IOException.class, () -> mi2.download(s, null));
        long partial = mi2.partialBytes(s);
        assertTrue(partial >= 1024 * 1024 - 65536 && partial < blob.length, "partial=" + partial);
        File f = mi2.download(s, null);   // resumes with Range
        assertEquals(hex(blob), ModelInstaller.sha256(f));
        assertEquals(2, requests.get());
    }


    @Test void multiFileBundleInstallsOnlyWhenEveryFileVerifies() throws Exception {
        byte[] a = Arrays.copyOf(blob, 1000), b = Arrays.copyOfRange(blob, 1000, 1000 + 70000);
        server.createContext("/a.onnx", ex -> { ex.sendResponseHeaders(200, a.length); try (OutputStream o = ex.getResponseBody()) { o.write(a); } });
        server.createContext("/data/b.bin", ex -> { ex.sendResponseHeaders(200, b.length); try (OutputStream o = ex.getResponseBody()) { o.write(b); } });
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        String good = "{\"schema\":1,\"models\":[{\"id\":\"espeak\",\"name\":\"E\",\"source\":\"t\",\"license\":\"GPL\",\"files\":[{\"path\":\"phontab\",\"url\":\"https://x/a.onnx\",\"sha256\":\"" + hex(a) + "\",\"sizeBytes\":1000}]},"
                + "{\"id\":\"voice\",\"name\":\"V\",\"source\":\"t\",\"license\":\"MIT\",\"dependsOn\":[\"espeak\"],\"packs\":[\"lite\"],\"files\":["
                + "{\"path\":\"model.onnx\",\"url\":\"https://x/a.onnx\",\"sha256\":\"" + hex(a) + "\",\"sizeBytes\":1000},"
                + "{\"path\":\"lang/roa/b.bin\",\"url\":\"https://x/data/b.bin\",\"sha256\":\"SHA\",\"sizeBytes\":70000}]}]}";
        List<ModelSpec> ok = ModelSpec.parseManifest(good.replace("SHA", hex(b)));
        ModelSpec voice = ok.get(1);
        assertTrue(voice.isBundle());
        assertEquals(71000, voice.sizeBytes);
        assertEquals(List.of("espeak"), voice.dependsOn);
        assertEquals(List.of("lite"), voice.packs);
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest(good.replace("SHA", hex(b)).replace("lang/roa/b.bin", "../b.bin")));
        assertThrows(IllegalArgumentException.class, () -> ModelSpec.parseManifest(good.replace("SHA", hex(b)).replace("\"dependsOn\":[\"espeak\"]", "\"dependsOn\":[\"nada\"]")));
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        ModelInstaller mi = new ModelInstaller(db, dir.toFile(), System::currentTimeMillis) {
            @Override protected java.net.URL source(ModelSpec x, ModelSpec.FileSpec f) throws IOException { return new java.net.URL(base + f.url.substring("https://x".length())); }
        };
        // Um arquivo com SHA errado: nada é ativado; o arquivo bom fica no diretório temporário para retomar.
        ModelSpec bad = ModelSpec.parseManifest(good.replace("SHA", "0".repeat(64))).get(1);
        assertThrows(IOException.class, () -> mi.download(bad, null));
        assertNull(mi.installedPath("voice"));
        assertTrue(mi.partialBytes(bad) >= 1000);
        File installed = mi.download(voice, null);
        assertTrue(installed.isDirectory());
        assertArrayEquals(b, Files.readAllBytes(new File(installed, "lang/roa/b.bin").toPath()));
        assertEquals(installed.getAbsolutePath(), mi.installedPath("voice"));
        assertEquals(ModelInstaller.State.INSTALLED, mi.state("voice"));
        // Verificação de um pacote instalado: cada arquivo, com o nome do que foi alterado.
        assertTrue(mi.verifyInstalled(voice).isEmpty());
        byte[] tampered = b.clone(); tampered[10] ^= 1;
        Files.write(new File(installed, "lang/roa/b.bin").toPath(), tampered);
        assertEquals(List.of("lang/roa/b.bin: SHA-256 não confere"), mi.verifyInstalled(voice));
        Files.delete(new File(installed, "model.onnx").toPath());
        assertTrue(mi.verifyInstalled(voice).contains("model.onnx: ausente"));
        assertEquals(List.of("não instalado"), mi.verifyInstalled(ok.get(0)));
        Files.write(new File(installed, "lang/roa/b.bin").toPath(), b);
        Files.write(new File(installed, "model.onnx").toPath(), a);
        assertTrue(mi.verifyInstalled(voice).isEmpty(), "restaurado");
        // Reinstalação mantém a anterior para reverter; remover apaga tudo.
        mi.download(voice, null);
        assertTrue(mi.rollback(voice));
        assertTrue(mi.usedBytes() >= 71000);
        mi.remove(voice);
        assertNull(mi.installedPath("voice"));
        assertFalse(installed.exists());
    }
}
