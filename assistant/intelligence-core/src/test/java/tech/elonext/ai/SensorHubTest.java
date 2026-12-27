package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.sensors.*;
import tech.elonext.ai.sensors.SensorHub.*;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

/** Módulo 74: on demand, shared, with a deadline; and answers only from a reading made now. */
class SensorHubTest {
    private static DeviceSnapshot phone(int thermal, boolean game) { return new DeviceSnapshot(7680, 4000, false, thermal, 80, false, false, game, 8, 216); }

    /** A phone whose sensors give what the test puts in them; nothing in the map means the sensor stays silent. */
    static final class Fake implements Source {
        final Map<Kind, float[]> values = new EnumMap<>(Kind.class);
        final Map<Kind, Access> access = new EnumMap<>(Kind.class);
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        @Override public Access access(Kind k) { return access.getOrDefault(k, Access.READY); }
        @Override public boolean inUse(Kind k) { return k == Kind.MICROPHONE; }
        @Override public AutoCloseable open(Kind k, Consumer<float[]> out) {
            log.add("+" + k);
            float[] v = values.get(k);
            if (v != null) new Thread(() -> { for (int i = 0; i < 6; i++) out.accept(v); }).start();
            return () -> log.add("-" + k);
        }
    }

    private final Fake fake = new Fake();
    private DeviceSnapshot now = phone(0, false);
    private final EventBus bus = new EventBus(64, 64, true);
    private final SensorHub hub = new SensorHub(fake, () -> now, bus).follow();

    @AfterEach void close() { hub.close(); bus.close(); }

    @Test void sharedByItsUsersAndClosedByTheLast() throws Exception {
        fake.values.put(Kind.LIGHT, new float[] {300});
        Lease a = hub.acquire(Kind.LIGHT, "a", 5000), b = hub.acquire(Kind.LIGHT, "b", 5000);
        assertEquals(2, hub.users(Kind.LIGHT));
        assertEquals(300f, b.await(1, 2000)[0]);
        a.close(); a.close();
        assertTrue(hub.inUse(Kind.LIGHT));
        b.close();
        assertFalse(hub.inUse(Kind.LIGHT));
        assertEquals(Arrays.asList("+LIGHT", "-LIGHT"), fake.log);
        assertEquals("closed", bus.last(EventBus.SENSOR_CHANGED).get("state"));
    }

    @Test void theDeadlineReleasesWhatWasForgotten() throws Exception {
        Lease a = hub.acquire(Kind.GYROSCOPE, "esquecido", 60);
        long end = System.currentTimeMillis() + 5000;
        while (a.active() && System.currentTimeMillis() < end) Thread.sleep(10);
        assertFalse(a.active());
        assertFalse(hub.inUse(Kind.GYROSCOPE));
        assertEquals("expired", bus.last(EventBus.SENSOR_CHANGED).get("state"));
        assertNull(a.await(1, 10), "nenhuma leitura chegou: nada a mostrar");
    }

    @Test void hotOrInAGameRefusesAndClosesWhatWasOpen() throws Exception {
        Lease a = hub.acquire(Kind.LIGHT, "a", 5000);
        now = phone(3, false);
        assertTrue(assertThrows(Refused.class, () -> hub.acquire(Kind.LIGHT, "b", 100)).getMessage().contains("quente"));
        bus.publish(EventBus.THERMAL_CHANGED, "t", "status", 3);
        assertFalse(a.active());
        assertNull(hub.refusal(Kind.TEMPERATURE), "a temperatura continua podendo ser lida");
        now = phone(0, true);
        assertTrue(hub.refusal(Kind.ACCELEROMETER).contains("jogo"));
        now = phone(0, false);
        Lease c = hub.acquire(Kind.LIGHT, "c", 5000);
        bus.publish("game.changed", "t", "on", true);
        assertFalse(c.active());
    }

