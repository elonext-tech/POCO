package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.Team;
import tech.elonext.ai.agent.Team.*;
import tech.elonext.ai.agent.Workflow;
import tech.elonext.ai.core.*;
import tech.elonext.neural.api.Outcome;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.atomic.AtomicLong;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TeamTest {
    private static Response r(Response.Route route, String intent, List<String> sources, String... tools) {
        return new Response("1", route, "x", intent, 1, sources, Arrays.asList(tools), null, null, 5, null);
    }

    @Test void theTeamIsOneCoordinatorSixSpecialistsAndTwelveSubagents() {
        Map<Kind, Integer> n = new EnumMap<>(Kind.class);
        for (Role x : Role.values()) n.merge(x.kind, 1, Integer::sum);
        assertEquals(1, n.get(Kind.COORDINATOR)); assertEquals(6, n.get(Kind.SPECIALIST)); assertEquals(12, n.get(Kind.SUBAGENT));
    }

    @Test void aSimpleCommandDoesNotCallEverybody() {
        assertEquals(Arrays.asList(Role.ORQUESTRADOR, Role.EXECUTOR, Role.ANDROID), Team.of(r(Response.Route.TOOL, "device", null, "device:open_app")));
        assertEquals(Arrays.asList(Role.ORQUESTRADOR, Role.EXECUTOR, Role.MATEMATICA), Team.of(r(Response.Route.TOOL, "math", null, "math.evaluate: 2+2")));
    }

    @Test void aResearchedAnswerShowsWhoResearchedAndWhoChecked() {
        List<Role> got = Team.of(r(Response.Route.GENERATIVE, "chat", Collections.singletonList("Livro"), "grounding: 2/2"));
        assertEquals(Arrays.asList(Role.ORQUESTRADOR, Role.PESQUISADOR, Role.RACIOCINADOR, Role.SUPERVISOR), got);
    }

    @Test void theHistoryIsShortAndNewestFirst() {
        Team t = new Team();
        for (int i = 0; i < 80; i++) t.record(i, r(Response.Route.TOOL, "math", null, "units.convert"));
        assertEquals(50, t.recent(100).size()); assertEquals(79, t.recent(1).get(0).time);
    }

    // 0.8.0: the team dispatches the steps of a plan, it does not only name them afterwards.

    @Test void eachStepGoesToTheRoleThatDoesIt() {
        assertEquals(Role.ANDROID, Team.roleFor(true, "reminder"));
        assertEquals(Role.ORGANIZADOR, Team.roleFor(false, "reminder"));
        assertEquals(Role.MATEMATICA, Team.roleFor(false, "math"));
        assertEquals(Role.MEMORIA, Team.roleFor(false, "memory_store"));
        assertEquals(Role.TRADUCAO, Team.roleFor(false, "translate"));
        assertEquals(Role.EXECUTOR, Team.roleFor(false, null));
    }

    @Test void theSupervisorRejectsEmptyAndInternalResults() {
        assertEquals(Outcome.Status.FAILED, Team.supervise(Outcome.of(Outcome.Status.COMPLETED, "  ")).status);
        assertEquals(Outcome.Status.FAILED, Team.supervise(Outcome.of(Outcome.Status.COMPLETED, "Orçamento de memória insuficiente para o motor de inferência")).status);
        assertEquals(Outcome.Status.FAILED, Team.supervise(null).status);
        assertEquals(Outcome.Status.COMPLETED, Team.supervise(Outcome.of(Outcome.Status.COMPLETED, "O motor do carro esquenta por falta de água.")).status);
        assertEquals(Outcome.Status.TIMED_OUT, Team.supervise(Outcome.of(Outcome.Status.TIMED_OUT, "")).status);
    }

    @Test void aRoleHasAStepLimitAndAFailedCheckStopsWhatDependsOnIt() {
        Team.Dispatch d = new Team.Dispatch();
        List<Workflow.Step> steps = new ArrayList<>();
        for (int i = 0; i < Team.Dispatch.PER_ROLE + 1; i++)
            steps.add(new Workflow.Step("s" + i, "conta " + i, null, d.assign(Role.MATEMATICA, "conta " + i, res -> Outcome.of(Outcome.Status.COMPLETED, "4"))));
        steps.add(new Workflow.Step("v", "vazio", null, d.assign(Role.CONHECIMENTO, "vazio", res -> Outcome.of(Outcome.Status.COMPLETED, ""))));
        steps.add(new Workflow.Step("w", "depois do vazio", Collections.singletonList("v"), d.assign(Role.EXECUTOR, "depois do vazio", res -> Outcome.of(Outcome.Status.COMPLETED, "ok"))));
        steps.add(new Workflow.Step("x", "quebra", null, d.assign(Role.EXECUTOR, "quebra", res -> { throw new IllegalStateException("x"); })));
        AtomicLong t = new AtomicLong();
        new Workflow(steps, t::get, 10_000).run();
        List<Assignment> a = d.assignments();
        long rejected = a.stream().filter(x -> x.role == Role.MATEMATICA && x.status == Outcome.Status.REJECTED).count();
        assertEquals(1, rejected, a.toString());
        assertTrue(a.stream().anyMatch(x -> x.role == Role.CONHECIMENTO && x.status == Outcome.Status.FAILED && x.detail.equals("resultado vazio")), a.toString());
        assertFalse(a.stream().anyMatch(x -> x.step.equals("depois do vazio")), "o passo que dependia do resultado reprovado não roda: " + a);
        assertTrue(a.stream().anyMatch(x -> x.step.equals("quebra") && x.status == Outcome.Status.FAILED), a.toString());
    }

    @Test void aPlanInTheCoreIsDispatchedAndTheHistoryShowsWhoDidEachStep() {
        AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
        ProceduresTest.Fake fx = new ProceduresTest.Fake();
        Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(fx);
        clock.addAndGet(1000);
        Response plan = ai.handle(Request.text("aumenta o volume e abre o spotify depois coloca um timer de 25 minutos"), null);
        assertEquals(Response.Route.CLARIFY, plan.route, plan.text);
        clock.addAndGet(1000);
        Response run = ai.handle(Request.text("confirmo"), null);
        assertEquals(Response.Route.PLAN, run.route, run.text);
        Run last = ai.team.recent(1).get(0);
        assertEquals(3, last.steps.size(), last.steps.toString());
        for (Assignment x : last.steps) { assertEquals(Role.ANDROID, x.role, x.toString()); assertEquals(Outcome.Status.COMPLETED, x.status, x.toString()); }
        assertTrue(last.roles.containsAll(Arrays.asList(Role.ORQUESTRADOR, Role.PLANEJADOR, Role.SUPERVISOR, Role.ANDROID)), last.roles.toString());
        clock.addAndGet(1000);
        ai.handle(Request.text("quanto é 2 mais 2"), null);
        assertTrue(ai.team.recent(1).get(0).steps.isEmpty(), "uma resposta direta não inventa passos");
    }
}
