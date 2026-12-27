package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.TaskJournal;
import tech.elonext.ai.agent.Workflow;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.*;

import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** T47, objetivos 82 e 83: tendência de memória, sobrecarga e tarefas interrompidas, com relógio simulado. */
class GuardianExtendedTest {
    static final long MIN = 60_000L;

    @Test void leakIsASteadyRiseNotGcSawTeethOrAModelLoad() {
        Random r = new Random(7);
        // Vazamento: +30 MB/h com dente de serra do coletor (±15 MB) e ruído.
        MemoryTrend leak = new MemoryTrend();
        for (int i = 0; i < 24; i++) leak.sample(i * 5 * MIN, 180 + 30 * (i * 5 / 60.0) + (i % 3 == 0 ? -15 : 8) + r.nextGaussian() * 3);
        MemoryTrend.Verdict v = leak.verdict();
        assertTrue(v.leak, v.toString());
        assertEquals(30, v.slopeMbPerHour, 8);
        // Estável com dente de serra forte: não é vazamento.
        MemoryTrend saw = new MemoryTrend();
        for (int i = 0; i < 24; i++) saw.sample(i * 5 * MIN, 200 + (i % 4) * 20 + r.nextGaussian() * 4);
        assertFalse(saw.verdict().leak, saw.verdict().toString());
        // Um pico isolado grande (decodificar uma foto) também não.
        MemoryTrend spike = new MemoryTrend();
        for (int i = 0; i < 24; i++) spike.sample(i * 5 * MIN, i == 20 ? 600 : 190 + r.nextGaussian() * 3);
        assertFalse(spike.verdict().leak, spike.verdict().toString());
        // Curto demais (20 min) não decide.
        MemoryTrend shortRun = new MemoryTrend();
        for (int i = 0; i < 10; i++) shortRun.sample(i * 2 * MIN, 180 + i * 5);
        assertFalse(shortRun.verdict().leak, "menos de 30 min de série");
    }

    @Test void intelligenceReportsTheTrendAndAModelChangeRestartsIt() throws Exception {
        AtomicLong t = new AtomicLong(1_000_000);
        Intelligence ai = new Intelligence(JdbcDb.memory(), t::get, () -> ZoneId.of("America/Sao_Paulo"));
        List<String> seen = Collections.synchronizedList(new ArrayList<String>());
        ai.events.subscribe("guardian.*", "teste", e -> seen.add(e.topic + ":" + e.get("leak")));
        MemoryTrend.Verdict v = null;
        for (int i = 0; i < 12; i++) { v = ai.sampleMemory(200 + i * 4); t.addAndGet(5 * MIN); }
        assertTrue(v.leak, v.toString());
        assertEquals(Guardian.Health.DEGRADED, ai.guardian.health("memoria"));
        assertTrue(String.join("\n", ai.audit.recent(10)).contains("memória: crescimento contínuo"));
        // O app carregou um modelo: a série recomeça; níveis estáveis depois limpam o aviso.
        ai.events.publish("model.loaded", "engines", "model", "llm");
        assertTrue(ai.events.drain(5000)); Thread.sleep(30);
        assertEquals(0, ai.memoryTrend.size());
        for (int i = 0; i < 12; i++) { ai.sampleMemory(900 + (i % 2)); t.addAndGet(5 * MIN); }
        assertEquals(Guardian.Health.OK, ai.guardian.health("memoria"));
        assertTrue(ai.events.drain(5000)); Thread.sleep(30);
        assertEquals(Arrays.asList("guardian.memory_trend:true", "guardian.memory_trend:false"), seen);
        ai.close();
    }

