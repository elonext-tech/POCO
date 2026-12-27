package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T50 · objective 37: calendar events and contacts through public Android screens, always confirmed first. */
class ContactsCalendarTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    final long monday10h = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, SP).toInstant().toEpochMilli();
    final ProceduresTest.Fake fx = new ProceduresTest.Fake();
    final Intelligence ai = new Intelligence(JdbcDb.memory(), () -> monday10h, () -> SP);
    { ai.setDeviceExecutor(fx); }
    Response say(String t) { return ai.handle(Request.text(t), null); }

    @Test void anEventIsConfirmedWithItsTimeAndThenOpensTheCalendarEditor() {
        Response ask = say("Marca uma reunião com o João amanhã às 15h na agenda");
        assertEquals(Response.Route.CLARIFY, ask.route, ask.text);
        assertEquals("Confirma abrir a agenda com o evento \"Reunião com o joao\" em 22/12 às 15:00? Diga \"confirmo\" para seguir.", ask.text);
        assertTrue(fx.ran.isEmpty(), "nada abre antes da confirmação");
        Response ok = say("confirmo");
        assertEquals(Response.Route.TOOL, ok.route, ok.text);
        assertEquals(Collections.singletonList("EVENT"), fx.ran);
    }

    @Test void eventWordsAndDaysAreParsedAndAMissingTimeIsAskedBack() {
        DeviceCommands.Command c = DeviceCommands.parse("agenda uma consulta no dentista na sexta as 9h");
        assertEquals(DeviceCommands.Kind.EVENT, c.kind);
        assertEquals("Consulta no dentista", c.arg("title"));
        assertTrue(c.sensitive);
        assertEquals("Compromisso", DeviceCommands.parse("cria um compromisso para amanha").arg("title"));
        assertEquals("Aniversario da ana", DeviceCommands.parse("coloca na agenda um evento chamado aniversario da ana dia 28 as 20h").arg("title"));
        Response past = say("marca um evento chamado prova hoje as 8h");
        assertEquals(Response.Route.CLARIFY, past.route);
        assertTrue(past.text.startsWith("Para quando é o evento"), past.text);
        assertNull(DeviceCommands.parse("me lembra amanha as 15h de pagar a conta"), "lembrete continua sendo lembrete");
    }

    @Test void aContactIsChosenByTheOwnerInTheAndroidPicker() {
        Response ask = say("Liga para a Ana");
        assertEquals(Response.Route.CLARIFY, ask.route, ask.text);
        assertTrue(ask.text.contains("abrir a lista de contatos do Android para você escolher ana e depois abrir o discador"), ask.text);
        assertTrue(fx.ran.isEmpty());
        say("confirmo");
        assertEquals(Collections.singletonList("CONTACT"), fx.ran);
        assertEquals("sms", DeviceCommands.parse("manda mensagem pro joao").arg("action"));
        assertEquals(DeviceCommands.Kind.DIAL, DeviceCommands.parse("liga para 11 98765 4321").kind, "com número continua o discador direto");
        assertNull(DeviceCommands.parse("liga para mim"));
    }

    @Test void neitherEntersRoutinesNorRunsForClientApps() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        Response r = e.say("todo dia as 8h liga para a ana");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        Response client = ai.handle(new Request("c1", "liga para a ana", "com.exemplo.cliente", "s", true, 256, Request.ALL), null);
        assertFalse(client.text.startsWith("Confirma"), client.text);
        ai.handle(new Request("c2", "confirmo", "com.exemplo.cliente", "s", true, 256, Request.ALL), null);
        assertTrue(fx.ran.isEmpty(), "app cliente não abre contatos nem agenda");
    }
}
