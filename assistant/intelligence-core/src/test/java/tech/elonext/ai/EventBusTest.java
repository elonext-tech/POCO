package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.EventBus;
import tech.elonext.ai.core.Intelligence;

import java.time.ZoneId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Barramento interno: entrega em ordem, isola falhas, limita a fila e não aceita texto livre nos dados. */
class EventBusTest {
    @Test void deliversToExactPrefixAndWildcardSubscribers() throws Exception {
        try (EventBus bus = new EventBus(16, 8, true)) {
            List<String> exact = new ArrayList<>(), prefix = new ArrayList<>(), all = new ArrayList<>();
            bus.subscribe(EventBus.BATTERY_CHANGED, "exato", e -> exact.add(e.get("level")));
            bus.subscribe("battery.*", "prefixo", e -> prefix.add(e.topic));
            AutoCloseable h = bus.subscribe("*", "todos", e -> all.add(e.topic));
            assertTrue(bus.publish(EventBus.BATTERY_CHANGED, "monitor", "level", 42, "charging", false));
            assertTrue(bus.publish(EventBus.THERMAL_CHANGED, "monitor", "status", 2));
            h.close();
            bus.publish(EventBus.DEVICE_BOOTED, "boot");
            assertEquals(Collections.singletonList("42"), exact);
            assertEquals(Collections.singletonList("battery.changed"), prefix);
            assertEquals(java.util.Arrays.asList("battery.changed", "thermal.changed"), all);
            assertEquals(42, bus.last(EventBus.BATTERY_CHANGED).getLong("level", -1));
        }
    }

