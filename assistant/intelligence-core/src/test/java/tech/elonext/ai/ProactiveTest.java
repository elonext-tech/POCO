package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 70: when the assistant may speak first, and what it learns from the answer. */
class ProactiveTest {
    private static final ZoneId Z = ZoneId.of("America/Sao_Paulo");
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {at(2026, 12, 14, 10, 0)};
    private Intelligence ai;
    private static long at(int y, int m, int d, int h, int min) { return ZonedDateTime.of(y, m, d, h, min, 0, 0, Z).toInstant().toEpochMilli(); }

    @BeforeEach void start() {
        ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> Z);
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.singletonMap("Spotify", "com.spotify.music"); }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
    }
    private Response say(String s) { now[0] += 1_000; return ai.handle(Request.text(s), null); }

    @Test void prioritiesInOrderWithTheReason() {
        assertTrue(say("o que eu tenho de mais importante hoje?").text.contains("nada marcado"));
        ai.reminders.create("Comprar pão", null, "t");
        ai.reminders.create("Dentista", at(2026, 12, 14, 15, 0), "t");
        ai.reminders.create("Pagar a conta", at(2026, 12, 13, 8, 0), "t");
        ai.reminders.create("Viagem", at(2026, 12, 20, 8, 0), "t");
        String t = say("o que eu tenho de mais importante hoje?").text;
        assertTrue(t.startsWith("O mais importante hoje é Pagar a conta: já passou da hora (ontem às 8h)"), t);
        assertTrue(t.indexOf("Dentista") < t.indexOf("Comprar pão") && t.contains("hoje às 15h"), t);
        assertFalse(t.contains("Viagem"), t);
        for (String s : Arrays.asList("qual é a minha prioridade hoje", "o que é mais urgente agora?", "por onde eu começo hoje?")) assertEquals("priority", say(s).intent, s);
    }

    @Test void limitsIntervalAndSilence() {
        for (int i = 0; i < 6; i++) ai.reminders.create("Coisa " + i, at(2026, 12, 13, 8, i), "t");
        assertNotNull(ai.nextNotice());
        assertNull(ai.nextNotice(), "intervalo mínimo");
        now[0] += 2 * 3_600_000L + 1; assertNotNull(ai.nextNotice());
        now[0] += 2 * 3_600_000L + 1; assertNotNull(ai.nextNotice());
        now[0] += 2 * 3_600_000L + 1; assertNull(ai.nextNotice(), "três por dia");
        now[0] = at(2026, 12, 15, 5, 0); assertNull(ai.nextNotice(), "silêncio das 22h às 7h");
        now[0] = at(2026, 12, 15, 9, 0); assertNotNull(ai.nextNotice());
        say("não me avisa nada entre 8 e 20"); now[0] = at(2026, 12, 16, 12, 0); assertNull(ai.nextNotice());
        now[0] = at(2026, 12, 16, 21, 0); assertNotNull(ai.nextNotice());
        say("para de me dar sugestões"); now[0] = at(2026, 12, 17, 21, 0); assertNull(ai.nextNotice());
        say("no máximo 1 aviso por dia".replace("aviso", "avisos")); now[0] = at(2026, 12, 18, 21, 0); assertNotNull(ai.nextNotice());
        assertTrue(ran.isEmpty(), "avisar nunca executa");
    }

    @Test void refusedTwiceItStopsAndMuteStopsAtOnce() {
        ai.reminders.create("Trocar o óleo", at(2026, 12, 10, 8, 0), "t");
        assertNotNull(ai.nextNotice()); assertTrue(say("agora não").text.contains("outra hora"));
        now[0] = at(2026, 12, 15, 10, 0); assertNotNull(ai.nextNotice(), "uma recusa não encerra");
        assertTrue(say("não").text.contains("não sugiro mais"));
        now[0] = at(2026, 12, 16, 10, 0); assertNull(ai.nextNotice());
        ai.reminders.create("Lavar o carro", at(2026, 12, 15, 8, 0), "t");
        assertNotNull(ai.nextNotice()); assertTrue(say("não me avisa mais disso").text.startsWith("Certo"));
        now[0] = at(2026, 12, 17, 10, 0); assertNull(ai.nextNotice());
        say("pode voltar a me dar sugestões"); assertNotNull(ai.nextNotice());
    }

    @Test void aHabitIsOfferedAndOnlyTheYesRunsIt() {
        for (int d = 7; d < 14; d++) { now[0] = at(2026, 12, d, 10, 0); say("abre o Spotify"); }
        ran.clear(); now[0] = at(2026, 12, 14, 10, 5);
        Proactive.Notice n = ai.nextNotice();
        assertNotNull(n); assertTrue(n.item.text().contains("você costuma fazer isso por volta das 10h"), n.item.text());
        assertTrue(ran.isEmpty(), "nunca sozinho");
        say("sim"); assertEquals(Collections.singletonList("abrir spotify"), ran);
        now[0] = at(2026, 12, 14, 10, 30); assertTrue(ai.dueToday().isEmpty(), "já feito hoje");
        ran.clear(); say("sim"); assertTrue(ran.isEmpty(), "um sim só responde uma vez");
    }

    @Test void aTaskLeftHalfwayIsOffered() {
        long t = ai.openTasks.begin("comando", "modo foco", Arrays.asList("silencia o som", "abre o Spotify"));
        ai.openTasks.start(t, 0); ai.openTasks.step(t, 0, OpenTasks.DONE, ""); ai.openTasks.state(t, OpenTasks.INTERRUPTED);
        Proactive.Notice n = ai.nextNotice();
        assertTrue(n.item.text().contains("ficou pela metade"), n.item.text());
        assertEquals(Response.Route.PLAN, ai.answerNotice(n.id, true).route);
        assertEquals(Collections.singletonList("abrir spotify"), ran);
        ai.answerNotice(n.id, true); assertEquals(1, ran.size(), "tocar duas vezes não repete");
    }

    @Test void theMuteButtonSilencesTheSubject() {
        ai.reminders.create("Trocar o óleo", at(2026, 12, 10, 8, 0), "t");
        ai.muteNotice(ai.nextNotice().id);
        now[0] = at(2026, 12, 15, 10, 0); assertNull(ai.nextNotice());
    }
}
