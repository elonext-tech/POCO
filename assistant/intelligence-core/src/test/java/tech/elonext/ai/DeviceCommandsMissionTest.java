package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static tech.elonext.ai.PhoneActionsTest.p;

/**
 * Everyday phone requests that used to fall to "Ainda não sei fazer isso no celular": switches Android does not let an
 * app flip (the right panel opens, with one sentence saying why), playing whatever the player has, and a message to a
 * contact with its text, which still waits for "confirmo".
 */
class DeviceCommandsMissionTest {
    static final class Phone implements DeviceCommands.Executor {
        final List<String> ran = Collections.synchronizedList(new ArrayList<>());
        @Override public Map<String, String> launchableApps() { return PhoneActionsTest.phone(); }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
            ran.add(c.kind + (pkg == null ? "" : ":" + pkg) + (c.arg("panel") == null ? "" : ":" + c.arg("panel")) + (c.arg("state") == null ? "" : ":" + c.arg("state"))
                + (c.arg("action") == null ? "" : ":" + c.arg("action")) + (c.arg("name") == null ? "" : ":" + c.arg("name")) + (c.arg("text") == null ? "" : ":" + c.arg("text")));
            return new DeviceCommands.Result(true, c.arg("note") != null ? c.arg("note") : "ok");
        }
    }

    final AtomicLong now = new AtomicLong(1_700_000_000_000L);
    final Phone fx = new Phone();
    final Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
    { ai.setDeviceExecutor(fx); }
    Response say(String s) { return ai.handle(Request.text(s), null); }

    static void panel(String panel, String state, String... said) {
        for (String s : said) {
            DeviceCommands.Command c = p(s);
            assertNotNull(c, s);
            assertEquals(Kind.SETTINGS, c.kind, s);
            assertEquals(panel, c.arg("panel"), s);
            assertEquals(state, c.arg("state"), s);
            assertFalse(c.sensitive, s);
            assertTrue(c.arg("note") != null && c.arg("note").contains("Android"), s + " -> " + c.arg("note"));
        }
    }

    @Test void switchesAndroidKeepsForThePersonOpenTheirPanel() {
        panel("wifi", "on", "liga o wifi", "liga o wi-fi", "ativa o wifi", "liga o wifi por favor", "você pode ligar o wifi?");
        panel("wifi", "off", "desliga o wifi", "desativa o wi-fi");
        panel("bluetooth", "on", "liga o bluetooth", "ativa o bluetooth");
        panel("bluetooth", "off", "desliga o bluetooth");
        panel("internet", "on", "liga os dados móveis", "liga a internet", "ativa os dados móveis", "liga os dados");
        panel("internet", "off", "desliga os dados móveis", "desliga a internet");
        panel("modo avião", "on", "liga o modo avião", "ativa o modo avião", "coloca no modo avião");
        panel("modo avião", "off", "desliga o modo avião", "tira do modo avião", "sai do modo avião");
        assertTrue(p("liga o wifi").describe().contains("Wi-Fi"), p("liga o wifi").describe());
        // The settings screens themselves still open as before.
        assertEquals("wifi", p("abre as configurações de wifi").arg("panel"));
        assertNull(p("abre as configurações de wifi").arg("state"));
        for (String s : Arrays.asList("o wifi caiu", "a internet tá lenta", "o que é bluetooth", "liga pra internet", "modo avião é seguro"))
            { DeviceCommands.Command c = p(s); assertTrue(c == null || c.kind != Kind.SETTINGS, s); }
    }

    @Test void playSomethingResumesThePlayer() {
        for (String s : Arrays.asList("toca uma música", "coloca uma música", "toca música", "solta o som", "toca um som", "põe uma música", "bota uma música")) {
            DeviceCommands.Command c = p(s);
            assertNotNull(c, s); assertEquals(Kind.MEDIA, c.kind, s); assertEquals("play", c.arg("action"), s);
        }
        assertNull(p("toque uma música do Caetano"));   // no app said: stays without a command
        assertEquals(Kind.MEDIA_SEARCH, p("toca uma música no spotify").kind);
    }

    @Test void shortNamesOfPhoneThings() {
        for (String[] w : new String[][] {{"liga o gps", "localização", "on"}, {"desliga o GPS", "localização", "off"}, {"ativa a localização", "localização", "on"}, {"liga o bt", "bluetooth", "on"}}) {
            DeviceCommands.Command c = p(w[0]);
            assertNotNull(c, w[0]); assertEquals(Kind.SETTINGS, c.kind, w[0]);
            assertEquals(w[1], c.arg("panel"), w[0]); assertEquals(w[2], c.arg("state"), w[0]);
        }
        for (String s : Arrays.asList("lê meus sms", "tem sms novo", "mostra meus últimos SMS")) {
            DeviceCommands.Command c = p(s);
            assertNotNull(c, s); assertEquals(Kind.NOTICES, c.kind, s); assertEquals("true", c.arg("messages"), s);
        }
        DeviceCommands.Command c = p("manda um sms pra Ana dizendo cheguei");
        assertEquals(Kind.CONTACT, c.kind); assertEquals("cheguei", c.arg("text")); assertTrue(c.sensitive);
    }

    @Test void aMessageToAContactCarriesItsText() {
        for (String s : Arrays.asList("manda mensagem pra Ana dizendo que chego às 8", "manda uma mensagem para a Ana dizendo que chego às 8", "envia mensagem pra Ana falando que chego às 8")) {
            DeviceCommands.Command c = p(s);
            assertNotNull(c, s); assertEquals(Kind.CONTACT, c.kind, s);
            assertEquals("sms", c.arg("action"), s); assertEquals("ana", c.arg("name"), s);
            assertEquals("chego as 8", c.arg("text"), s);
            assertTrue(c.sensitive, s);
            assertEquals("chego às 8", DeviceCommands.asTyped(c, s).arg("text"), s);
        }
        assertEquals("chego às oito", DeviceCommands.asTyped(p("manda mensagem pra Ana dizendo que chego às oito"), "manda mensagem pra Ana dizendo que chego às oito").arg("text"));
        assertEquals("Chego às 8, tá?", DeviceCommands.asTyped(p("manda mensagem pra Ana dizendo Chego às 8, tá?"), "manda mensagem pra Ana dizendo Chego às 8, tá?").arg("text"));
        assertEquals("joao pedro", p("manda mensagem para o João Pedro avisando que a reunião mudou").arg("name"));
        assertNull(p("manda mensagem pra mim dizendo oi"));
        assertNull(p("manda mensagem pra Ana").arg("text"));
        DeviceCommands.Command c = p("manda mensagem pra Ana dizendo que chego às 8");
        assertTrue(c.describe().contains("chego as 8"), c.describe());
    }

    @Test void theWholePathOpensThePanelPlaysAndAsksBeforeTheMessage() {
        String[][] all = {{"liga o wifi", "SETTINGS:wifi:on"}, {"desliga o wifi", "SETTINGS:wifi:off"}, {"liga o bluetooth", "SETTINGS:bluetooth:on"},
            {"liga os dados móveis", "SETTINGS:internet:on"}, {"liga a internet", "SETTINGS:internet:on"}, {"liga o modo avião", "SETTINGS:modo avião:on"},
            {"toca uma música", "MEDIA:play"}, {"coloca uma música", "MEDIA:play"}, {"toca música", "MEDIA:play"}, {"solta o som", "MEDIA:play"}};
        for (String[] c : all) {
            fx.ran.clear();
            Response r = say(c[0]);
            assertEquals(Response.Route.TOOL, r.route, c[0] + " -> " + r.text);
            assertEquals(Collections.singletonList(c[1]), fx.ran, c[0] + " -> " + r.text);
        }
        fx.ran.clear();
        Response r = say("liga o wifi");
        assertTrue(r.text.contains("Android") && r.text.length() < 160, r.text);

        fx.ran.clear();
        r = say("manda mensagem pra Ana dizendo que chego às 8");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(r.text.contains("Confirma") && r.text.contains("chego às 8"), r.text);
        assertEquals(Collections.emptyList(), fx.ran);   // nothing sent or opened before "confirmo"
        say("confirmo");
        assertEquals(Collections.singletonList("CONTACT:sms:ana:chego às 8"), fx.ran);
        // Free text with "e" in it is the message, not a second step.
        fx.ran.clear();
        r = say("manda mensagem pra Ana dizendo que chego às 8 e levo o bolo");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(r.text.contains("chego às 8 e levo o bolo"), r.text);
        say("confirmo");
        assertEquals(Collections.singletonList("CONTACT:sms:ana:chego às 8 e levo o bolo"), fx.ran);
    }
}
