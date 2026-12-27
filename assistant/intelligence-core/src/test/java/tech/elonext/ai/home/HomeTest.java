package tech.elonext.ai.home;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.Snapshots;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Módulo 69 against a Home Assistant and an MQTT broker on loopback sockets, through the real core. */
class HomeTest {
    @TempDir File dir;
    private static final Snapshots.Sealer XOR = new Snapshots.Sealer() {   // stands for the Keystore: only shows that nothing is written in the clear
        @Override public byte[] seal(byte[] p) { byte[] o = p.clone(); for (int i = 0; i < o.length; i++) o[i] ^= 0x5a; return o; }
        @Override public byte[] open(byte[] p) { return seal(p); }
    };
    private FakeHomeAssistant ha;
    private HomeStore store;
    private HomeControl home;
    private Intelligence ai;

    @BeforeEach void start() throws Exception {
        ha = new FakeHomeAssistant();
        ha.add("light.sala", "Luz da sala", "Sala", "off");
        ha.add("light.cozinha", "Luz da cozinha", "Cozinha", "on");
        ha.add("light.teto_1", "Teto", "Quarto", "on");
        ha.add("switch.quarto", "Tomada do quarto", "Quarto", "on", "device_class", "outlet");
        ha.add("switch.cafe", "Cafeteira", "Cozinha", "off");
        ha.add("switch.rele", "Portão", null, "off");
        ha.add("fan.quarto", "Ventilador do quarto", "Quarto", "off");
        ha.add("climate.sala", "Ar da sala", "Sala", "cool", "temperature", 24);
        ha.add("lock.entrada", "Porta da entrada", "Entrada", "locked");
        ha.add("cover.garagem", "Garagem", null, "closed", "device_class", "garage");
        ha.add("scene.cinema", "Cinema", null, "unknown");
        ha.add("sensor.temperatura", "Temperatura", null, "21");
        store = new HomeStore(new File(dir, "casa.bin"), XOR);
        home = new HomeControl(store, 400, 150);
        ai = core(home);
    }
    @AfterEach void stop() { ha.close(); }