    @Test void cameraMicrophoneAndLocationNeverOpenHere() {
        for (Kind k : Arrays.asList(Kind.CAMERA, Kind.MICROPHONE, Kind.LOCATION)) assertThrows(Refused.class, () -> hub.acquire(k, "x", 100), k.name());
        assertEquals(Access.NOT_USED, hub.access(Kind.LOCATION));
        assertTrue(fake.log.isEmpty());
        fake.access.put(Kind.PROXIMITY, Access.MISSING);
        assertTrue(hub.refusal(Kind.PROXIMITY).contains("não tem"));
    }

    private Intelligence ai(boolean withSensors) {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm(); llm.installed = false;
        ai.setLlmProvider(llm);
        if (withSensors) ai.setSensors(hub);
        return ai;
    }

    @Test void theOwnersQuestionsAreAnsweredByAReading() {
        Intelligence ai = ai(true);
        fake.values.put(Kind.LIGHT, new float[] {320});
        for (String s : Arrays.asList("tá claro aqui?", "IT, está claro aqui?", "aqui tá claro?", "como tá a luz aqui?")) {
            Response r = ai.handle(Request.text(s), null);
            assertEquals("Sim, está claro aqui.", r.text, s);
            assertEquals("luz 320 lux", r.engineStats);
        }
        assertEquals("Não, está claro aqui.", ai.handle(Request.text("tá escuro aqui?"), null).text);
        fake.values.put(Kind.ACCELEROMETER, new float[] {0.1f, 0.2f, -9.8f});
        for (String s : Arrays.asList("o celular tá virado pra baixo?", "meu celular está com a tela virada para baixo?", "a tela tá pra baixo?"))
            assertEquals("Sim, a tela está virada para baixo.", ai.handle(Request.text(s), null).text, s);
        fake.values.put(Kind.ACCELEROMETER, new float[] {0.1f, 9.7f, 0.5f});
        assertEquals("Não, o celular está em pé.", ai.handle(Request.text("o celular tá virado pra baixo?"), null).text);
        fake.access.put(Kind.GYROSCOPE, Access.MISSING);
        fake.access.put(Kind.CAMERA, Access.ASK);
        String list = ai.handle(Request.text("quais sensores o celular tem?"), null).text;
        assertTrue(list.contains("microfone (em uso agora)") && list.contains("autorizar: câmera") && list.contains("não tem: giroscópio") && list.contains("localização só entra nas rotinas por lugar"), list);
        for (Kind k : Kind.values()) assertFalse(hub.inUse(k) && !k.reportedOnly(), k + " ficou aberto");
    }

    @Test void withoutAReadingItSaysSo() {
        assertTrue(ai(true).handle(Request.text("tá claro aqui?"), null).text.startsWith("Não consegui ler"));
        assertTrue(ai(true).handle(Request.text("o celular tá virado pra baixo?"), null).text.startsWith("Não consegui ler"));
        assertTrue(ai(false).handle(Request.text("tá claro aqui?"), null).text.startsWith("Não consegui ler"));
        fake.values.put(Kind.ACCELEROMETER, new float[] {9, 9, 9});
        assertTrue(ai(true).handle(Request.text("o celular tá virado pra baixo?"), null).text.contains("se mexendo"));
        fake.values.put(Kind.LIGHT, new float[] {0});
        fake.values.put(Kind.PROXIMITY, new float[] {0, 5});
        assertTrue(ai(true).handle(Request.text("tá claro aqui?"), null).text.startsWith("Tem algo cobrindo"));
        now = phone(4, false);
        assertTrue(ai(true).handle(Request.text("tá claro aqui?"), null).text.contains("quente"));
    }

    @Test void otherSentencesAreNotAboutSensors() {
        for (String s : Arrays.asList("tá claro", "está claro que você errou?", "o céu está claro hoje?", "quais sensores um carro tem?", "o mercado está virado para baixo?", "tá escuro, liga a lanterna"))
            assertNull(SensorQuestions.parse(new tech.elonext.ai.language.Normalizer().normalize(s)), s);
    }
}
