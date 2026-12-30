package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.Reminders;
import tech.elonext.ai.core.*;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** Lembretes como as pessoas falam: hora por extenso, dia do mês, repetição, repetidos e horário que já passou. */
class ReminderWordsTest {
    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    private final long[] now = {ZonedDateTime.of(2026, 12, 30, 10, 30, 0, 0, SP).toInstant().toEpochMilli()};     // quarta-feira
    private ZoneId zone = SP;
    private final Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> zone);
    { FakeLlm llm = new FakeLlm(); llm.installed = false; ai.setLlmProvider(llm); }
    private Response say(String s) { return ai.handle(Request.text(s), null); }
    private void one(String said, String title, int month, int day, int hour, int minute) {
        for (Reminders.Item i : ai.reminders.pending()) ai.reminders.cancel(i.id);
        Response r = say(said);
        assertEquals(1, ai.reminders.pending().size(), said + " → " + r.text);
        Reminders.Item i = ai.reminders.pending().get(0);
        assertEquals(title, i.title, said);
        assertEquals(ZonedDateTime.of(month == 12 ? 2026 : 2027, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli(), i.due, said + " → " + r.text);
    }

    @Test void theTimeInWordsIsUnderstoodAndDoesNotStayInTheTitle() {
        one("me lembra amanhã às oito de pagar a conta", "pagar a conta", 12, 31, 8, 0);
        one("me lembra de pagar a conta amanhã às oito e meia", "pagar a conta", 12, 31, 8, 30);
        one("me lembra amanhã às oito da noite de ligar pra mãe", "ligar pra mãe", 12, 31, 20, 0);
        one("me lembra daqui a duas horas de ver o forno", "ver o forno", 12, 30, 12, 30);
        one("me lembra na sexta às oito de ir ao banco", "ir ao banco", 1, 1, 8, 0);
        one("me lembra de lavar as duas camisas amanhã às 9", "lavar as duas camisas", 12, 31, 9, 0);
    }

    @Test void theDayOfTheMonthIsADayAndNotAnHour() {
        one("me lembra dia 5 às 10 de pagar o aluguel", "pagar o aluguel", 1, 5, 10, 0);
        one("me lembra de pagar a conta dia 5", "pagar a conta", 1, 5, 9, 0);
    }

    @Test void whatAlreadyPassedIsTheNextOneOrIsAsked() {
        one("me lembra hoje às oito de estudar", "estudar", 12, 30, 20, 0);
        ai.reminders.cancel(ai.reminders.pending().get(0).id);
        Response r = say("me lembra hoje às 9 da manhã de correr");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(ai.reminders.pending().isEmpty(), "não dispara na hora");
    }

    @Test void askedTwiceItIsOne() {
        say("me lembra amanhã às oito de pagar a conta");
        assertTrue(say("me lembra amanhã às oito de pagar a conta").text.startsWith("Você já tem esse lembrete"));
        assertEquals(1, ai.reminders.pending().size());
        say("me lembra amanhã às nove de pagar a conta");
        assertEquals(2, ai.reminders.pending().size(), "outro horário é outro lembrete");
    }

    @Test void theHourIsTheOneOfThePlaceWhereItWasSaid() {
        zone = ZoneId.of("America/Manaus");
        one("me lembra amanhã às oito de pagar a conta", "pagar a conta", 12, 31, 8, 0);
    }

    @Test void whatRepeatsIsKeptRepeatingAndOnlyOnce() {
        for (String s : new String[] {"me lembra de tomar remédio todo dia às oito", "todo dia às oito me lembra de tomar remédio"}) {
            Response r = say(s);
            assertTrue(r.text.contains("todo dia às 08:00: avisar \"tomar remédio\""), s + " → " + r.text);
        }
        assertEquals(1, ai.routines.list().size(), "pedido duas vezes, é uma rotina");
        assertTrue(say("me lembra toda terça às 9 de levar o lixo").text.contains("toda terça às 09:00: avisar \"levar o lixo\""));
        assertTrue(ai.reminders.pending().isEmpty(), "não vira um aviso único");
    }

    @Test void aRepetitionThatIsNotDoneIsSaid() {
        for (String s : new String[] {"me lembra de beber água a cada 2 horas", "me lembra todo dia 5 de pagar o aluguel", "me lembra todo mês de pagar o aluguel", "me lembra toda segunda e quarta às 9 de treinar", "me lembra todo dia de tomar remédio"}) {
            Response r = say(s);
            assertEquals(Response.Route.CLARIFY, r.route, s + " → " + r.text);
        }
        assertTrue(ai.reminders.pending().isEmpty());
        assertTrue(ai.routines.list().isEmpty());
    }
}
