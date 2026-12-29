package tech.elonext.ai;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.models.*;
import tech.elonext.nexus.*;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;

/** The optional packs: one ZIP of the central, checked against what the app carries, unpacked and removable. Real HTTP on this machine. */
class PackTest {
    @TempDir File dir;
    private HttpServer server; private JdbcDb db; private ModelInstaller installer; private NexusClient client;
    private volatile byte[] zip; private volatile String token = "nx_teste";
    private volatile int status = 200, cutAt = -1;
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, byte[]> files = new LinkedHashMap<>();

    static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) { for (Map.Entry<String, byte[]> e : files.entrySet()) { z.putNextEntry(new ZipEntry(e.getKey())); z.write(e.getValue()); z.closeEntry(); } }
        return o.toByteArray();
    }

    private ModelSpec spec(byte[] pack) throws Exception {
        String e = FactoryModelsTest.entry("escuta", "asr", files).replaceAll("\"url\":\"[^\"]*\",", "");
        return ModelSpec.parseManifest("{\"schema\":1,\"models\":[" + e.replace("{\"id\"", "{\"pack\":{\"name\":\"voz-teste\",\"sizeBytes\":" + pack.length + ",\"sha256\":\"" + FactoryModelsTest.sha(pack) + "\"},\"id\"") + "]}").get(0);
    }

    @BeforeEach void up() throws Exception {
        byte[] a = new byte[3 << 20]; new Random(5).nextBytes(a);
        files.put("ouvido.onnx", a); files.put("sub/tabela.txt", "a b c".getBytes(StandardCharsets.UTF_8));
        zip = zip(files);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> { try {
            String range = x.getRequestHeaders().getFirst("Range");
            asked.add(x.getRequestURI().getPath() + " " + x.getRequestHeaders().getFirst("Authorization") + " " + range);
            if (status != 200) { x.sendResponseHeaders(status, -1); return; }
            int from = range == null ? 0 : Integer.parseInt(range.replaceAll("bytes=(\\d+)-", "$1")), n = zip.length - from;
            x.sendResponseHeaders(range == null ? 200 : 206, n);
            x.getResponseBody().write(zip, from, cutAt > 0 ? Math.min(cutAt, n) : n);
        } finally { x.close(); } });
        server.start();
        client = new NexusClient("http://127.0.0.1:" + server.getAddress().getPort(), new NexusClient.TokenStore() {
            @Override public String load() { return token; } @Override public void save(String t) { token = t; } }, null, System::currentTimeMillis);
        db = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(db);
        installer = new ModelInstaller(db, dir, () -> 1L).packs((p, target, progress) -> client.pack(p.name, p.sha256, p.sizeBytes, target, progress::at));
    }
    @AfterEach void down() throws Exception { server.stop(0); db.close(); }

    @Test void isDownloadedCheckedUnpackedAndRemoved() throws Exception {
        ModelSpec s = spec(zip);
        List<Long> seen = new ArrayList<>();
        File at = installer.download(s, (id, n, total) -> { assertEquals(zip.length, total); seen.add(n); });
        assertArrayEquals(files.get("ouvido.onnx"), Files.readAllBytes(new File(at, "ouvido.onnx").toPath()));
        assertEquals(ModelInstaller.State.INSTALLED, installer.state("escuta"));
        assertTrue(installer.verifyInstalled(s).isEmpty());
        assertEquals((long) zip.length, seen.get(seen.size() - 1));
        assertEquals(Collections.singletonList("escuta.d"), Arrays.asList(dir.list()), "o ZIP não fica ocupando espaço");
        assertEquals("/v1/packs/voz-teste Bearer nx_teste null", asked.get(0));
        installer.remove(s);
        assertEquals(0, installer.usedBytes());
        assertEquals(ModelInstaller.State.AVAILABLE, installer.state("escuta"));
    }

    @Test void continuesFromWhereItStopped() throws Exception {
        ModelSpec s = spec(zip);
        cutAt = 1 << 20;
        assertThrows(IOException.class, () -> installer.download(s, null));
        assertEquals(ModelInstaller.State.FAILED, installer.state("escuta"));
        assertEquals(1 << 20, installer.partialBytes(s));
        cutAt = -1;
        installer.download(s, null);
        assertTrue(asked.get(1).endsWith("bytes=" + (1 << 20) + "-"), asked.toString());
        assertEquals(ModelInstaller.State.INSTALLED, installer.state("escuta"));
    }

    @Test void pausingKeepsWhatArrived() throws Exception {
        ModelSpec s = spec(zip);
        assertThrows(InterruptedIOException.class, () -> installer.download(s, (id, n, t) -> installer.pause(id)));
        assertEquals(ModelInstaller.State.PAUSED, installer.state("escuta"));
        assertTrue(installer.partialBytes(s) > 0 && installer.partialBytes(s) < zip.length);
        installer.download(s, null);
        assertTrue(asked.get(1).contains("bytes="));
    }

    @Test void whatIsNotTheOneInTheAppIsNeverInstalled() throws Exception {
        ModelSpec s = spec(zip);
        zip = zip.clone(); zip[zip.length / 2] ^= 1;
        assertThrows(IOException.class, () -> installer.download(s, null));
        assertNull(installer.installedPath("escuta"));
        assertEquals(0, installer.usedBytes(), "nada adulterado fica no celular");
    }

    @Test void aPackWithAnotherFileInsideIsRefused() throws Exception {
        Map<String, byte[]> more = new LinkedHashMap<>(files); more.put("../fora.txt", new byte[3]);
        zip = zip(more);
        ModelSpec s = spec(zip);
        assertThrows(IOException.class, () -> installer.download(s, null));
        assertNull(installer.installedPath("escuta"));
        assertFalse(new File(dir.getParentFile(), "fora.txt").exists());
    }

    @Test void withoutAccountOrWithoutThePackItSaysSoAndNothingChanges() throws Exception {
        ModelSpec s = spec(zip);
        status = 404;
        assertEquals(404, assertThrows(NexusException.class, () -> installer.download(s, null)).status);
        token = null;
        assertThrows(IOException.class, () -> installer.download(s, null));
        assertEquals(1, asked.size(), "sem conta, nem pergunta");
        assertThrows(IOException.class, () -> new ModelInstaller(db, dir, () -> 1L).download(s, null));
    }

    @Test void aNewerPackDoesNotTakeAwayTheOneThatWorks() throws Exception {
        ModelSpec s = spec(zip);
        installer.download(s, null);
        files.put("sub/tabela.txt", "d e f".getBytes(StandardCharsets.UTF_8));
        zip = zip(files);
        ModelSpec newer = spec(zip);
        assertTrue(installer.updateAvailable(newer));
        status = 503;
        assertThrows(IOException.class, () -> installer.download(newer, null));
        assertEquals(ModelInstaller.State.INSTALLED, installer.state("escuta"));
    }
}
