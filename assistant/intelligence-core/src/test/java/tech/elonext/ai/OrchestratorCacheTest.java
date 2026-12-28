package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** O cache semântico no orquestrador: a mesma pergunta geral não carrega nem roda o modelo de novo. */
class OrchestratorCacheTest {
    final AtomicLong t = new AtomicLong(ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());

    Intelligence ai(FakeLlm llm) {
        Intelligence ai = new Intelligence(JdbcDb.memory(), t::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        return ai;
    }

    Response ask(Intelligence ai, String q) { t.addAndGet(60_000); return ai.handle(Request.text(q), null); }

    @Test void repeatedAndReorderedQuestionsReuseTheAnswer() {
        FakeLlm llm = new FakeLlm();
        llm.answer = "Nuuk é a capital da Groenlândia.";
        Intelligence ai = ai(llm);
        Response first = ask(ai, "Qual é a capital da Groenlândia?");
        assertEquals(Response.Route.GENERATIVE, first.route);
        assertEquals(1, llm.prompts.size());
        Response again = ask(ai, "Me diga qual a capital da Groenlândia?");
        assertEquals(first.text, again.text);
        assertEquals(1, llm.prompts.size(), "nenhuma nova geração");
        assertEquals(1, llm.loads, "nem carga do modelo");
        assertTrue(String.valueOf(again.engineStats).contains("cache semântico"), String.valueOf(again.engineStats));
        ai.clearAnswerCache();
        ask(ai, "Qual é a capital da Groenlândia?");
        assertEquals(2, llm.prompts.size());
    }

    @Test void timeSensitiveAndPersonalQuestionsAlwaysGenerate() {
        FakeLlm llm = new FakeLlm();
        Intelligence ai = ai(llm);
        ask(ai, "Qual é a música mais tocada hoje?");
        ask(ai, "Qual é a música mais tocada hoje?");
        assertEquals(2, llm.prompts.size(), "pergunta com 'hoje' não é reaproveitada");
        ask(ai, "lembre que meu cachorro se chama Thor");
        int before = llm.prompts.size();
        ask(ai, "Qual a melhor ração para o cachorro Thor?");
        ask(ai, "Qual a melhor ração para o cachorro Thor?");
        assertEquals(before + 2, llm.prompts.size(), "com memória pessoal na resposta, sem cache");
    }
}
