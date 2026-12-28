package tech.elonext.ai.nexus;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.nexus.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The phone's code against the NEXUS central itself (its worker, run locally from the repository, with the outside
 * network simulated). Off unless {@code -Delx.nexus=http://127.0.0.1:8787}; docs/app/NEXUS.md says how to start it.
 */
@EnabledIfSystemProperty(named = "elx.nexus", matches = "http.+")
class NexusLiveTest {
    static final String URL = System.getProperty("elx.nexus");
    static final class Tokens implements NexusClient.TokenStore { String t; @Override public String load() { return t; } @Override public void save(String s) { t = s; } }
    @TempDir Path dir;
    final Tokens ta = new Tokens(), tb = new Tokens();

    static String control(String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(URL + "/_ctl").toURL().openConnection();
        c.setDoOutput(true); c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
    NexusClient client(Tokens t, String cache) { return new NexusClient(URL, t, new AnswerCache(dir.resolve(cache).toFile(), 1 << 20), System::currentTimeMillis); }
    @BeforeEach void calm() throws IOException { control("{\"slow\":0,\"down\":false}"); }

    @Test void registerAskSyncLinkAndErase() throws IOException {
        NexusClient a = client(ta, "a");
        assertFalse(a.ready());
        NexusException no = assertThrows(NexusException.class, () -> a.register("0.16.0", "POCO", "convite-errado", null));
        assertEquals(403, no.status); assertNull(ta.t);
        a.register("0.16.0", "POCO", "convite-de-teste", null);
        assertTrue(ta.t.startsWith("nxd_"));

        Intelligence phone = NexusSyncTest.phone();
        phone.setCentral(new CentralChain(new NexusCentral(a, () -> true)));
        String got = NexusSyncTest.say(phone, "O que é a ponte Zelandir?");
        assertTrue(got.contains("1932"), got);
        control("{\"down\":true}");
        assertTrue(NexusSyncTest.say(phone, "O que é a ponte Zelandir?").contains("1932"), "guardado no aparelho");
        control("{\"down\":false}");

        // Contested: it goes for review there and leaves the phone here.
        Intelligence asker = NexusSyncTest.phone();
        asker.setCentral(new CentralChain(new NexusCentral(a, () -> true)));
        Response r = asker.handle(Request.text("O que é a ponte Zelandir?"), null);
        Intelligence.Contest c = asker.contestable(r.requestId);
        assertNotNull(c, r.text);
        a.feedback(c.ref, "wrong", c.question, c.text);
        asker.contested(r.requestId);
        Response again = asker.handle(Request.text("O que é a ponte Zelandir?"), null);
        assertFalse(again.text.contains("1932") && !again.text.startsWith("Atenção") && !again.text.startsWith("Não tenho certeza"), again.text);

        phone.notes().write("nota do celular"); phone.reminders.create("consulta", NexusSyncTest.NOW + 9_000_000L, "voz");
        assertEquals(2, new NexusSync(phone).run(a::sync, NexusSyncTest.ALL, () -> false).sent);
        assertTrue(new NexusSync(phone).run(a::sync, NexusSyncTest.ALL, () -> false).nothing());

        // The second phone enters the same account with the code shown by the first one.
        String code = post("/v1/devices/link", ta.t);
        NexusClient b = client(tb, "b"); Intelligence other = NexusSyncTest.phone();
        b.register("0.16.0", "Outro", null, code.replaceAll(".*\"code\":\"([^\"]+)\".*", "$1"));
        assertEquals(2, new NexusSync(other).run(b::sync, NexusSyncTest.ALL, () -> false).received);
        other.notes().edit(other.notes().all().get(0).id, "nota mudada");
        new NexusSync(other).run(b::sync, NexusSyncTest.ALL, () -> false);
        new NexusSync(phone).run(a::sync, NexusSyncTest.ALL, () -> false);
        assertEquals(Collections.singletonList("nota mudada"), NexusSyncTest.notes(phone));

        a.deleteAccount();
        assertNull(ta.t);
        assertThrows(NexusException.class, () -> b.sync(0, null)); assertNull(tb.t, "credencial retirada: o aparelho a esquece");
        assertEquals(1, phone.notes().all().size(), "apagar a conta não apaga o que está no celular");
    }

    @Test void cancelDoesNotWaitForTheNetwork() throws Exception {
        NexusClient a = client(ta, "a"); a.register("0.16.0", "POCO", "convite-de-teste", null);
        Intelligence phone = NexusSyncTest.phone(); phone.setCentral(new NexusCentral(a, () -> true));
        control("{\"slow\":6000}");
        new Timer(true).schedule(new TimerTask() { @Override public void run() { phone.cancel(); } }, 700);
        long t = System.nanoTime(); String said = NexusSyncTest.say(phone, "Quando foi aberta a ponte Zelandir?");
        assertEquals("Cancelado.", said); assertTrue((System.nanoTime() - t) / 1_000_000 < 2000);
    }

    @Test void nothingPersonalLeavesInAQuestion() throws Exception {
        NexusClient a = client(ta, "a"); a.register("0.16.0", "POCO", "convite-de-teste", null);
        Intelligence phone = NexusSyncTest.phone(); phone.setCentral(new NexusCentral(a, () -> true));
        control("{}");
        NexusSyncTest.say(phone, "O que é o cadastro 123.456.789-09 da zorvane?"); NexusSyncTest.say(phone, "abre o whatsapp"); NexusSyncTest.say(phone, "lembra que minha vó se chama Rosa");
        assertEquals("[]", control("{}"), "nenhum pedido saiu");
    }

    private static String post(String path, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(URL + path).toURL().openConnection();
        c.setRequestMethod("POST"); c.setRequestProperty("Authorization", "Bearer " + token); c.setRequestProperty("Content-Type", "application/json"); c.setDoOutput(true); c.getOutputStream().write("{}".getBytes(StandardCharsets.UTF_8));
        return new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