    @Test void failingSubscriberDoesNotStopOthers() {
        try (EventBus bus = new EventBus(16, 8, true)) {
            AtomicInteger ok = new AtomicInteger();
            bus.subscribe("*", "quebrado", e -> { throw new IllegalStateException("falha"); });
            bus.subscribe("*", "bom", e -> ok.incrementAndGet());
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 15);
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 80);
            assertEquals(2, ok.get());
            assertEquals(2, bus.failures());
        }
    }

    @Test void refusesFreeTextAndMalformedTopics() {
        try (EventBus bus = new EventBus(16, 8, true)) {
            List<EventBus.Event> got = new ArrayList<>();
            bus.subscribe("*", "t", got::add);
            assertFalse(bus.publish("Bateria mudou", "x"));
            assertFalse(bus.publish("battery", "x"));
            assertFalse(bus.publish(EventBus.NETWORK_CHANGED, "x", "ssid", "Casa do João"), "texto com espaço");
            assertFalse(bus.publish(EventBus.NETWORK_CHANGED, "x", "contato", "liga pra mãe amanhã às 9"));
            assertFalse(bus.publish(EventBus.NETWORK_CHANGED, "x", "k"), "par incompleto");
            assertFalse(bus.publish(EventBus.NETWORK_CHANGED, "x", "Chave", "1"), "chave fora do padrão");
            assertTrue(bus.publish(EventBus.NETWORK_CHANGED, "x", "online", true, "metered", false));
            assertEquals(1, got.size());
            assertEquals(6, bus.rejected());
            assertFalse(bus.summary().contains("João"));
        }
    }

    @Test void stateTopicsCoalesceAndQueueIsBounded() throws Exception {
        CountDownLatch gate = new CountDownLatch(1), started = new CountDownLatch(1);
        List<String> seen = Collections.synchronizedList(new ArrayList<String>());
        try (EventBus bus = new EventBus(4, 64)) {
            bus.subscribe("*", "lento", e -> {
                if (e.topic.equals("device.booted")) { started.countDown(); gate.await(5, TimeUnit.SECONDS); }
                seen.add(e.topic + ":" + e.get("v"));
            });
            bus.publish(EventBus.DEVICE_BOOTED, "boot", "v", 0);
            assertTrue(started.await(5, TimeUnit.SECONDS));
            for (int i = 1; i <= 5; i++) bus.publish(EventBus.NETWORK_CHANGED, "m", "v", i);
            assertEquals(1, bus.pending(), "estado: só o último fica na fila");
            assertEquals(4, bus.coalesced());
            for (int i = 1; i <= 6; i++) bus.publish(EventBus.MODEL_UNLOADED, "m", "v", i);
            assertEquals(4, bus.pending());
            assertEquals(3, bus.dropped(), "fila cheia descarta o mais antigo");
            gate.countDown();
            assertTrue(bus.drain(5000));
            Thread.sleep(50);
            assertEquals(java.util.Arrays.asList("device.booted:0", "model.unloaded:3", "model.unloaded:4",
                "model.unloaded:5", "model.unloaded:6"), seen);
            assertEquals(12, bus.recent(100).size(), "histórico guarda tudo o que foi publicado");
        }
    }

    @Test void asyncDeliveryKeepsOrderAcrossThreads() throws Exception {
        try (EventBus bus = new EventBus(10_000, 0)) {
            List<Long> ids = Collections.synchronizedList(new ArrayList<Long>());
            bus.subscribe("*", "ordem", e -> ids.add(e.id));
            Thread[] ts = new Thread[4];
            for (int t = 0; t < ts.length; t++) {
                ts[t] = new Thread(() -> { for (int i = 0; i < 500; i++) bus.publish("app.tick", "t", "i", i); });
                ts[t].start();
            }
            for (Thread t : ts) t.join();
            assertTrue(bus.drain(5000));
            long deadline = System.currentTimeMillis() + 5000;
            while (ids.size() < 2000 && System.currentTimeMillis() < deadline) Thread.sleep(5);
            assertEquals(2000, ids.size());
            assertEquals(0, bus.dropped());
            assertEquals(2000L, (long) bus.counts().get("app.tick"));
        }
    }

    @Test void closedBusRefusesNewEvents() {
        EventBus bus = new EventBus(4, 4);
        bus.close();
        assertFalse(bus.publish(EventBus.DEVICE_BOOTED, "boot"));
    }

    @Test void intelligenceAuditsMemoryPressureAndHeatFromTheBus() throws Exception {
        try (Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"))) {
            assertTrue(ai.events.publish(EventBus.MEMORY_PRESSURE, "app", "level", 15, "freed", "llm+embedder"));
            assertTrue(ai.events.publish(EventBus.MEMORY_PRESSURE, "app", "level", 5, "freed", ""));
            assertTrue(ai.events.publish(EventBus.THERMAL_CHANGED, "android", "status", 1));
            assertTrue(ai.events.publish(EventBus.THERMAL_CHANGED, "android", "status", 4));
            assertTrue(ai.events.drain(5000));
            long end = System.currentTimeMillis() + 5000;
            List<String> log;
            do { log = ai.audit.recent(20); Thread.sleep(10); }
            while (log.stream().noneMatch(l -> l.contains("estado térmico 4")) && System.currentTimeMillis() < end);
            String all = String.join("\n", log);
            assertTrue(all.contains("onTrimMemory 15: modelo de linguagem ocioso e modelo de vetores descarregado"), all);
            assertFalse(all.contains("onTrimMemory 5"), "nada descarregado, nada auditado");
            assertTrue(all.contains("aparelho quente (estado térmico 4)"), all);
            assertFalse(all.contains("estado térmico 1"));
        }
    }

    @Test void repeatedFactInsideTheWindowIsDeliveredOnceAndAChangeAlwaysPasses() {
        long[] now = {1000};
        try (EventBus bus = new EventBus(16, 16, true)) {
            bus.clock(() -> now[0]);
            List<String> got = new ArrayList<>();
            bus.subscribe(EventBus.NETWORK_CHANGED, "t", e -> got.add(e.get("online")));
            assertTrue(bus.publish(EventBus.NETWORK_CHANGED, "a", "online", true));
            assertFalse(bus.publish(EventBus.NETWORK_CHANGED, "b", "online", true), "a mesma coisa dita por outra fonte");
            assertTrue(bus.publish(EventBus.NETWORK_CHANGED, "a", "online", false));
            assertTrue(bus.publish(EventBus.NETWORK_CHANGED, "a", "online", true), "voltou a mudar: não é repetição");
            now[0] += WINDOW;
            assertTrue(bus.publish(EventBus.NETWORK_CHANGED, "a", "online", true), "fora da janela");
            assertEquals(java.util.Arrays.asList("true", "false", "true", "true"), got);
            assertEquals(1, bus.repeated());
            bus.once("app.tick", 50);
            assertTrue(bus.publish("app.tick", "t")); assertFalse(bus.publish("app.tick", "t"));
            assertTrue(bus.publish(EventBus.MODEL_UNLOADED, "t", "model", "llm")); assertTrue(bus.publish(EventBus.MODEL_UNLOADED, "t", "model", "llm"));
        }
    }
    private static final long WINDOW = 1000;

    /** A bus whose dispatcher is held by the first event until the returned latch is counted down. */
    private static java.util.concurrent.CountDownLatch hold(EventBus bus) throws Exception {
        java.util.concurrent.CountDownLatch in = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        bus.subscribe("app.hold", "segura", e -> { in.countDown(); go.await(); });
        bus.publish("app.hold", "t");
        assertTrue(in.await(5, java.util.concurrent.TimeUnit.SECONDS));
        return go;
    }

    @Test void urgentFactsGoFirstAndAreTheLastDropped() throws Exception {
        try (EventBus bus = new EventBus(3, 0)) {
            java.util.concurrent.CountDownLatch go = hold(bus);
            List<String> got = java.util.Collections.synchronizedList(new ArrayList<>());
            bus.subscribe("*", "t", e -> { if (!e.topic.equals("app.hold")) got.add(e.topic + e.get("v")); });
            bus.publish(EventBus.SENSOR_CHANGED, "t", "v", 1);
            bus.publish("app.tick", "t", "v", 1);
            bus.publish(EventBus.MEMORY_PRESSURE, "t", "v", 1);
            bus.publish("app.tick", "t", "v", 2);              // cheia: sai o menos importante
            bus.publish(EventBus.SENSOR_CHANGED, "t", "v", 2);   // cheia de coisa mais importante: ele mesmo não entra
            assertEquals(2, bus.dropped());
            go.countDown();
            assertTrue(bus.drain(5000));
            assertEquals(java.util.Arrays.asList("memory.pressure1", "app.tick1", "app.tick2"), got);
        }
    }

    @Test void anErrorOrInterruptionInOneListenerLosesNothing() throws Exception {
        try (EventBus bus = new EventBus(64, 0)) {
            AtomicInteger ok = new AtomicInteger();
            bus.subscribe("*", "erro", e -> { throw new StackOverflowError(); });
            bus.subscribe("*", "interrompe", e -> Thread.currentThread().interrupt());
            bus.subscribe("*", "bom", e -> ok.incrementAndGet());
            for (int i = 0; i < 20; i++) assertTrue(bus.publish("app.tick", "t", "i", i));
            assertTrue(bus.drain(5000));
            assertEquals(20, ok.get());
            assertEquals(20, bus.failures());
            assertEquals("erro: StackOverflowError", bus.lastFailure());
        }
    }

    @Test void cancellingStopsEvenWhatWasQueued() throws Exception {
        try (EventBus bus = new EventBus(16, 0)) {
            java.util.concurrent.CountDownLatch go = hold(bus);
            AtomicInteger mine = new AtomicInteger(), other = new AtomicInteger();
            AutoCloseable sub = bus.subscribe("app.tick", "meu", e -> mine.incrementAndGet());
            bus.subscribe("app.*", "outro", e -> { if (!e.topic.equals("app.hold")) other.incrementAndGet(); });
            bus.publish("app.tick", "t"); bus.publish("app.tick", "t"); bus.publish("app.gone", "t");
            sub.close();
            assertEquals(1, bus.cancelPending("app.gone"));
            go.countDown();
            assertTrue(bus.drain(5000));
            assertEquals(0, mine.get());
            assertEquals(2, other.get());
        }
    }

    @Test void aSourceRunsOnlyWhileSomeoneListens() throws Exception {
        List<String> log = new ArrayList<>();
        EventBus bus = new EventBus(16, 0, true);
        bus.subscribe("*", "observador", e -> { });
        bus.demand(EventBus.TIME_MINUTE, () -> log.add("liga"), () -> log.add("desliga"));
        assertTrue(log.isEmpty(), "quem observa tudo não liga nada");
        AutoCloseable a = bus.subscribe("time.*", "a", e -> { }), b = bus.subscribe(EventBus.TIME_MINUTE, "b", e -> { });
        a.close(); a.close();
        assertEquals(java.util.Collections.singletonList("liga"), log);
        b.close();
        bus.subscribe(EventBus.TIME_MINUTE, "c", e -> { });
        bus.close();
        assertEquals(java.util.Arrays.asList("liga", "desliga", "liga", "desliga"), log);
    }
}
