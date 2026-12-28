package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.GoalPlanner;
import tech.elonext.ai.agent.Workflow;
import tech.elonext.ai.core.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** T38, objetivos 27 e 41: o pedido vira uma árvore de subtarefas com dependências, mostrada antes e executada só com "confirmo". */
class HierarchicalPlanTest {
    final AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    final ProceduresTest.Fake fx = new ProceduresTest.Fake();
    final Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
    { ai.setDeviceExecutor(fx); }
    Response say(String t) { clock.addAndGet(1000); return ai.handle(Request.text(t), null); }

    @Test void procedureInsideARequestExpandsIntoItsStepsAndWaitsForConfirmation() {
        say("quando eu disser modo foco silencia o som e abre o spotify");
        Response plan = say("faz o modo foco e depois coloca um timer de 25 minutos");
        assertEquals(Response.Route.CLARIFY, plan.route, plan.text);
        assertTrue(plan.text.contains("1. procedimento \"modo foco\""), plan.text);
        assertTrue(plan.text.contains("1.1 silenciar o som") && plan.text.contains("1.2 abrir spotify"), plan.text);
        assertTrue(plan.text.contains("2. iniciar um timer de 25 minutos (depois do 1)"), plan.text);
        assertTrue(fx.ran.isEmpty(), "nada roda antes da confirmação");
        Response run = say("confirmo");
        assertEquals(Response.Route.PLAN, run.route, run.text);
        assertEquals(Arrays.asList("VOLUME", "OPEN_APP:com.spotify.music", "TIMER"), fx.ran);
        assertEquals(Workflow.State.COMPLETED, ai.lastWorkflow.state);
        assertEquals(Response.Route.PLAN, say("modo foco").route, "o procedimento continua rodando pelo nome");
    }

    @Test void independentPartsStillRunWhenOneFailsAndDependentOnesAreSkipped() {
        Response plan = say("aumenta o volume e abre o spotify depois abre o instagram e depois silencia o som");
        assertEquals(Response.Route.CLARIFY, plan.route, plan.text);
        assertTrue(plan.text.contains("(independente)") && plan.text.contains("(depois do 2)") && plan.text.contains("(depois do 3)"), plan.text);
        Response run = say("pode");
        assertEquals(Response.Route.PLAN, run.route, run.text);
        // Instagram não está instalado: o passo falha, o seguinte (que dependia dele) não roda; os independentes rodaram.
        assertEquals(Arrays.asList("VOLUME", "OPEN_APP:com.spotify.music"), fx.ran);
        assertTrue(run.text.contains("não executado, depende de um passo que falhou"), run.text);
        assertEquals(Workflow.State.FAILED, ai.lastWorkflow.state);
    }

    @Test void anythingButConfirmCancelsAndTheConfirmationExpires() {
        say("aumenta o volume e abre o spotify e depois coloca um timer de 5 minutos");   // T64: two screens; three in-place actions now run at once
        assertTrue(say("não").text.contains("não executei"));
        assertNotEquals(Response.Route.PLAN, say("confirmo").route, "confirmo sem plano pendente não executa plano");
        assertTrue(fx.ran.isEmpty());
        say("aumenta o volume e abre o spotify e depois coloca um timer de 5 minutos");   // T64: two screens; three in-place actions now run at once
        clock.addAndGet(3 * 60_000);
        assertNotEquals(Response.Route.PLAN, say("confirmo").route, "depois de 2 minutos não vale");
        assertTrue(fx.ran.isEmpty());
    }

    @Test void sensitiveUnknownOrTooLongPlansAreRefusedWhole() {
        Response dial = say("aumenta o volume e abre o spotify e depois liga para 71 99999-1234");
        assertEquals(Response.Route.CLARIFY, dial.route, dial.text);
        assertTrue(dial.text.contains("Ligar ou mandar mensagem"), dial.text);
        Response unknown = say("aumenta o volume e abre o spotify e depois faz um cafe bem forte");
        assertTrue(unknown.text.contains("não montei o plano"), unknown.text);
        Response many = say("aumenta o volume e depois abre o spotify e depois silencia o som e depois abre o free fire e depois aumenta o volume e depois silencia o som");
        assertTrue(many.text.contains("até 5"), many.text);
        assertEquals("", String.join(",", fx.ran));
        assertNotEquals(Response.Route.PLAN, say("confirmo").route, "nada ficou pendente");
    }

    @Test void twoPlainPartsKeepTheFormerImmediatePlan() {
        Response r = say("calcule 2 mais 3 e depois converta 5 km em metros");
        assertEquals(Response.Route.PLAN, r.route, r.text);
        assertTrue(r.text.contains("1. O resultado é 5."), r.text);
    }

    @Test void clientAppsDoNotGetHierarchicalPlans() {
        Response r = ai.handle(new Request("1", "aumenta o volume e abre o spotify e silencia o som", "com.exemplo", "s", true, 256), null);
        assertNotEquals(Response.Route.PLAN, r.route);
        assertFalse(r.text.contains("Montei este plano"), r.text);
        assertTrue(fx.ran.isEmpty());
    }

    @Test void splitterLinks() {
        GoalPlanner.Plan p = GoalPlanner.decompose("calcule 2 mais 2 e se der certo me lembre de pagar a luz amanha", null);
        assertEquals(2, p.parts.size());
        assertEquals(GoalPlanner.Link.IF_OK, p.parts.get(1).link);
        assertEquals(Collections.singletonList("p0"), p.parts.get(1).after);
        assertNull(GoalPlanner.decompose("abre o spotify", null));
    }
}
