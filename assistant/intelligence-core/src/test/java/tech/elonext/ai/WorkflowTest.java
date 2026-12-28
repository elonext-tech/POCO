package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.Workflow;
import tech.elonext.ai.agent.Workflow.State;
import tech.elonext.ai.agent.Workflow.Step;
import tech.elonext.neural.api.Outcome;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowTest {
    private final AtomicLong now = new AtomicLong();

    private static Outcome ok(String d) { return Outcome.of(Outcome.Status.COMPLETED, d); }
    private static Outcome fail(String d) { return Outcome.of(Outcome.Status.FAILED, d); }
    private static List<String> after(String... ids) { return Arrays.asList(ids); }

    @Test
    void runsInDependencyOrderAndPassesResults() {
        List<String> ran = new ArrayList<>();
        Workflow w = new Workflow(Arrays.asList(
            new Step("soma", "somar", after("a", "b"), r -> { ran.add("soma"); return ok(String.valueOf(Integer.parseInt(r.get("a")) + Integer.parseInt(r.get("b")))); }),
            new Step("a", "ler a", null, r -> { ran.add("a"); return ok("2"); }),
            new Step("b", "ler b", after("a"), r -> { ran.add("b"); return ok("3"); })), now::get, 10_000);
        Workflow.Report rep = w.run();
        assertEquals(State.COMPLETED, rep.state, rep.text());
        assertEquals(Arrays.asList("a", "b", "soma"), ran);
        assertEquals("5", rep.steps.get(0).detail);
    }

    @Test
    void invalidGraphsRunNothing() {
        AtomicInteger runs = new AtomicInteger();
        Workflow.Action count = r -> { runs.incrementAndGet(); return ok("x"); };
        assertEquals("dependências em ciclo", new Workflow(Arrays.asList(new Step("a", "a", after("b"), count), new Step("b", "b", after("a"), count)), now::get, 1000).run().reason);
        assertTrue(new Workflow(Collections.singletonList(new Step("a", "a", after("z"), count)), now::get, 1000).run().reason.startsWith("dependência desconhecida"));
        assertTrue(new Workflow(Arrays.asList(new Step("a", "a", null, count), new Step("a", "a2", null, count)), now::get, 1000).run().reason.startsWith("passo repetido"));
        List<Step> many = new ArrayList<>();
        for (int i = 0; i <= Workflow.MAX_STEPS; i++) many.add(new Step("s" + i, "s", null, count));
        assertEquals(State.FAILED, new Workflow(many, now::get, 1000).run().state);
        assertEquals(0, runs.get(), "nenhum passo roda em plano inválido");
    }

    @Test
    void failureSkipsDependentsButNotIndependentSteps() {
        Workflow.Report rep = new Workflow(Arrays.asList(
            new Step("a", "baixar", null, r -> fail("sem rede")),
            new Step("b", "resumir", after("a"), r -> ok("resumo")),
            new Step("c", "calcular", null, r -> ok("4"))), now::get, 1000).run();
        assertEquals(State.FAILED, rep.state);
        assertEquals(State.FAILED, rep.steps.get(0).state);
        assertEquals(State.SKIPPED, rep.steps.get(1).state);
        assertEquals(State.COMPLETED, rep.steps.get(2).state);
        assertTrue(rep.text().contains("não deu certo (sem rede)"), rep.text());
        assertFalse(rep.text().contains("resumo"), "um passo pulado nunca aparece como feito");
    }

    @Test
    void fallbackIsTriedOnceAndReported() {
        AtomicInteger alt = new AtomicInteger();
        Step fallback = new Step("a2", "busca local", null, r -> { alt.incrementAndGet(); return ok("achei na biblioteca"); });
        Workflow.Report rep = new Workflow(Collections.singletonList(new Step("a", "buscar", null, r -> fail("índice ausente"), fallback)), now::get, 1000).run();
        assertEquals(State.COMPLETED, rep.state);
        assertEquals(1, alt.get());
        assertTrue(rep.steps.get(0).usedFallback);
        assertTrue(rep.text().contains("caminho alternativo"), rep.text());
    }

    @Test
    void confirmationPausesAndResumeDoesNotRepeatCompletedSteps() {
        AtomicInteger firstRuns = new AtomicInteger();
        boolean[] confirmed = {false};
        Workflow w = new Workflow(Arrays.asList(
            new Step("a", "anotar", null, r -> { firstRuns.incrementAndGet(); return ok("anotado"); }),
            new Step("b", "apagar lembretes", after("a"), r -> confirmed[0] ? ok("apagados") : Outcome.of(Outcome.Status.NEEDS_CONFIRMATION, "aguardando o usuário"))), now::get, 1000);
        Workflow.Report paused = w.run();
        assertEquals(State.WAITING, paused.state);
        assertTrue(paused.text().contains("aguardando sua confirmação"));
        confirmed[0] = true;
        Workflow.Report done = w.resume();
        assertEquals(State.COMPLETED, done.state, done.text());
        assertEquals(1, firstRuns.get(), "passo concluído não roda de novo");
    }

    @Test
    void cancellationStopsBeforeTheNextStep() {
        AtomicInteger second = new AtomicInteger();
        Workflow[] self = new Workflow[1];
        self[0] = new Workflow(Arrays.asList(
            new Step("a", "primeiro", null, r -> { self[0].cancel(); return ok("feito"); }),
            new Step("b", "segundo", null, r -> { second.incrementAndGet(); return ok("feito"); })), now::get, 1000);
        Workflow.Report rep = self[0].run();
        assertEquals(State.CANCELLED, rep.state);
        assertEquals(0, second.get());
        assertEquals(State.CANCELLED, rep.steps.get(1).state);
    }

    @Test
    void timeBudgetIsEnforcedAndExceptionsAreFailures() {
        Workflow.Report rep = new Workflow(Arrays.asList(
            new Step("a", "lento", null, r -> { now.addAndGet(5_000); return ok("ok"); }),
            new Step("b", "depois", null, r -> ok("ok"))), now::get, 1000).run();
        assertEquals(State.FAILED, rep.state);
        assertEquals("tempo do plano esgotado", rep.reason);
        Workflow.Report boom = new Workflow(Collections.singletonList(new Step("a", "quebra", null, r -> { throw new IllegalStateException(); })), now::get, 1000).run();
        assertEquals(State.FAILED, boom.steps.get(0).state);
        assertEquals("IllegalStateException", boom.steps.get(0).detail);
    }

    @Test
    void requestedIsNeverReportedAsDone() {
        Workflow.Report rep = new Workflow(Collections.singletonList(new Step("a", "abrir o app", null, r -> Outcome.of(Outcome.Status.REQUESTED, "enviado"))), now::get, 1000).run();
        assertEquals(State.REQUESTED, rep.state);
        assertTrue(rep.text().contains("sem confirmação do efeito"));
    }
}
