package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.Reminders;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import java.io.File;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Capacidade 96 (goal-oriented planning): an open goal becomes a catalog plan, shown first, created only on "confirmo". */
class GoalPlanningTest {
    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    @TempDir File dir;
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};   // quarta, 23/12/2026, 01:26 em São Paulo
    private Intelligence ai;

    @BeforeEach void start() throws Exception {
        ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> SP);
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

    private Response say(String s) { now[0] += 60_000; return ai.handle(Request.text(s), null); }

    private static long at(int year, int month, int day, int hour) { return ZonedDateTime.of(year, month, day, hour, 0, 0, 0, SP).toInstant().toEpochMilli(); }

    /** The pending reminder whose title contains {@code words}; fails when absent. */
    private Reminders.Item reminder(String words) {
        for (Reminders.Item i : ai.reminders.pending()) if (i.title.toLowerCase(Locale.ROOT).contains(words)) return i;
        fail("sem lembrete com \"" + words + "\" em " + titles());
        return null;
    }

    private List<String> titles() { List<String> t = new ArrayList<>(); for (Reminders.Item i : ai.reminders.pending()) t.add(i.title + " @" + i.due); return t; }

    private void assertShownNotCreated(Response r) {
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.contains("confirmo"), r.text);
        assertTrue(ai.reminders.pending().isEmpty(), "nada é criado antes do \"confirmo\": " + titles());
    }

    @Test void tripPlanShowsDatesRelativeToTheTripAndCreatesNothing() {
        Response r = say("organize minha viagem para Salvador no dia 30");
        assertShownNotCreated(r);
        assertTrue(r.text.contains("Salvador"), r.text);
        assertTrue(r.text.matches("(?s).*[Ss]eparar documentos[^\\n]*27 de dezembro.*"), "3 dias antes: " + r.text);
        assertTrue(r.text.matches("(?s).*[Aa]rrumar a mala[^\\n]*29 de dezembro.*"), "na véspera: " + r.text);
    }

    @Test void tripConfirmedCreatesTheRightReminders() {
        say("organize minha viagem para Salvador no dia 30");
        Response r = say("confirmo");
        assertEquals(Response.Route.PLAN, r.route, r.toString());
        assertEquals(at(2026, 12, 27, 9), (long) reminder("separar documentos").due);
        assertEquals(at(2026, 12, 29, 19), (long) reminder("arrumar a mala").due);
        assertEquals(at(2026, 12, 30, 7), (long) reminder("viagem para salvador hoje").due);
        assertNull(reminder("checklist").due, "o checklist é uma nota, sem horário");
        assertTrue(reminder("checklist").title.contains("documentos"), titles().toString());
        assertTrue(ran.isEmpty(), "a viagem não abre app nenhum: " + ran);
        assertFalse(r.text.contains("não deu certo"), r.text);
    }

    @Test void studyPlanSearchesThePacksAndDropsStepsAlreadyPast() {
        Response r = say("me ajuda a estudar para a prova de fotossíntese na sexta");
        assertShownNotCreated(r);
        assertTrue(r.text.toLowerCase(Locale.ROOT).contains("fotossíntese"), r.text);
        assertTrue(r.text.contains("pacotes de conhecimento"), r.text);
        r = say("confirmo");
        assertEquals(Response.Route.PLAN, r.route, r.toString());
        assertTrue(r.text.contains("Fotossíntese é o processo"), "a busca nos pacotes entra no resultado: " + r.text);
        assertEquals(at(2026, 12, 23, 19), (long) reminder("exercícios").due);   // sexta 25/12 menos 2 dias
        assertEquals(at(2026, 12, 24, 19), (long) reminder("revisar").due);
        assertEquals(at(2026, 12, 25, 7), (long) reminder("prova de fotossíntese hoje").due);
        for (Reminders.Item i : ai.reminders.pending()) assertTrue(i.due == null || i.due > now[0], "nada no passado: " + titles());
        assertEquals(3, ai.reminders.pending().size(), "o resumo (3 dias antes, 22/12) já passou: " + titles());
    }

    @Test void movingWithoutADateAsksAndTheAnswerCompletesThePlan() {
        Response r = say("prepara minha mudança");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.startsWith("Para quando"), r.text);
        assertFalse(r.text.contains("confirmo"), r.text);
        assertTrue(ai.reminders.pending().isEmpty(), titles().toString());
        r = say("dia 10 de janeiro");
        assertShownNotCreated(r);
        assertTrue(r.text.contains("27 de dezembro") && r.text.contains("3 de janeiro"), "14 e 7 dias antes: " + r.text);
        say("confirmo");
        assertEquals(at(2026, 12, 27, 9), (long) reminder("caixas").due);
        assertEquals(at(2027, 1, 3, 9), (long) reminder("transferência").due);
        assertEquals(at(2027, 1, 9, 19), (long) reminder("mala com o essencial").due);
    }

    @Test void birthdayPartyOpensWhatsAppOnlyAfterTheConfirmation() {
        Response r = say("organiza a festa de aniversário da Ana no dia 9 de janeiro");
        assertShownNotCreated(r);
        assertTrue(r.text.contains("WhatsApp"), r.text);
        assertTrue(ran.isEmpty(), "nada abre antes do \"confirmo\": " + ran);
        say("confirmo");
        assertEquals(1, ran.size(), ran.toString());
        assertTrue(ran.get(0).toLowerCase(Locale.ROOT).contains("whatsapp"), ran.toString());
        assertEquals(at(2026, 12, 26, 9), (long) reminder("convidados e enviar").due);
        assertEquals(at(2027, 1, 2, 9), (long) reminder("bolo").due);
        assertTrue(reminder("bolo").title.contains("Ana"), titles().toString());
        assertEquals(at(2027, 1, 9, 9), (long) reminder("ana hoje").due);
    }

    @Test void medicalAppointmentOnThursday() {
        Response r = say("me prepara para a consulta médica de quinta");
        assertShownNotCreated(r);
        say("confirmo");
        assertEquals(at(2026, 12, 23, 19), (long) reminder("perguntas").due);
        assertEquals(at(2026, 12, 24, 7), (long) reminder("consulta médica hoje").due);
        assertNull(reminder("checklist da consulta").due);
    }

    @Test void withoutADateItAsksAndCreatesNothing() {
        for (String s : Arrays.asList("organize minha viagem para Salvador", "me ajuda a estudar para a prova de história", "organiza a festa de aniversário")) {
            Response r = say(s);
            assertEquals(Response.Route.CLARIFY, r.route, s + " → " + r);
            assertTrue(r.text.startsWith("Para quando"), r.text);
            say("deixa");
        }
        say("confirmo");
        assertTrue(ai.reminders.pending().isEmpty(), titles().toString());
    }

    @Test void aGoalOutsideTheCatalogIsRefusedWithoutInventingAPlan() {
        Response r = say("organiza meu casamento");
        assertTrue(r.text.contains("Não sei planejar"), r.text);
        assertFalse(r.text.contains("confirmo"), r.text);
        say("confirmo");
        assertTrue(ai.reminders.pending().isEmpty(), titles().toString());
        assertTrue(ran.isEmpty(), ran.toString());
    }

    @Test void withoutConfirmationNothingIsCreated() {
        say("organize minha viagem para Salvador no dia 30");
        Response r = say("não");
        assertTrue(r.text.contains("não executei"), r.text);
        say("confirmo");   // too late: the plan was cancelled
        assertTrue(ai.reminders.pending().isEmpty(), titles().toString());
        say("organiza a festa de aniversário no dia 9 de janeiro");
        say("que horas são?");   // any other answer cancels
        say("confirmo");
        assertTrue(ai.reminders.pending().isEmpty(), titles().toString());
        assertTrue(ran.isEmpty(), ran.toString());
    }

    @Test void aDateAlreadyPastIsNotPlanned() {
        Response r = say("organize minha viagem para Recife no dia 20 de dezembro de 2026");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.contains("já passou"), r.text);
        assertFalse(r.text.contains("confirmo"), r.text);
    }
}
