package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.Procedures;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T31, objetivo 7: memória procedural ensinada pelo dono, só com comandos exatos do aparelho. */
class ProceduresTest {
    static final class Fake implements DeviceCommands.Executor {
        final List<String> ran = new ArrayList<>();
        boolean accept = true;
        @Override public Map<String, String> launchableApps() {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("Spotify", "com.spotify.music"); m.put("Free Fire", "com.dts.freefireth"); m.put("WhatsApp", "com.whatsapp");
            return m;
        }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
            ran.add(c.kind + (pkg == null ? "" : ":" + pkg));
            return accept ? new DeviceCommands.Result(true, "Pedi ao Android: " + c.describe() + ".") : new DeviceCommands.Result(false, "O Android recusou.");
        }
    }

    static Intelligence ai(Fake fx) {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(fx);
        return ai;
    }
    static Response say(Intelligence ai, String text) { return ai.handle(Request.text(text), null); }

    @Test void taughtByVoiceWithoutCommasThenRunByName() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        Response taught = say(ai, "Quando eu disser modo foco silencia o som abre o Spotify e coloca um timer de 25 minutos");
        assertEquals(Response.Route.RULE, taught.route, taught.text);
        assertTrue(taught.text.contains("1) silenciar o som; 2) abrir spotify; 3) iniciar um timer de 25 minutos"), taught.text);
        assertTrue(fx.ran.isEmpty(), "ensinar não executa nada");

        Response run = say(ai, "modo foco");
        assertEquals(Response.Route.PLAN, run.route, run.text);
        assertEquals(Arrays.asList("VOLUME", "OPEN_APP:com.spotify.music", "TIMER"), fx.ran);
        assertTrue(run.tools.contains("procedure:modo foco"), run.tools.toString());
        assertEquals(3, ai.lastWorkflow.steps.size());

        say(ai, "faz o modo foco");
        assertEquals(6, fx.ran.size(), "\"faz o …\" também roda");
        assertEquals(2, ai.procedures.find("modo foco").uses);
    }

    @Test void commasAndMultiWordAppNamesAreSegmentedExactly() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        assertEquals(Response.Route.RULE, say(ai, "Aprenda o procedimento hora do jogo: abre o free fire, aumenta o volume").route);
        say(ai, "hora do jogo");
        assertEquals(Arrays.asList("OPEN_APP:com.dts.freefireth", "VOLUME"), fx.ran);
    }

    @Test void sensitiveOrUnknownStepsAreRefusedAndNothingIsStored() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        Response dial = say(ai, "quando eu disser chegar em casa liga para 71 99999-1234");
        assertEquals(Response.Route.CLARIFY, dial.route, dial.text);
        assertTrue(dial.text.contains("Ligar ou mandar mensagem"), dial.text);
        Response unknown = say(ai, "quando eu disser bom dia faz um cafe pra mim");
        assertEquals(Response.Route.CLARIFY, unknown.route, unknown.text);
        Response shadow = say(ai, "quando eu disser abre o whatsapp abre o whatsapp");
        assertEquals(Response.Route.CLARIFY, shadow.route, shadow.text);
        assertEquals(0, ai.procedures.count());
        assertTrue(fx.ran.isEmpty());
    }

    @Test void vocabularyTeachingStillWinsOverProcedures() {
        Intelligence ai = ai(new Fake());
        Response r = say(ai, "quando eu disser zapzap quero dizer whatsapp");
        assertNotEquals("procedure", r.intent, r.text);
        assertEquals(0, ai.procedures.count());
    }

    @Test void onlyTheOwnerTeachesOrRuns() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        Request other = new Request("1", "quando eu disser modo festa aumenta o volume", "com.example.cliente", "s", true, 64);
        assertNotEquals("procedure", ai.handle(other, null).intent);
        assertEquals(0, ai.procedures.count());
        say(ai, "quando eu disser modo festa aumenta o volume");
        ai.handle(new Request("2", "modo festa", "com.example.cliente", "s", true, 64), null);
        assertTrue(fx.ran.isEmpty(), "outro cliente não roda o procedimento do dono");
    }

    @Test void failedStepStopsTheRestAndIsReportedHonestly() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        say(ai, "quando eu disser modo foco silencia o som e abre o spotify");
        fx.accept = false;
        Response r = say(ai, "modo foco");
        assertEquals(1, fx.ran.size(), "depois de uma falha, os passos seguintes não rodam");
        assertTrue(r.text.contains("não deu certo") && r.text.contains("não executado"), r.text);
    }

    @Test void listForgetAndEraseWithThePersonalData() {
        Fake fx = new Fake();
        Intelligence ai = ai(fx);
        assertTrue(say(ai, "quais procedimentos voce sabe").text.startsWith("Ainda não aprendi"));
        say(ai, "quando eu disser modo foco silencia o som");
        say(ai, "quando eu disser modo festa aumenta o volume");
        String list = say(ai, "quais sao os meus procedimentos").text;
        assertTrue(list.contains("modo foco: 1) silenciar o som") && list.contains("modo festa"), list);
        assertTrue(say(ai, "esqueça o procedimento modo foco").text.startsWith("Pronto"));
        assertNull(ai.procedures.find("modo foco"));
        say(ai, "modo foco");
        assertTrue(fx.ran.isEmpty(), "esquecido não roda");
        Response again = say(ai, "quando eu disser modo festa silencia o som");
        assertTrue(again.text.startsWith("Você já me ensinou") && ai.procedures.find("modo festa").steps.contains("aumenta o volume"), again.text);
        assertTrue(say(ai, "sim").text.startsWith("Atualizei"));
        ai.eraseAllPersonalData("teste");
        assertEquals(0, ai.procedures.count());
    }

    @Test void ordinarySentencesAreNotTeaching() {
        Procedures p = new Procedures(JdbcDb.memory(), System::currentTimeMillis);
        assertNull(p.teach("ola tudo bem", "usuário:app", c -> true), "não é ensino");
        assertTrue(Procedures.looksLikeTeaching("quando eu disser x abre o spotify"));
    }

    /** Objetivo 8: projetos, tarefas, relações e procedimentos guardados na conversa aparecem numa leitura só. */
    @Test void workspaceOverviewShowsWhatWasSaidInConversation() {
        Intelligence ai = ai(new Fake());
        assertTrue(WorkspaceOverview.of(ai, 20).isEmpty());
        say(ai, "estou trabalhando no projeto horta solar");
        say(ai, "lembre que minha irma se chama Ana");
        say(ai, "me lembre de regar as plantas amanha as 8");
        say(ai, "quando eu disser modo foco silencia o som");
        WorkspaceOverview o = WorkspaceOverview.of(ai, 20);
        assertEquals(Collections.singletonList("horta solar"), o.projects);
        assertEquals(1, o.tasks.size(), "o lembrete pendente");
        assertEquals(1, o.relations.size(), o.relations.toString());
        assertTrue(o.relations.get(0).toString().contains("irma") && o.relations.get(0).object.equalsIgnoreCase("ana"), o.relations.toString());
        assertEquals("modo foco", o.procedures.get(0).name);
    }
}
