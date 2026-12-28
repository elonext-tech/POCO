package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.7.0, etapa 54: informal sentences of the kind the owner writes, end to end, without any model. Written by the
 * developer together with the code (not a blind set): it proves the paths work, it does not measure accuracy.
 */
class InformalCommandsTest {
    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());

    Intelligence ai() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        return ai;
    }

    Response ask(Intelligence ai, String q) { clock.addAndGet(1000); return ai.handle(Request.text(q), null); }

    @Test void informalSentencesReachTheRightPath() {
        Intelligence ai = ai();
        ask(ai, "lembre q meu nome é Jinho Dorval");
        assertTrue(ask(ai, "qm sou eu?").text.contains("Jinho Dorval"));
        assertTrue(ask(ai, "oq vc sabe sobre mim").text.contains("Jinho Dorval"));
        assertTrue(ask(ai, "qnt é 15% de 200").text.contains("30"));
        assertTrue(ask(ai, "qnto é 12 x 12").text.contains("144"));
        Response remind = ask(ai, "me lembra de ligar pra mae amanha as 9");
        assertTrue(remind.text.toLowerCase(java.util.Locale.ROOT).contains("lembr"), remind.text);
        Response again = ask(ai, "faz dnv");
        assertTrue(again.text.toLowerCase(java.util.Locale.ROOT).contains("lembr"), "repete o último pedido: " + again.text);
    }

    @Test void aSlangLearnedTodayIsUnderstoodInACommand() {
        Intelligence ai = ai();
        ask(ai, "pdc = pode crer");   // already built in: teaching it again changes nothing
        ask(ai, "clc = calcula");
        assertTrue(ask(ai, "clc 7 x 8").text.contains("56"));
    }
}