    @Test void repeatedMemoryPressureOrHeatIsOverloadAndCalmClearsIt() {
        AtomicLong t = new AtomicLong(0);
        try (EventBus bus = new EventBus(64, 16, true)) {
            Guardian g = new Guardian(t::get, new Random(1), 5, 10 * MIN);
            OverloadMonitor m = new OverloadMonitor(g, bus, t::get);
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 20, "freed", "");   // UI_HIDDEN: não é falta de memória
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 10, "freed", "llm");
            t.addAndGet(2 * MIN);
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 15, "freed", "");
            assertFalse(m.overloaded(), "dois avisos ainda não");
            t.addAndGet(2 * MIN);
            bus.publish(EventBus.MEMORY_PRESSURE, "app", "level", 15, "freed", "");
            assertTrue(m.overloaded());
            assertEquals(Guardian.Health.DEGRADED, g.health(OverloadMonitor.COMPONENT));
            assertTrue(g.report().get(OverloadMonitor.COMPONENT).contains("3 avisos de memória baixa"), g.report().toString());
            t.addAndGet(5 * MIN);
            bus.publish(EventBus.BATTERY_CHANGED, "android", "level", 50, "charging", false);
            assertTrue(m.overloaded(), "ainda dentro de 10 minutos do último aviso");
            t.addAndGet(11 * MIN);
            bus.publish(EventBus.BATTERY_CHANGED, "android", "level", 49, "charging", false);
            assertFalse(m.overloaded());
            assertEquals(Guardian.Health.OK, g.health(OverloadMonitor.COMPONENT));
            bus.publish(EventBus.THERMAL_CHANGED, "android", "status", 3);
            assertTrue(m.overloaded(), "calor também é sobrecarga");
            List<String> topics = new ArrayList<>();
            for (EventBus.Event e : bus.recent(16)) if (e.topic.startsWith("guardian.")) topics.add(e.get("on"));
            assertEquals(Arrays.asList("true", "false", "true"), topics);
        }
    }

    @Test void aTaskCutByTheProcessDyingIsReportedAtTheNextStartAndNotRerun() throws Exception {
        JdbcDb db = JdbcDb.memory();
        AtomicLong t = new AtomicLong(5_000);
        Intelligence first = new Intelligence(db, t::get, () -> ZoneId.of("America/Sao_Paulo"));
        CountDownLatch inStep2 = new CountDownLatch(1), never = new CountDownLatch(1);
        List<Workflow.Step> flow = Arrays.asList(
            new Workflow.Step("a", "abrir spotify", null, res -> tech.elonext.neural.api.Outcome.of(tech.elonext.neural.api.Outcome.Status.COMPLETED, "ok")),
            new Workflow.Step("b", "iniciar timer", Collections.singletonList("a"), res -> { inStep2.countDown(); never.await(10, TimeUnit.SECONDS); return tech.elonext.neural.api.Outcome.of(tech.elonext.neural.api.Outcome.Status.COMPLETED, "ok"); }),
            new Workflow.Step("c", "silenciar o som", Collections.singletonList("b"), res -> tech.elonext.neural.api.Outcome.of(tech.elonext.neural.api.Outcome.Status.COMPLETED, "ok")));
        Thread runner = new Thread(() -> first.tasks.run("modo foco", "app", new Workflow(flow, t::get, 60_000), 8, 60_000));
        runner.setDaemon(true);
        runner.start();
        assertTrue(inStep2.await(5, TimeUnit.SECONDS));
        // O processo "morre" aqui: outra instância abre o mesmo banco.
        Intelligence second = new Intelligence(db, t::get, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals(1, second.interruptedTasks.size());
        TaskJournal.Entry e = second.interruptedTasks.get(0);
        assertEquals("modo foco", e.goal);
        assertTrue(e.steps.contains("abrir spotify (feito)") && e.steps.contains("iniciar timer (em andamento)") && e.steps.contains("silenciar o som (não feito)"), e.steps);
        assertEquals("INTERRUPTED", second.taskJournal.recent(1).get(0).state);
        assertTrue(String.join("\n", second.audit.recent(10)).contains("tarefa interrompida pelo fim do processo (não refeita): modo foco"));
        Intelligence third = new Intelligence(db, t::get, () -> ZoneId.of("America/Sao_Paulo"));
        assertTrue(third.interruptedTasks.isEmpty(), "avisada uma vez só");
        never.countDown();
        runner.join(5000);
    }

    @Test void finishedTasksEndInTheJournalAndErasingRemovesIt() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.handle(Request.text("calcule 2 mais 3 e depois converta 5 km em metros"), null);
        TaskJournal.Entry e = ai.taskJournal.recent(1).get(0);
        assertEquals("COMPLETED", e.state);
        assertTrue(e.steps.contains("(feito)"), e.steps);
        ai.eraseAllPersonalData("dono");
        assertTrue(ai.taskJournal.recent(5).isEmpty());
    }
}
