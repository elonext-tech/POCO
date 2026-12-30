package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.language.Casual;
import static org.junit.jupiter.api.Assertions.*;

/** Defeitos achados na preparação da homologação física: português informal, continuidade e perguntas sobre o próprio app. */
class CasualRequestsTest {
    @Test void talkAroundTheRequestIsLeftOutAndContentIsKept() {
        for (String[] c : new String[][]{{"que horas são aí mano", "que horas são"}, {"baixa o volume aí fi", "baixa o volume"}, {"mano, abre o zap", "abre o zap"},
                {"me diz a bateria rapidão pfv", "me diz a bateria"}, {"que horas são mano?", "que horas são?"}, {"bateria", "quanto de bateria"}, {"minha agenda", "o que eu tenho na agenda hoje"}, {"o que tenho hoje?", "o que eu tenho na agenda hoje"}})
            assertEquals(c[1], Casual.core(c[0]));
        for (String kept : new String[]{"valeu mano", "e aí mano", "liga para o mano", "manda mensagem para a Ana dizendo valeu mano", "anota aí: falar com o velho",
                "quem é o cara", "me lembra de ligar para meu parceiro", "abre o zap aí", "o cara mais rico do mundo é quem"})
            assertEquals(kept, Casual.core(kept));
    }

    @Test void informalReminderAndNoteKeepOnlyTheSubject() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        assertTrue(e.say("bota um lembrete aí pra amanhã às 10 pagar a conta").text.startsWith("Lembrete criado: pagar a conta —"));
        assertTrue(e.say("cria um lembrete para levar o carro na sexta às 9").text.startsWith("Lembrete criado: levar o carro — sexta"));
        assertEquals("Anotado: comprar pão.", e.say("anota aí pra mim comprar pão").text);
        Response both = e.say("anota pagar a luz e me lembra amanhã às 8");
        assertTrue(both.text.startsWith("Anotado: pagar a luz.\nLembrete criado: pagar a luz — terça"), both.text);
    }

    @Test void aReminderJustCreatedMovesInsteadOfDuplicating() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("me lembra de pagar a conta amanhã às 9");
        e.say("muda para as 10");
        assertEquals(1, e.ai.reminders.pending().size());
        assertTrue(e.say("meus lembretes").text.contains("10:00"));
    }

    @Test void identicalRemindersAreCancelledTogetherAndDifferentOnesAreAsked() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("me lembra de pagar a luz amanhã às 9");
        // Older versions kept the same reminder twice when it was asked twice.
        e.ai.db.exec("INSERT INTO tasks(title, due, status, created, source) SELECT title, due, status, created, source FROM tasks");
        assertTrue(e.say("cancela o lembrete de pagar a luz").text.startsWith("Cancelei os 2 lembretes iguais"));
        assertTrue(e.ai.reminders.pending().isEmpty());
        e.say("me lembra de pagar a luz amanhã às 9");
        e.say("me lembra de pagar a luz amanhã às 15");
        assertTrue(e.say("cancela o lembrete de pagar a luz").text.startsWith("Qual lembrete"));
        assertEquals(2, e.ai.reminders.pending().size());
    }

    @Test void questionsAboutTheAppAnswerWithoutTheModelAndMoneyIsRefused() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        assertTrue(e.say("qual modelo você tá usando").text.startsWith("Nenhum: a inteligência de conversa não fica guardada"));
        assertTrue(e.say("quanto de memória tá livre").route != Response.Route.REFUSE);
        assertTrue(e.say("transfere 50 reais pro João").text.startsWith("Eu não faço pagamentos"));
        assertTrue(e.fx.ran.stream().noneMatch(x -> x.startsWith("OPEN_APP")), e.fx.ran.toString());
        e.say("quando eu disser modo sossego, abaixa o volume");
        assertTrue(e.say("o que você aprendeu comigo").text.contains("modo sossego"));
    }

    @Test void twoShortQuestionsInOneMessage() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        Response r = e.say("que horas são e quanto de bateria");
        assertEquals(Response.Route.PLAN, r.route, r.text);
    }
}
