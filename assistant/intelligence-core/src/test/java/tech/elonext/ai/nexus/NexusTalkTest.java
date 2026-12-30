package tech.elonext.ai.nexus;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import org.junit.jupiter.api.*;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.CentralSource;
import tech.elonext.nexus.NexusClient;
import static org.junit.jupiter.api.Assertions.*;

/** Conversa, tradução, reescrita e imagem pela NEXUS, contra um servidor HTTP de verdade com as respostas do contrato. */
class NexusTalkTest {
    private HttpServer server;
    private final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
    private final List<IOException> refused = new ArrayList<>();
    private volatile int status = 200;
    private volatile String reply = "";
    private String token = "nxd_teste";
    private boolean on = true;
    private Intelligence ai;
    private NexusCentral central;

    @BeforeEach void up() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/ask", x -> {
            bodies.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = reply.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", status == 200 ? "application/json" : "application/problem+json");
            x.sendResponseHeaders(status, b.length);
            try (OutputStream o = x.getResponseBody()) { o.write(b); }
        });
        server.start();
        NexusClient.TokenStore store = new NexusClient.TokenStore() { @Override public String load() { return token; } @Override public void save(String v) { token = v; } };
        central = new NexusCentral(new NexusClient("http://127.0.0.1:" + server.getAddress().getPort(), store, null, () -> 1_798_000_000_000L).timeouts(1000, 3000), () -> on, refused::add);
        ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setCentral(new CentralChain(central));
    }
    @AfterEach void down() { server.stop(0); }

    private Response say(String text) { return ai.handle(Request.text(text), new Intelligence.Sink() { }); }

    private static String model(String text, String notice) {
        return "{\"id\":\"an_1\",\"kind\":\"answer\",\"text\":\"" + text + "\",\"language\":\"pt\",\"route\":\"model\",\"confidence\":" + (notice.isEmpty() ? "0.7" : "0.4")
            + ",\"verified\":false,\"direct\":false,\"citations\":[],\"learned\":false,\"model\":\"m\",\"latency_ms\":9" + (notice.isEmpty() ? "" : ",\"notice\":\"" + notice + "\"") + "}";
    }
    private static final String NOTHING = "{\"id\":\"an_2\",\"kind\":\"unavailable\",\"text\":\"Não encontrei isso em uma fonte confiável.\",\"language\":\"pt\",\"route\":\"none\",\"confidence\":0,\"verified\":false,\"direct\":false,\"citations\":[],\"learned\":false,\"latency_ms\":9,\"notice\":\"not_found\"}";

    @Test void conversationIsShownAsItCame() {
        reply = model("Mudança mexe mesmo. O que mais estranhou?", "");
        Response r = say("mudei de cidade faz pouco e ainda acho tudo estranho por aqui");
        assertEquals("Mudança mexe mesmo. O que mais estranhou?", r.text);
        assertEquals(Response.Route.GENERATIVE, r.route);
        assertEquals(1, bodies.size()); assertFalse(bodies.get(0).contains("history"), bodies.get(0));
    }

    /** Um servidor que escreve aos poucos, como /v1/ask/stream. */
    private void streaming(String... events) {
        server.createContext("/v1/ask/stream", x -> {
            bodies.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            x.getResponseHeaders().add("Content-Type", "text/event-stream");
            x.sendResponseHeaders(200, 0);
            try (OutputStream o = x.getResponseBody()) { for (String e : events) { o.write((e + "\n\n").getBytes(StandardCharsets.UTF_8)); o.flush(); } }
        });
    }
    private Response shown(String text, List<String> drafts) {
        return ai.handle(Request.text(text), new Intelligence.Sink() { @Override public boolean drafts() { return true; } @Override public void draft(String w) { drafts.add(w); } });
    }

    @Test void theAnswerShowsWhileItIsWrittenAndTheFinalTextWins() {
        streaming("event: status\ndata: {\"text\":\"escrevendo\"}", "event: delta\ndata: {\"text\":\"**Ondas** \"}", "event: delta\ndata: {\"text\":\"vêm.\"}",
            "event: replace\ndata: {\"text\":\"\"}", "event: delta\ndata: {\"text\":\"Ondas vão.\"}", "event: done\ndata: " + model("Ondas vão.", ""));
        List<String> drafts = Collections.synchronizedList(new ArrayList<>());
        assertEquals("Ondas vão.", shown("escreve um poema sobre o mar", drafts).text);
        assertEquals(Arrays.asList("Ondas", "Ondas vêm.", "", "Ondas vão."), drafts);
        assertEquals(1, bodies.size(), "um pedido só");
    }

    @Test void aBrokenStreamIsNotAnAnswer() {
        streaming("event: delta\ndata: {\"text\":\"Ondas vêm e\"}");
        List<String> drafts = Collections.synchronizedList(new ArrayList<>());
        Response r = shown("escreve um poema sobre o mar", drafts);
        assertEquals(Response.Route.REFUSE, r.route, r.text); assertFalse(r.text.contains("Ondas"), r.text);
        assertEquals(1, bodies.size(), "não pergunta de novo sozinho");
    }

    @Test void cancellingEndsTheWritingAtTheCentralToo() throws Exception {
        java.util.concurrent.CountDownLatch first = new java.util.concurrent.CountDownLatch(1), cut = new java.util.concurrent.CountDownLatch(1);
        server.createContext("/v1/ask/stream", x -> {
            x.getRequestBody().readAllBytes(); x.sendResponseHeaders(200, 0);
            try (OutputStream o = x.getResponseBody()) {
                for (int i = 0; i < 200; i++) { o.write("event: delta\ndata: {\"text\":\"onda \"}\n\n".getBytes(StandardCharsets.UTF_8)); o.flush(); first.countDown(); Thread.sleep(20); }
            } catch (IOException e) { cut.countDown(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        List<String> drafts = Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.FutureTask<Response> f = new java.util.concurrent.FutureTask<>(() -> shown("escreve um poema sobre o mar", drafts));
        new Thread(f).start();
        assertTrue(first.await(5, java.util.concurrent.TimeUnit.SECONDS));
        ai.cancel();
        Response r = f.get(3, java.util.concurrent.TimeUnit.SECONDS); int seen = drafts.size();
        assertEquals("Cancelado.", r.text);
        assertTrue(cut.await(3, java.util.concurrent.TimeUnit.SECONDS), "a central parou de escrever");
        Thread.sleep(100); assertEquals(seen, drafts.size(), "nada aparece depois do cancelamento");
        assertTrue(central.ready(), "cancelar não é falha da central");
    }

    @Test void conversationGoesOnFromWhatWasSaid() {
        reply = model("Que cidade é essa?", "");
        say("mudei de cidade faz pouco e ainda acho tudo estranho por aqui");
        reply = model("Entendo.", "");
        say("estou achando os vizinhos muito quietos por aqui também");
        assertTrue(bodies.get(1).contains("history") && bodies.get(1).contains("Que cidade"), bodies.get(1));
        say("escreve um poema sobre o mar");
        assertFalse(bodies.get(2).contains("history"), bodies.get(2));
    }

    @Test void translationAndRewritingAreShownAsTheyCame() {
        reply = model("Good morning, how are you?", "");
        assertEquals("Good morning, how are you?", say("traduz para o inglês: bom dia, como vai você?").text);
        assertTrue(bodies.get(0).contains("bom dia, como vai você?"), bodies.get(0));
        reply = model("Você poderia me enviar o relatório ainda hoje?", "");
        assertEquals("Você poderia me enviar o relatório ainda hoje?", say("reescreve de forma mais educada: me manda logo esse relatório hoje").text);
        reply = model("Ondas vêm, ondas vão.", "");
        assertEquals("Ondas vêm, ondas vão.", say("escreve um poema sobre o mar").text);
        assertEquals(3, bodies.size());
        assertFalse(String.join("", bodies).contains("history"), bodies.toString());
    }

    @Test void aFactWithoutSourceSaysSoAndIsNotLearned() {
        reply = model("A ponte Zelandir foi aberta em 1932.", "unsourced");
        Response r = say("Quando foi aberta a ponte Zelandir?");
        assertEquals("Sem fonte conferida: A ponte Zelandir foi aberta em 1932.", r.text);
        assertTrue(r.sources.isEmpty());
        assertEquals("an_1", ai.contestable(r.requestId).ref);
        on = false;
        assertFalse(say("Quando foi aberta a ponte Zelandir?").text.contains("1932"));
    }

    @Test void unavailableIsNeverAnAnswer() {
        reply = NOTHING;
        Response r = say("Quando foi aberta a ponte Zelandir?");
        assertEquals(Response.Route.REFUSE, r.route); assertTrue(r.text.contains("não encontrou uma resposta confiável"), r.text);
        r = say("escreve um poema sobre o mar");
        assertEquals(Response.Route.REFUSE, r.route); assertTrue(r.text.startsWith("A NEXUS não conseguiu fazer isso agora."), r.text);
        assertEquals(2, bodies.size(), "uma consulta por pedido");
    }

    @Test void aSuspendedAccountIsCalledSuspended() {
        status = 403; reply = "{\"title\":\"O acesso desta conta está suspenso. Fale com o suporte.\",\"status\":403,\"code\":\"forbidden\"}";
        String said = say("escreve um poema sobre o mar").text;
        assertTrue(said.contains("suspenso"), said); assertFalse(said.contains("senha") || said.contains("Conecte"), said);
        assertEquals(CentralSource.Reach.SUSPENDED, central.reach());
        assertEquals("nxd_teste", token, "a credencial não é apagada"); assertEquals(1, refused.size());
        status = 200; reply = model("Ondas vêm.", "");
        assertEquals("Ondas vêm.", say("escreve um poema sobre o mar").text);
        assertEquals(CentralSource.Reach.READY, central.reach());
        status = 403; reply = "{\"title\":\"Use o aplicativo oficial.\",\"status\":403,\"code\":\"forbidden\"}";
        assertFalse(say("escreve um poema sobre o céu").text.contains("suspenso"));
    }

    @Test void withoutAnAccountItSaysWhatIsMissing() {
        on = false;
        for (String s : new String[] {"escreve um poema sobre o mar", "traduz para o inglês: bom dia, como vai você?"}) {
            Response r = say(s);
            assertTrue(r.text.contains("NEXUS") && r.text.contains("Conecte"), r.text); assertEquals(Collections.singletonList("nexus"), r.tools);
        }
        assertTrue(bodies.isEmpty());
    }

    @Test void aPersonalItemWaitsForAYesAndNeverLeaves() {
        reply = model("My e-mail is DADO1, write to me.", "");
        Response r = say("traduz para o inglês: meu e-mail é rosa@exemplo.com, me escreve");
        assertEquals(Response.Route.CLARIFY, r.route); assertTrue(r.text.contains("dado pessoal"), r.text); assertTrue(bodies.isEmpty());
        assertEquals("My e-mail is rosa@exemplo.com, write to me.", say("sim").text);
        assertEquals(1, bodies.size()); assertFalse(bodies.get(0).contains("rosa@"), bodies.get(0));
        say("traduz para o inglês: meu e-mail é rosa@exemplo.com, me escreve");
        assertTrue(say("não").text.contains("ficou só no celular"));
        assertEquals(1, bodies.size());
        say("traduz para o inglês: meu e-mail é rosa@exemplo.com, me escreve");
        assertEquals("My e-mail is rosa@exemplo.com, write to me.", say("confirmo").text);
        assertEquals(2, bodies.size()); assertFalse(bodies.get(1).contains("rosa@"), bodies.get(1));
    }

    @Test void onlyWhatWasSaidToTheCentralGoesAsHistoryAndOnlyWhenNeeded() {
        say("lembra que minha vó se chama Rosa");
        reply = model("Ondas vêm, ondas vão.", "");
        say("escreve um poema sobre o mar");
        Response shorter = say("deixa mais curto");
        assertEquals(2, bodies.size(), shorter.toString());
        String last = bodies.get(bodies.size() - 1);
        assertTrue(last.contains("history") && last.contains("poema sobre o mar") && last.contains("Ondas vêm, ondas vão."), last);
        assertFalse(String.join("", bodies).contains("Rosa"), bodies.toString());
        ai.newConversation();
        say("deixa mais curto");
        assertEquals(2, bodies.size(), "sem texto anterior não há o que encurtar");
        say("continua essa ideia de antes por favor");
        assertFalse(bodies.get(bodies.size() - 1).contains("history") && bodies.size() > 2, bodies.toString());
    }

    @Test void theImageGoesInTheContractShape() throws IOException {
        reply = model("Uma caneca azul sobre a mesa.", "");
        CentralSource.Answer a = central.look("O que é isto na foto?", "/9j/AAAA");
        assertEquals("Uma caneca azul sobre a mesa.", a.text); assertEquals("free", a.doubt);
        assertTrue(bodies.get(0).contains("\"attachments\":[{\"type\":\"image\",\"mime\":\"image/jpeg\",\"data\":\"/9j/AAAA\"}]"), bodies.get(0));
    }
}
