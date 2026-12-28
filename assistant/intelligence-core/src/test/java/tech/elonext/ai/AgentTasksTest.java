package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.neural.api.Outcome;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** 0.6.0, etapa 44: a task has an id, a goal, a state, steps, real progress, a log, limits and a cancel. */
class AgentTasksTest {
    AtomicLong clock = new AtomicLong(1000);

    Workflow.Step step(String id, String prev, Workflow.Action a) {
        return new Workflow.Step(id, "passo " + id, prev == null ? null : Collections.singletonList(prev), a);
    }

    @Test void aTaskRecordsStepsProgressAndLog() {
        AgentTasks tasks = new AgentTasks(clock::get);
        List<Workflow.Step> s = Arrays.asList(
            step("a", null, r -> { clock.addAndGet(5); return Outcome.of(Outcome.Status.COMPLETED, "ok a"); }),
            step("b", "a", r -> Outcome.of(Outcome.Status.FAILED, "sem rede")),
            step("c", "b", r -> Outcome.of(Outcome.Status.COMPLETED, "nunca roda")));
        AgentTasks.Task t = tasks.run("três passos", "app", new Workflow(s, clock::get, 30_000), Workflow.MAX_STEPS, 30_000);
        assertEquals(1, t.id);
        assertEquals(Workflow.State.FAILED, t.state());
        assertEquals(1f, t.progress(), 1e-6, "every step reached an end state: a, b failed, c skipped");
        assertEquals(3, t.steps().size());
        String log = String.join("\n", t.log());
        assertTrue(log.contains("início: três passos") && log.contains("passo b: FAILED (sem rede)") && log.contains("passo c: SKIPPED"), log);
        assertTrue(log.contains("fim: FAILED"), log);
        assertSame(t, tasks.get(1));
    }

    @Test void cancelStopsBeforeTheNextStep() {
        AgentTasks tasks = new AgentTasks(clock::get);
        List<Workflow.Step> s = Arrays.asList(
            step("a", null, r -> { assertEquals(1, tasks.cancelAll()); return Outcome.of(Outcome.Status.COMPLETED, "ok"); }),
            step("b", "a", r -> { fail("ran after cancel"); return null; }));
        AgentTasks.Task t = tasks.run("cancelável", "app", new Workflow(s, clock::get, 30_000), Workflow.MAX_STEPS, 30_000);
        assertEquals(Workflow.State.CANCELLED, t.state());
        assertFalse(tasks.cancel(t.id), "already over");
        assertFalse(tasks.cancel(999));
    }

    @Test void onlyTheLastTasksAreKeptAndAStepCrashIsAFailure() {
        AgentTasks tasks = new AgentTasks(clock::get);
        for (int i = 0; i < AgentTasks.KEEP + 5; i++)
            tasks.run("t" + i, "app", new Workflow(Collections.singletonList(step("x", null, r -> { throw new IllegalStateException("boom"); })), clock::get, 1000), 8, 1000);
        assertEquals(AgentTasks.KEEP, tasks.list().size());
        assertEquals("t" + (AgentTasks.KEEP + 4), tasks.list().get(0).goal, "newest first");
        assertEquals(Workflow.State.FAILED, tasks.list().get(0).state());
    }

    @Test void aLoopingPlanIsRefusedByItsLimits() {
        AgentTasks tasks = new AgentTasks(clock::get);
        List<Workflow.Step> many = new ArrayList<>();
        for (int i = 0; i <= Workflow.MAX_STEPS; i++) many.add(step("s" + i, null, r -> Outcome.of(Outcome.Status.COMPLETED, "")));
        assertEquals(Workflow.State.FAILED, tasks.run("longo demais", "app", new Workflow(many, clock::get, 1000), 8, 1000).state());
        List<Workflow.Step> slow = Arrays.asList(step("a", null, r -> { clock.addAndGet(2000); return Outcome.of(Outcome.Status.COMPLETED, ""); }),
            step("b", "a", r -> Outcome.of(Outcome.Status.COMPLETED, "")));
        AgentTasks.Task t = tasks.run("lento", "app", new Workflow(slow, clock::get, 1000), 8, 1000);
        assertEquals(Workflow.State.FAILED, t.state());
        assertTrue(t.report().reason.contains("tempo"), t.report().reason);
    }
}
