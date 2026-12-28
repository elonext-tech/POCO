package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.Team.Assignment;
import tech.elonext.ai.agent.Team.Role;
import tech.elonext.ai.agent.Team.Run;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import tech.elonext.neural.api.Outcome;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T64: the owner's phrases of the final mission that 0.8.0 still got wrong, through the real core, without a model. */
class MissionT64Test {
    @TempDir File dir;
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};   // terça, 22/12/2026
    private Intelligence ai;

    @BeforeEach void start() throws Exception {
        ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        ai.packs.add(pack);
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.singletonMap("WhatsApp", "com.whatsapp"); }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
    }

    private Response say(String s) { now[0] += 60_000; ran.clear(); return ai.handle(Request.text(s), null); }

    @Test void remindMeTomorrowWithNothingToRememberAsksInsteadOfAnEmptyReminder() {
        Response r = say("IT, me lembra amanhã.");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertFalse(r.text.contains("Lembrete criado"), r.text);
        say("IT, abre o Zap.");
        r = say("IT, me lembra amanhã.");   // an order just given is not something to remember
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        r = say("me lembra amanhã.");
        assertFalse(r.text.matches("(?s).*Lembrete criado: *[.—].*"), "nunca um lembrete sem título: " + r.text);
    }

    @Test void remindMeTomorrowAfterAStatementWithATime() {
        say("meu dentista é na quinta às 10h");
        Response r = say("IT, me lembra amanhã");
        assertTrue(r.text.startsWith("Lembrete criado: seu dentista"), r.text);
        assertTrue(r.text.contains("24 de dezembro") && r.text.contains("09:00"), "a hora pedida agora (amanhã) vence a da frase: " + r.text);
    }

    @Test void whatDoYouKnowAboutThatFollowsTheSubject() {
        say("IT, abre o Zap.");
        Response r = say("IT, o que você sabe sobre isso?");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.startsWith("Sobre o que"), r.text);
        say("o que é fotossíntese?");
        r = say("IT, o que você sabe sobre isso?");
        assertFalse(r.text.contains("Não tenho essa informação guardada"), "não é uma pergunta de memória: " + r.text);
        assertNotEquals(Response.Route.MEMORY, r.route, r.toString());
    }

    @Test void aResearchResultIsSharedWithTheReminderStep() {
        Response r = say("pesquisa sobre fotossíntese e me lembra amanhã às 9");
        assertEquals(Response.Route.PLAN, r.route, r.toString());
        assertTrue(r.text.contains("Lembrete criado: Fotossíntese é o processo"), r.text);
        assertTrue(r.text.contains("24 de dezembro") && r.text.contains("09:00"), r.text);
        Run last = ai.team.recent(1).get(0);
        assertEquals(2, last.steps.size(), last.steps.toString());
        assertEquals(Role.CONHECIMENTO, last.steps.get(0).role);
        assertEquals(Role.ORGANIZADOR, last.steps.get(1).role);
        for (Assignment a : last.steps) assertEquals(Outcome.Status.COMPLETED, a.status, a.toString());
    }

    @Test void aResearchThatFindsNothingStopsThePlanWithoutInventing() {
        Response r = say("pesquisa sobre zumbeloquia de quartzimar e me lembra amanhã às 9");
        assertFalse(r.text.contains("Lembrete criado"), r.text);
        Run last = ai.team.recent(1).get(0);
        assertFalse(last.steps.isEmpty());
        assertNotEquals(Outcome.Status.COMPLETED, last.steps.get(0).status, last.steps.toString());
    }

    @Test void whatTheCameraSawBecomesTheSubject() {
        say("IT, olha para mim");
        ai.noteSeen("o que você está vendo?", "Vejo uma planta verde num vaso, perto da janela.");
        now[0] += 30_000;
        Response r = ai.handle(Request.text("IT, o que você sabe sobre isso?"), null);
        assertNotEquals(Response.Route.MEMORY, r.route, r.toString());
        assertFalse(r.text.startsWith("Sobre o que"), "o assunto é o que a câmera viu: " + r.text);
        ai.noteSeen(null, "   ");   // nothing seen changes nothing
    }

    @Test void simpleActionsAlreadyAllowedRunWithoutAConfirmation() {
        Response r = say("abre o zap, aumenta o volume e liga a lanterna");
        assertEquals(Response.Route.TOOL, r.route, r.toString());
        assertEquals(3, ran.size(), ran.toString());
        assertTrue(ran.get(2).contains("whatsapp"), "o que abre tela vai por último: " + ran);
        assertFalse(r.text.contains("confirmo"), r.text);
        r = say("aumenta o volume");
        assertEquals(Response.Route.TOOL, r.route);
        r = say("manda mensagem pra Ana dizendo oi");   // what is sensitive keeps its confirmation every time
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(ran.isEmpty(), ran.toString());
    }

    @Test void doYouRecognizeMeLooksWithTheFrontCamera() {
        for (String s : Arrays.asList("você me reconhece?", "sabe quem eu sou?", "você me reconhece pelo rosto?")) {
            DeviceCommands.Command c = DeviceCommands.parse(new tech.elonext.ai.language.Normalizer().normalize(s));
            assertNotNull(c, s);
            assertEquals(DeviceCommands.Kind.VISION, c.kind, s);
            assertEquals("front", c.arg("lens"), s);
        }
        say("IT, você me reconhece?");
        assertEquals(1, ran.size(), ran.toString());
        assertTrue(ran.get(0).contains("câmera"), ran.toString());
    }
}

