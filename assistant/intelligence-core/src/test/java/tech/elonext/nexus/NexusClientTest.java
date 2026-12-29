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
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** O cliente contra um servidor HTTP de verdade, com os mesmos exemplos do contrato que a central valida. */
class NexusClientTest {
    @TempDir Path dir;
    HttpServer server;
    final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger calls = new AtomicInteger();
    final Map<String, String> store = new ConcurrentHashMap<>();
    volatile HttpHandler handler;
    long clock = 1_800_000_000_000L;

    @BeforeEach void up() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", x -> { calls.incrementAndGet(); bodies.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); handler.handle(x); });
        server.start();
        store.put("token", "nxd_teste");
    }
    @AfterEach void down() { server.stop(0); }

    static void send(HttpExchange x, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", type); x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length); try (OutputStream o = x.getResponseBody()) { o.write(b); }
    }
    static String fixture(String n) throws IOException { return new String(Files.readAllBytes(Paths.get(System.getProperty("fixtures"), n + ".json")), StandardCharsets.UTF_8); }
    NexusClient client() {
        NexusClient.TokenStore t = new NexusClient.TokenStore() { @Override public String load() { return store.get("token"); } @Override public void save(String v) { if (v == null) store.remove("token"); else store.put("token", v); } };
        return new NexusClient("http://127.0.0.1:" + server.getAddress().getPort(), t, new AnswerCache(dir.toFile(), 200_000), () -> clock).timeouts(500, 1500);
    }

    @Test void readsTheContractExamples() throws Exception {
        handler = x -> send(x, 200, "application/json", fixture("ask-knowledge"));
        NexusAnswer a = client().ask(new NexusQuestion("o que é fotossíntese?"), null);
        assertTrue(a.answered()); assertTrue(a.verified); assertTrue(a.direct);
        assertEquals("Wikipédia", a.citations.get(0).source); assertEquals("CC BY-SA 4.0", a.citations.get(0).license); assertEquals("2026-10-02", a.citations.get(0).date);
        handler = x -> send(x, 200, "application/json", fixture("ask-command"));
        NexusAnswer c = client().ask(new NexusQuestion("alarme 7:30"), null);
        assertEquals("set_alarm", c.command); assertEquals("07:30", c.commandArgs.get("time")); assertFalse(c.confirm);
        handler = x -> send(x, 200, "application/json", fixture("ask-unavailable"));
        assertFalse(client().ask(new NexusQuestion("xyz"), null).answered());
    }
    @Test void verifiedAnswerIsKeptForOfflineUse() throws Exception {
        handler = x -> send(x, 200, "application/json", fixture("ask-knowledge"));
        client().ask(new NexusQuestion("O que é fotossíntese?"), null);
        server.stop(0);
        NexusAnswer a = client().ask(new NexusQuestion("o que é fotossíntese"), null);
        assertTrue(a.fromDevice); assertTrue(a.text.startsWith("A fotossíntese"));
        clock += 40L * 86_400_000;
        assertThrows(IOException.class, () -> client().ask(new NexusQuestion("o que é fotossíntese"), null));
    }
    @Test void wrongAnswerLeavesTheDeviceAndGoesToReview() throws Exception {
        handler = x -> send(x, 200, "application/json", x.getRequestURI().getPath().equals("/v1/feedback") ? "{\"accepted\":true}" : fixture("ask-knowledge"));
        NexusClient c = client(); NexusAnswer a = c.ask(new NexusQuestion("O que é fotossíntese?"), null); assertEquals(1, dir.toFile().list().length);
        c.feedback(a.id, "wrong", "o que é fotossíntese", a.text); assertEquals(0, dir.toFile().list().length);
        assertTrue(bodies.get(1).contains("\"question\":\"o que é fotossíntese\"")); c.feedback(a.id, "good"); assertFalse(bodies.get(2).contains("question"));
    }
    @Test void asksForTheNewerVersionAndSaysNothingWhenUpToDate() throws Exception {
        String[] asked = new String[1];
        handler = x -> { asked[0] = x.getRequestURI().toString(); send(x, 200, "application/json", "{\"update\":{\"version_code\":1900,\"version_name\":\"0.19.0\",\"size\":31000000,\"sha256\":\"ab\"}}"); };
        assertEquals("0.19.0", client().update(1800, 35, "arm64-v8a").get("version_name"));
        assertEquals("/v1/updates?platform=android&version_code=1800&sdk=35&abi=arm64-v8a", asked[0]);
        handler = x -> send(x, 200, "application/json", "{\"update\":null}");
        assertTrue(client().update(1900, 35, "arm64-v8a").isEmpty());
    }
    @Test void privateQuestionsAreNotKept() throws Exception {
        handler = x -> send(x, 200, "application/json", fixture("ask-knowledge").replace("\"verified\":true", "\"verified\":false"));
        client().ask(new NexusQuestion("pergunta"), null);
        assertEquals(0, dir.toFile().list().length);
    }
    @Test void streamsPiecesAndReplaces() throws Exception {
        handler = x -> send(x, 200, "text/event-stream", "event: status\ndata: {\"text\":\"pesquisando\"}\n\nevent: delta\ndata: {\"text\":\"errado\"}\n\nevent: replace\ndata: {\"text\":\"\"}\n\nevent: delta\ndata: {\"text\":\"ação\"}\n\nevent: done\ndata: " + fixture("ask-knowledge").trim() + "\n\n");
        StringBuilder b = new StringBuilder(); List<String> status = new ArrayList<>();
        NexusAnswer a = client().ask(new NexusQuestion("x"), new NexusClient.Listener() { @Override public void status(String s) { status.add(s); } @Override public void piece(String s) { b.append(s); } @Override public void replace(String s) { b.setLength(0); b.append(s); } });
        assertEquals("ação", b.toString()); assertEquals(Collections.singletonList("pesquisando"), status); assertEquals("knowledge", a.route);
    }
    @Test void cutStreamIsAFailureNotAnAnswer() {
        handler = x -> send(x, 200, "text/event-stream", "event: delta\ndata: {\"text\":\"meia\"}\n\n");
        assertThrows(IOException.class, () -> client().ask(new NexusQuestion("x"), new NexusClient.Listener() { }));
    }
    @Test void cancelStopsAWaitingCall() throws Exception {
        CountDownLatch in = new CountDownLatch(1);
        handler = x -> { in.countDown(); try { Thread.sleep(1200); } catch (InterruptedException e) { return; } send(x, 200, "application/json", "{}"); };
        NexusClient c = client(); NexusQuestion q = new NexusQuestion("x");
        Future<?> f = Executors.newSingleThreadExecutor().submit(() -> c.ask(q, null));
        in.await(); long t = System.nanoTime(); q.cancel();
        ExecutionException e = assertThrows(ExecutionException.class, () -> f.get(1, TimeUnit.SECONDS)); assertTrue(e.getCause() instanceof InterruptedIOException, String.valueOf(e.getCause()));
        assertTrue(System.nanoTime() - t < 1_000_000_000L); assertTrue(c.ready(), "cancelar não é falha da central");
    }
    @Test void restsAfterFailuresAndObeysRetryAfter() {
        handler = x -> { x.getResponseHeaders().add("Retry-After", "30"); send(x, 429, "application/problem+json", fixture("problem")); };
        NexusClient c = client();
        NexusException e = assertThrows(NexusException.class, () -> c.ask(new NexusQuestion("x"), null)); assertEquals("rate_limited", e.code);
        assertFalse(c.ready()); int n = calls.get();
        assertThrows(IOException.class, () -> c.ask(new NexusQuestion("x"), null)); assertEquals(n, calls.get(), "em descanso não chama a rede");
        clock += 31_000; assertTrue(c.ready());
    }
    @Test void slowServerGivesUpInTime() {
        handler = x -> { try { Thread.sleep(3000); } catch (InterruptedException e) { return; } };
        long t = System.nanoTime(); assertThrows(IOException.class, () -> client().ask(new NexusQuestion("x"), null)); assertTrue(System.nanoTime() - t < 2_900_000_000L);
    }
    @Test void removedDeviceForgetsTheToken() {
        handler = x -> send(x, 401, "application/problem+json", "{\"title\":\"Entre novamente.\",\"status\":401,\"code\":\"unauthorized\"}");
        NexusClient c = client(); assertThrows(NexusException.class, () -> c.ask(new NexusQuestion("x"), null)); assertNull(store.get("token")); assertFalse(c.ready());
    }
    @Test void registersWithInvite() throws Exception {
        store.clear(); handler = x -> send(x, 200, "application/json", "{\"device_id\":\"dv_1\",\"account_id\":\"ac_1\",\"token\":\"nxd_novo\"}");
        NexusClient c = client(); assertFalse(c.ready()); c.register("0.13.3", "POCO", "convite", null); assertEquals("nxd_novo", store.get("token")); assertTrue(c.ready());
        assertTrue(bodies.get(0).contains("\"platform\":\"android\"")); assertTrue(bodies.get(0).contains("\"invite\":\"convite\"")); assertFalse(bodies.get(0).contains("link_code"));
    }
    @Test void googleLoginNeedsNoInviteAndProofGoesOnlyWhereItIsChecked() throws Exception {
        store.clear(); List<String> proofs = new ArrayList<>(); AtomicInteger made = new AtomicInteger();
        handler = x -> { proofs.add(x.getRequestURI().getPath() + " " + x.getRequestHeaders().getFirst("X-Firebase-AppCheck")); send(x, 200, "application/json", "{\"account_id\":\"ac_1\",\"token\":\"nxd_g\"}"); };
        NexusClient c = client().proof(() -> { made.incrementAndGet(); return "prova"; }); c.registerGoogle("0.17.0", "Galaxy", "login"); assertEquals("nxd_g", store.get("token"));
        assertTrue(bodies.get(0).contains("\"id_token\":\"login\"")); assertFalse(bodies.get(0).contains("invite")); c.linkGoogle("login"); c.capabilities();
        assertEquals(Arrays.asList("/v1/devices/register prova", "/v1/account/firebase null", "/v1/capabilities null"), proofs); assertEquals(1, made.get());
        handler = x -> send(x, 200, "application/json", "{\"token\":\"nxd_h\"}"); client().proof(() -> { throw new IllegalStateException("sem Play Services"); }).registerGoogle("1", "Moto", "login"); assertEquals("nxd_h", store.get("token"));
    }
    @Test void signOutRevokesThisDeviceAndAlwaysForgetsTheToken() throws Exception {
        List<String> seen = new ArrayList<>(); handler = x -> { seen.add(x.getRequestMethod() + " " + x.getRequestURI().getPath()); send(x, 200, "application/json", "{\"current\":\"dv_1\",\"items\":[]}"); };
        assertTrue(client().signOut()); assertEquals(Arrays.asList("GET /v1/devices", "DELETE /v1/devices/dv_1"), seen); assertNull(store.get("token"));
        store.put("token", "nxd_teste"); handler = x -> send(x, 503, "application/problem+json", "{}"); assertFalse(client().signOut()); assertNull(store.get("token"));
    }
    @Test void syncRepeatsSafely() throws Exception {
        AtomicInteger n = new AtomicInteger(); List<String> keys = new ArrayList<>();
        handler = x -> { keys.add(x.getRequestHeaders().getFirst("Idempotency-Key")); if (n.getAndIncrement() == 0) send(x, 503, "application/problem+json", "{\"title\":\"x\",\"status\":503,\"code\":\"unavailable\"}"); else send(x, 200, "application/json", "{\"rev\":7,\"more\":false,\"items\":[{\"collection\":\"note\",\"id\":\"a\",\"rev\":7,\"deleted\":false,\"data\":{\"text\":\"oi\"}}],\"conflicts\":[],\"rejected\":[]}"); };
        Map<String, Object> r = client().sync(3, Collections.singletonList(NexusClient.change("note", "a", 0, Collections.singletonMap("text", "oi"))));
        assertEquals(7L, ((Number) r.get("rev")).longValue()); assertEquals(2, keys.size()); assertNotNull(keys.get(0)); assertEquals(keys.get(0), keys.get(1));
    }
    @Test void consentUsesPatchThroughAHeader() throws Exception {
        List<String> seen = new ArrayList<>(); handler = x -> { seen.add(x.getRequestMethod() + " " + x.getRequestHeaders().getFirst("X-HTTP-Method-Override")); send(x, 200, "application/json", "{}"); };
        client().setConsent("share_default", true); assertEquals(Collections.singletonList("POST PATCH"), seen); assertEquals("{\"share_default\":true}", bodies.get(0));
    }
    @Test void refusesPlainHttpOutsideThisMachine() { assertThrows(IllegalArgumentException.class, () -> new NexusClient("http://exemplo.com", null, null, () -> 0)); }
    @Test void cacheStaysUnderTheLimit() {
        AnswerCache c = new AnswerCache(dir.toFile(), 20_000); char[] big = new char[3000]; Arrays.fill(big, 'x');
        for (int i = 0; i < 30; i++) c.put("p" + i, new String(big), Long.MAX_VALUE);
        assertTrue(c.size() <= 20_000); assertNotNull(c.get("p29", 0)); assertNull(c.get("p0", 0)); c.clear(); assertEquals(0, c.size());
    }
    @Test void jsonRoundTripAndLimits() throws Exception {
        String s = "{\"a\":[1,2.5,true,null,\"\\u00e7\\n\\\"\"],\"b\":{}}"; assertEquals("{\"a\":[1,2.5,true,null,\"ç\\n\\\"\"],\"b\":{}}", MiniJson.write(MiniJson.read(s)));
        for (String bad : new String[] {"{", "[1,]", "{\"a\" 1}", "tru", "\"\\x\"", "1 2", ""}) assertThrows(IOException.class, () -> MiniJson.read(bad), bad);
        StringBuilder deep = new StringBuilder(); for (int i = 0; i < 5000; i++) deep.append('['); assertThrows(IOException.class, () -> MiniJson.read(deep.toString()));
    }
}
