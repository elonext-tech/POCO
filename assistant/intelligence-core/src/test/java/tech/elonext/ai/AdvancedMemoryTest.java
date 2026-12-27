package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.6.0, etapa 40: facts told in passing (without "lembre que") are kept, and the owner's questions about phone,
 * projects and yesterday's conversation are answered from local data, without loading the model.
 */
class AdvancedMemoryTest {
    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 20, 15, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    Intelligence ai;
    FakeLlm llm = new FakeLlm();

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }

    Response ask(String text) { clock.addAndGet(1000); return ai.handle(Request.text(text), null); }

    @Test void factsToldInPassingAreKept() {
        ask("oi, meu nome é Jinho Dorval e eu uso um POCO X8 Pro");
        ask("estou trabalhando no projeto ELONEXT AI ULTRA");
        int loads = llm.loads;
        for (String q : new String[] {"Quem sou eu?", "Como eu me chamo?", "Qual é meu nome?", "Qm sou eu?"})
            assertTrue(ask(q).text.contains("Jinho Dorval"), q);
        String about = ask("Oq vc sabe sobre mim?").text;
        assertTrue(about.contains("Jinho Dorval"), about);
        String phone = ask("Qual celular eu uso?").text;
        assertTrue(phone.contains("POCO X8 Pro"), phone);
        String projects = ask("Quais são meus projetos?").text;
        assertTrue(projects.contains("ELONEXT AI ULTRA"), projects);
        assertEquals(loads, llm.loads, "perguntas simples não carregam o modelo");
    }

    @Test void yesterdayIsRecalledFromTheStoredConversation() {
        ask("lembre que meu nome é Jinho Dorval");
        ask("quanto é 12 vezes 12?");
        clock.addAndGet(Duration.ofDays(1).toMillis());
        int loads = llm.loads;
        String r = ask("Você lembra do que conversamos ontem?").text;
        assertTrue(r.contains("12 vezes 12") || r.contains("144"), r);
        assertEquals(loads, llm.loads);
    }

    @Test void passwordsAreNotStoredWithoutAuthorization() {
        ask("minha senha do banco é hunter2xyz");
        assertFalse(ask("O que você sabe sobre mim?").text.contains("hunter2xyz"));
        assertEquals(0, ai.db.count("SELECT COUNT(*) FROM memories WHERE value LIKE ? OR context LIKE ?", "%hunter2xyz%", "%hunter2xyz%"), "senha não vira memória");
    }

    @Test void ordinaryTalkIsNotMisread() {
        tech.elonext.ai.memory.FactExtractor x = new tech.elonext.ai.memory.FactExtractor();
        for (String s : new String[] {"se meu nome fosse Ana eu seria outra pessoa", "qual é meu nome?", "me chame de chefe",
                "talvez eu use um iPhone", "minha senha é 1234", "eu tenho diabetes", "eu uso muito o computador", "lembre que eu uso um Redmi"})
            assertTrue(x.contextual(s).isEmpty(), s);
        assertEquals(2, x.contextual("oi, meu nome é Ana e eu moro em Salvador").size());
    }

    @Test void aFactToldOnPurposeIsNotReplacedInPassing() {
        ask("lembre que meu nome é Jinho Dorval");
        ask("meu nome é Fulano, brincadeira");
        assertTrue(ask("Qual é meu nome?").text.contains("Jinho Dorval"));
    }
}
