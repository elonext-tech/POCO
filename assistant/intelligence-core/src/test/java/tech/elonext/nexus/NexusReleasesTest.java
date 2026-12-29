package tech.elonext.nexus;

import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class NexusReleasesTest {
    static final int PART = 4096;
    @TempDir Path dir; HttpServer server; byte[] served, file = new byte[5 * PART + 77], old; final List<String> ranges = Collections.synchronizedList(new ArrayList<>()), seen = Collections.synchronizedList(new ArrayList<>()); volatile int failAt = -1; volatile boolean noList; NexusReleases r; File installed, cache;

    @BeforeEach void up() throws Exception {
        new Random(3).nextBytes(file); served = file; old = Arrays.copyOf(file, 6 * PART); new Random(9).nextBytes(old); System.arraycopy(file, 0, old, PART, 3 * PART);   // os três primeiros pedaços existem no instalado, em outro lugar
        installed = dir.resolve("base.apk").toFile(); Files.write(installed.toPath(), old); cache = dir.resolve("cache").toFile();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", x -> { try {
            String p = x.getRequestURI().getPath(); byte[] b; int code = 200; seen.add(p + " " + x.getRequestHeaders().getFirst("Authorization"));
            if (p.equals("/v1/downloads")) b = ("{\"items\":[" + item("a", 1802, "stable", "arm64-v8a", 27) + "," + item("b", 1803, "beta", "arm64-v8a", 27) + "," + item("c", 1900, "stable", "x86_64", 27) + "," + item("d", 1901, "stable", "arm64-v8a", 99) + "]}").getBytes(StandardCharsets.UTF_8);
            else if (p.equals("/v1/updates")) b = ("{\"update\":" + item("t", 2001, "beta", "arm64-v8a", 27) + "}").getBytes(StandardCharsets.UTF_8);
            else if (p.endsWith("/pieces")) { StringJoiner j = new StringJoiner("\",\"", "[\"", "\"]"); for (int i = 0; i < file.length; i += PART) j.add(sha(Arrays.copyOfRange(file, i, Math.min(file.length, i + PART)))); b = ("{\"size\":" + file.length + ",\"sha256\":\"" + sha(file) + "\",\"part_size\":" + PART + ",\"hashes\":" + (noList ? "[]" : j) + "}").getBytes(StandardCharsets.UTF_8); }
            else { String[] q = x.getRequestHeaders().getFirst("Range").substring(6).split("-"); int from = Integer.parseInt(q[0]); ranges.add(from / PART + ""); if (from / PART == failAt) { x.sendResponseHeaders(404, -1); return; } b = Arrays.copyOfRange(served, from, Integer.parseInt(q[1]) + 1); code = 206; }
            x.sendResponseHeaders(code, b.length); x.getResponseBody().write(b); } finally { x.close(); } });
        server.start(); r = new NexusReleases("http://127.0.0.1:" + server.getAddress().getPort());
    }
    @AfterEach void down() { server.stop(0); }
    static String sha(byte[] b) { try { StringBuilder s = new StringBuilder(); for (byte x : java.security.MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x)); return s.toString(); } catch (Exception e) { throw new IllegalStateException(e); } }
    String item(String id, int code, String channel, String abi, int min) { return "{\"id\":\"" + id + "\",\"platform\":\"android\",\"package\":\"tech.elonext.ai\",\"channel\":\"" + channel + "\",\"version_code\":" + code + ",\"version_name\":\"0.18.2\",\"size\":" + file.length + ",\"sha256\":\"" + sha(file) + "\",\"min_sdk\":" + min + ",\"abis\":[\"" + abi + "\"],\"path\":\"/v1/updates/" + id + "\"}"; }
    List<NexusUpdate> list(boolean beta) throws IOException { return r.published("tech.elonext.ai", 36, new String[] {"arm64-v8a"}, beta); }

    @Test void offersOnlyWhatFits() throws Exception {
        assertEquals("a", NexusReleases.newer(list(false), 1801).id); assertEquals("b", NexusReleases.newer(list(true), 1801).id); assertNull(NexusReleases.newer(list(false), 1802)); assertTrue(r.published("tech.elonext.ai.homologacao", 36, new String[] {"arm64-v8a"}, true).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new NexusReleases("http://exemplo.com"));
    }
    @Test void downloadsOnlyWhatChanged() throws Exception {
        NexusReleases.Plan p = r.plan(list(false).get(0), installed); assertEquals(2 * PART + 77, p.bytes); ByteArrayOutputStream o = new ByteArrayOutputStream(); List<Long> seen = new ArrayList<>();
        assertTrue(r.write(p, installed, cache, o, (n, t) -> { assertEquals(p.bytes, t); return seen.add(n); })); assertArrayEquals(file, o.toByteArray()); assertEquals(Arrays.asList("3", "4", "5"), ranges); assertEquals(p.bytes, seen.get(seen.size() - 1)); assertEquals(0, cache.list().length);
        assertTrue(this.seen.stream().allMatch(s -> s.endsWith(" null")), "a edição oficial não se identifica");
    }
    @Test void testEditionUsesTheDeviceCredentialAndNeverThePublicRoutes() throws Exception {
        String base = "http://127.0.0.1:" + server.getAddress().getPort(); String[] abi = {"arm64-v8a"};
        assertEquals(401, assertThrows(NexusException.class, () -> new NexusReleases(base, () -> null).published("tech.elonext.ai.homologacao", 36, abi, true)).status); assertTrue(seen.isEmpty(), "sem credencial, nem pergunta");
        NexusReleases t = new NexusReleases(base, () -> "nx"); NexusUpdate u = t.published("tech.elonext.ai.homologacao", 36, abi, true).get(0); assertEquals(2001, u.versionCode);
        ByteArrayOutputStream o = new ByteArrayOutputStream(); assertTrue(t.write(t.plan(u, installed), installed, cache, o, null)); assertArrayEquals(file, o.toByteArray());
        assertTrue(seen.stream().allMatch(s -> s.startsWith("/v1/updates") && s.endsWith(" Bearer nx")), seen.toString());
    }
    @Test void continuesAfterStopAndClearsLeftovers() throws Exception {
        assertTrue(cache.mkdirs()); Files.write(cache.toPath().resolve("de-outra-versao"), new byte[9]); NexusReleases.Plan p = r.plan(list(false).get(0), installed);
        assertFalse(r.write(p, installed, cache, new ByteArrayOutputStream(), (n, t) -> n < 2 * PART)); assertEquals(2, cache.list().length); ranges.clear();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); assertTrue(r.write(p, installed, cache, o, null)); assertArrayEquals(file, o.toByteArray()); assertEquals(Collections.singletonList("5"), ranges);
    }
    @Test void refusesTamperedOrWithdrawn() throws Exception {
        NexusReleases.Plan p = r.plan(list(false).get(0), installed); served = file.clone(); served[4 * PART] ^= 1; assertTrue(assertThrows(IOException.class, () -> r.write(p, installed, cache, new ByteArrayOutputStream(), null)).getMessage().contains("não confere"));
        served = file; failAt = 5; assertEquals(404, assertThrows(NexusException.class, () -> r.write(p, installed, cache, new ByteArrayOutputStream(), null)).status);
    }
    @Test void withoutTheListEverythingIsDownloadedAndChecked() throws Exception {
        noList = true; NexusReleases.Plan p = r.plan(list(false).get(0), installed); assertEquals(file.length, p.bytes); ByteArrayOutputStream o = new ByteArrayOutputStream(); assertTrue(r.write(p, installed, cache, o, null)); assertArrayEquals(file, o.toByteArray());
        served = file.clone(); served[0] ^= 1; assertThrows(IOException.class, () -> r.write(p, installed, cache, new ByteArrayOutputStream(), null));
    }
}