    private static Intelligence core(HomeControl h) {
        long[] now = {1_798_000_000_000L};
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now[0] += 1000, () -> ZoneId.of("America/Sao_Paulo"));
        if (h != null) ai.setHome(h);
        return ai;
    }

    private void setUp(boolean allow) throws Exception {
        store.setHomeAssistant(ha.address(), FakeHomeAssistant.TOKEN);
        store.setEnabled(true);
        HomeControl.Result r = home.refresh();
        assertTrue(r.ok, r.text);
        if (allow) for (HomeDevice d : store.devices()) store.allow(d.key(), true);
    }

    private Response say(String s) { return ai.handle(Request.text(s), null); }
    private void says(String expected, String s) { assertEquals(expected, say(s).text, s); }

    @Test void withoutAHouseTheAnswerSaysHowToSetItUp() {
        for (String s : Arrays.asList("acende a luz da sala", "desliga a tomada do quarto", "a luz da cozinha tá acesa?", "apaga todas as luzes", "abre o portão")) {
            says(HomeControl.SETUP, s);
            assertEquals(HomeControl.SETUP, core(null).handle(Request.text(s), null).text, s);
        }
        assertFalse(store.enabled(), "desligada por padrão");
        assertFalse(new File(dir, "casa.bin").exists());
    }

    @Test void theFourPhrasesOfTheOwnerReadTheHouseAfterwards() throws Exception {
        setUp(true);
        says("A luz da sala está acesa.", "acende a luz da sala");
        assertEquals("on", ha.state("light.sala"));
        says("A luz da sala já está acesa.", "IT, liga a luz da sala por favor");
        says("A tomada do quarto está desligada.", "desliga a tomada do quarto");
        Response r = say("a luz da cozinha tá acesa?");
        assertEquals("A luz da cozinha está acesa.", r.text);
        assertEquals("estado: on", r.engineStats);
        says("Pronto, as 3 luzes estão apagadas.", "apaga todas as luzes");
        says("A luz da cozinha está apagada.", "a luz da cozinha está acesa?");
        says("Nenhuma luz acesa.", "tem alguma luz acesa?");
        assertEquals("off", ha.state("light.teto_1"));
        assertEquals("off", ha.state("switch.cafe"), "tomadas e interruptores não entram em luzes");
    }

    @Test void roomsNamesClimateFanAndScenes() throws Exception {
        setUp(true);
        says("O teto está apagado.", "apaga a luz do quarto");       // the room comes from the area
        says("A cafeteira está ligada.", "liga a cafeteira");
        says("A cafeteira está ligada.", "a cafeteira tá ligada?");
        says("O ventilador do quarto está ligado.", "liga o ventilador do quarto");
        says("O ar da sala está ligado em 22 graus.", "coloca o ar da sala em 22 graus");
        assertTrue(ha.calls.contains("climate/set_temperature climate.sala 22"));
        says("A cena cinema foi ativada.", "ativa a cena cinema");
        Response r = say("acende a luz");
        assertEquals(Response.Route.CLARIFY, r.route);
        assertTrue(r.text.contains("Luz da sala, Luz da cozinha") || r.text.contains("Luz da cozinha, Luz da sala"), r.text);
        assertTrue(say("acende a luz da varanda").text.startsWith("Não encontrei"));
    }

    @Test void theStateIsWaitedForAndNeverAssumed() throws Exception {
        setUp(true);
        ha.delayMs = 150;
        says("A luz da sala está acesa.", "acende a luz da sala");
        ha.delayMs = 0;
        ha.stuck.add("light.cozinha");
        Response r = say("apaga a luz da cozinha");
        assertEquals("Mandei o pedido, mas não confirmei: a luz da cozinha continua acesa.", r.text);
        assertEquals(Response.Route.ERROR, r.route);
        r = say("apaga todas as luzes");
        assertEquals("Mandei o pedido, mas não confirmei: Luz da cozinha. As outras 2 estão apagadas.", r.text);
        ha.add("light.sala", "Luz da sala", "Sala", "unavailable");
        ha.stuck.add("light.sala");
        assertTrue(say("a luz da sala tá acesa?").text.startsWith("A luz da sala não está respondendo"));
        assertEquals("Mandei o pedido, mas a luz da sala não está respondendo, então não confirmei.", say("acende a luz da sala").text);
        ha.add("light.sala", "Luz da sala", "Sala", "off", "assumed_state", true);
        assertEquals("Mandei o pedido, mas a luz da sala não informa o estado, então não confirmei.", say("acende a luz da sala").text);
    }

    @Test void eachDeviceNeedsThePermission() throws Exception {
        setUp(false);
        Response r = say("acende a luz da sala");
        assertTrue(r.text.contains("ainda não me autorizou"), r.text);
        assertTrue(ha.calls.isEmpty());
        store.allow("ha:light.sala", true);
        says("A luz da sala está acesa.", "acende a luz da sala");
        says("A luz da sala está apagada.", "apaga todas as luzes");
        assertEquals("on", ha.state("light.cozinha"), "não autorizada: fica como está");
        home.refresh();
        assertTrue(store.devices().stream().anyMatch(d -> d.id.equals("light.sala") && d.allowed), "a atualização guarda a autorização");
        assertEquals(1, store.devices().stream().filter(d -> d.allowed).count());
    }

    @Test void gatesLocksAndGarageAskEveryTimeAndNeedThePhoneUnlocked() throws Exception {
        setUp(true);
        assertEquals(HomeDevice.Kind.GATE, store.devices().stream().filter(d -> d.id.equals("switch.rele")).findFirst().get().kind, "portão num relé comum");
        Response r = say("destranca a porta da entrada");
        assertEquals(Response.Route.CLARIFY, r.route);
        assertTrue(r.text.contains("confirmo"), r.text);
        assertTrue(ha.calls.isEmpty());
        says("A porta da entrada está destrancada.", "confirmo");
        say("abre o portão");
        say("que horas são?");
        say("confirmo");
        assertEquals("off", ha.state("switch.rele"), "outro assunto cancela o pedido");
        say("abre a garagem");
        says("A garagem está abrindo. Ainda não terminou.", "confirmo");
        home.setUnlocked(() -> false);
        say("tranca a porta da entrada");
        assertTrue(say("confirmo").text.contains("Desbloqueie"));
        assertEquals("unlocked", ha.state("lock.entrada"));
        assertEquals(Response.Route.CLARIFY, say("liga o portão").route, "pelo nome também pede confirmação");
        says("A porta da entrada está destrancada.", "a porta da entrada tá trancada?");
    }

    @Test void wrongKeyServerDownAndNotHomeAssistant() throws Exception {
        setUp(true);
        store.setHomeAssistant(ha.address(), "outra-chave");
        assertTrue(home.refresh().text.contains("recusou a chave"));
        assertTrue(say("acende a luz da sala").text.contains("recusou a chave"));
        store.setHomeAssistant(ha.address(), FakeHomeAssistant.TOKEN);
        ha.close();
        Response r = say("acende a luz da sala");
        assertTrue(r.text.startsWith("Não consegui falar com a central"), r.text);
        assertEquals(Response.Route.ERROR, r.route);
        try (ServerSocket silent = new ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> { try (java.net.Socket s = silent.accept()) { s.getInputStream().read(new byte[2000]); s.getOutputStream().write("SSH-2.0-x\r\n\r\n".getBytes()); } catch (IOException ignored) { } });
            t.setDaemon(true); t.start();
            store.setHomeAssistant("127.0.0.1:" + silent.getLocalPort(), "k");
            assertFalse(home.refresh().ok);
        }
        assertFalse(home.refresh().text.contains("127.0.0.1"));
    }

    @Test void theVaultHidesTheKeyAndErasingForgetsEverything() throws Exception {
        setUp(true);
        File f = new File(dir, "casa.bin");
        String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains(FakeHomeAssistant.TOKEN)); assertFalse(raw.contains("Luz da sala"));
        HomeStore again = new HomeStore(f, XOR);
        assertTrue(again.ready()); assertEquals(store.devices().size(), again.devices().size());
        assertThrows(HomeException.class, () -> store.setHomeAssistant("192.168.0.9", ""), "a chave não segue para outro endereço");
        assertThrows(HomeException.class, () -> store.setHomeAssistant("192.168.0.9", "abc\r\nX: y"));
        HomeStore closed = new HomeStore(f, new Snapshots.Sealer() {
            @Override public byte[] seal(byte[] p) throws Exception { throw new Exception(); }
            @Override public byte[] open(byte[] p) throws Exception { throw new Exception(); }
        });
        assertFalse(closed.ready()); assertTrue(f.exists());
        ai.eraseAllPersonalData("teste");
        assertFalse(f.exists());
        says(HomeControl.SETUP, "acende a luz da sala");
    }

    @Test void routinesCarryTheHouseButNeverALock() throws Exception {
        setUp(true);
        Response r = say("todo dia às 7h acende a luz da sala");
        assertTrue(r.text.startsWith("Criei a rotina 1"), r.text);
        assertTrue(Intelligence.backgroundSafe(ai.routines.stepsOf(ai.routines.list().get(0))));
        ai.setDeviceExecutor(new NoPhone());
        r = ai.runRoutine(ai.routines.list().get(0).id);
        assertTrue(r.text.contains("A luz da sala está acesa."), r.text);
        r = say("todo dia às 8h abre o portão");
        assertEquals(1, ai.routines.list().size(), r.text);
        assertTrue(ha.calls.stream().noneMatch(c -> c.contains("rele")));
        r = say("apaga a luz da sala e desliga a tomada do quarto");
        assertEquals("A luz da sala está apagada. A tomada do quarto está desligada.", r.text);
    }

    static final class NoPhone implements tech.elonext.ai.agent.DeviceCommands.Executor {
        @Override public Map<String, String> launchableApps() { return Collections.emptyMap(); }
        @Override public tech.elonext.ai.agent.DeviceCommands.Result execute(tech.elonext.ai.agent.DeviceCommands.Command c, String p) { throw new AssertionError("a casa não passa pelo Android: " + c.describe()); }
    }

    @Test void onlyPrivateAddressesWithoutTls() throws Exception {
        for (String ok : Arrays.asList("192.168.0.10", "10.0.0.2:8123", "http://172.20.1.1", "172.31.255.1", "[fd00::1]:8123", "http://[fe80::1]:8123", "127.0.0.1"))
            assertFalse(HomeAddress.http(ok).secure, ok);
        assertEquals("http://192.168.0.10:8123", HomeAddress.http("192.168.0.10").text(false));
        assertEquals("https://casa.exemplo.com:443/ha", HomeAddress.http("https://casa.exemplo.com/ha/").text(false));
        assertTrue(HomeAddress.http("casa.exemplo.com").secure);
        assertTrue(HomeAddress.http("8.8.8.8").secure);
        for (String bad : Arrays.asList("http://8.8.8.8", "http://casa.exemplo.com", "http://homeassistant.local:8123", "http://172.32.0.1", "http://192.168.0.10.evil.com", "http://user:pw@192.168.0.1", "ftp://192.168.0.1",
                "http://[::ffff:8.8.8.8]", "http://100.64.0.1", "http://0x7f.1", "http://192.168.0.300", "", "http://192.168.0.1:0"))
            assertThrows(HomeException.class, () -> HomeAddress.http(bad), bad);
        assertThrows(HomeException.class, () -> HomeAddress.mqtt("mqtt://broker.exemplo.com"));
        assertEquals("mqtts://broker.exemplo.com:8883", HomeAddress.mqtt("broker.exemplo.com").text(true));
    }

    // ------------------------------------------------------------------ MQTT

    @Test void mqttClientSpeaksTheProtocol() throws Exception {
        try (FakeBroker b = new FakeBroker()) {
            b.user = "dono"; b.password = "s3nha";
            HomeAddress at = HomeAddress.mqtt(b.address());
            assertEquals(4, assertThrows(MqttClient.Refused.class, () -> new MqttClient(at, "t", "dono", "errada".toCharArray(), 30, 2000, null)).code);
            java.util.concurrent.BlockingQueue<String> got = new java.util.concurrent.LinkedBlockingQueue<>();
            b.retain("casa/sala", "guardado");
            char[] big = new char[20_000]; Arrays.fill(big, 'x');
            try (MqttClient c = new MqttClient(at, "t", "dono", "s3nha".toCharArray(), 1, 2000, (t, p) -> got.add(t + "=" + new String(p, StandardCharsets.UTF_8)))) {
                c.subscribe("casa/+", "outra/#");
                assertEquals("casa/sala=guardado", got.poll(2, java.util.concurrent.TimeUnit.SECONDS));
                c.publish("casa/a", "um".getBytes(), 0, false);
                assertEquals("casa/a=um", got.poll(2, java.util.concurrent.TimeUnit.SECONDS));
                c.publish("outra/b/c", new String(big).getBytes(), 1, false);
                assertEquals(20_010, got.poll(2, java.util.concurrent.TimeUnit.SECONDS).length());
                assertTrue(c.ping());
                long before = b.log.stream().filter("PING"::equals).count();
                Thread.sleep(1300);   // idle: keeps itself alive
                assertTrue(b.log.stream().filter("PING"::equals).count() > before);
                assertTrue(c.connected());
                assertThrows(IOException.class, () -> c.publish("a/#", new byte[0], 0, false));
                assertThrows(MqttClient.Refused.class, () -> c.subscribe("proibido/x"));
                b.mute = true;
                assertThrows(IOException.class, () -> c.publish("casa/a", new byte[0], 1, false));
                assertFalse(c.connected(), "broker calado: a conexão termina");
            }
            assertTrue(b.log.contains("CONNECT dono clean=1 true"));
            assertTrue(b.log.contains("PUBACK"));
        }
    }

    @Test void mqttDevicesAreFoundOrderedAndConfirmed() throws Exception {
        try (FakeBroker b = new FakeBroker()) {
            b.retain("homeassistant/light/z1/config", "{\"name\":\"Luz da varanda\",\"~\":\"zigbee2mqtt/varanda\",\"cmd_t\":\"~/set\",\"stat_t\":\"~\",\"schema\":\"json\"}");
            b.retain("homeassistant/switch/t1/relay/config", "{\"name\":null,\"device\":{\"name\":\"Tomada da mesa\"},\"device_class\":\"outlet\",\"command_topic\":\"cmnd/mesa/POWER\",\"state_topic\":\"stat/mesa/POWER\"}");
            b.retain("homeassistant/switch/t2/config", "{\"name\":\"Luz do corredor\",\"command_topic\":\"corredor/set\"}");
            b.retain("homeassistant/switch/t3/config", "{\"name\":\"Luz do sótão\",\"command_topic\":\"sotao/set\",\"state_topic\":\"sotao/estado\"}");
            b.retain("homeassistant/sensor/s1/config", "{\"name\":\"Umidade\",\"state_topic\":\"x\"}");
            b.retain("homeassistant/light/ruim/config", "não é json");
            b.retain("zigbee2mqtt/varanda", "{\"state\":\"OFF\",\"brightness\":10}");
            b.retain("stat/mesa/POWER", "ON");
            b.retain("sotao/estado", "OFF");
            b.devices.put("zigbee2mqtt/varanda/set", "zigbee2mqtt/varanda");
            b.devices.put("cmnd/mesa/POWER", "stat/mesa/POWER");
            store.setMqtt(b.address(), "", "");
            store.setEnabled(true);
            assertTrue(home.refresh().ok);
            assertEquals(4, store.devices().size(), store.devices().toString());
            for (HomeDevice d : store.devices()) store.allow(d.key(), true);
            says("A luz da varanda está apagada.", "a luz da varanda tá acesa?");
            says("A luz da varanda está acesa.", "acende a luz da varanda");
            says("A tomada da mesa está desligada.", "desliga a tomada da mesa");
            says("Mandei o pedido, mas a luz do corredor não informa o estado, então não confirmei.", "acende a luz do corredor");
            says("A luz do corredor não informa o estado, então não sei como está.", "a luz do corredor tá acesa?");
            says("Mandei o pedido, mas não confirmei: a luz do sótão continua apagada.", "acende a luz do sótão");
            assertTrue(b.log.contains("PUBLISH cmnd/mesa/POWER OFF qos1"), b.log.toString());
        }
        String down = say("acende a luz da varanda").text;
        assertTrue(down.startsWith("Não consegui falar com a central"), down);
    }

    @Test void otherSentencesAreNotForTheHouse() throws Exception {
        setUp(true);
        tech.elonext.ai.language.Normalizer n = new tech.elonext.ai.language.Normalizer();
        for (String s : Arrays.asList("liga a lanterna", "apaga a luz do celular", "liga para a Ana", "ativa o alarme para as 7h", "liga o wifi", "abre o portal do aluno", "a conta de luz chegou",
                "o que é luz?", "liga o som", "acende a luz da sala quando eu chegar", "por que a luz da sala fica acesa?", "apaga a mensagem", "desliga o celular", "me lembra de apagar a luz da sala", "que cena linda")) {
            tech.elonext.ai.agent.DeviceCommands.Command c = tech.elonext.ai.agent.DeviceCommands.parse(n.normalize(s));
            assertTrue(c == null || c.kind != tech.elonext.ai.agent.DeviceCommands.Kind.HOME, s);
        }
    }
}
