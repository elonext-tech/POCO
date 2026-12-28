package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.Normalizer;
import tech.elonext.ai.memory.Identity;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Homologação física 2026-12-21 (POCO X8 Pro, 0.3.0): "Qual é meu nome?" answered "Meu nome é …", "Quem sou eu?" went
 * to the LLM, "Como eu me chamo?" answered with the assistant's identity. The owner and the assistant are now two
 * profiles chosen by grammatical perspective, answered from local memory without the model.
 */
class IdentityTest {
    static final Normalizer N = new Normalizer();
    static Identity.Query q(String s) { return Identity.resolve(N.normalize(s), s.trim().endsWith("?")); }

    static final String[] USER_NAME = {
        "Qual é meu nome?", "qual e meu nome", "Qual o meu nome?", "qual é o meu nome", "Como eu me chamo?", "como me chamo?",
        "como é que eu me chamo?", "Você sabe meu nome?", "vc sabe meu nome?", "c sabe meu nome", "sabe o meu nome?",
        "voce lembra do meu nome?", "lembra meu nome?", "me diz meu nome", "me diga o meu nome", "fala meu nome",
        "qual meu nome completo?", "qual é o meu primeiro nome?", "qual eh meu nome", "ql meu nome", "qual mue nome?",
        "qaul é meu nome?", "qual é meu nomr?", "como eu me xamo?", "cm eu me chamo", "como me chamam?",
        "como você me chama?", "Você sabe como eu me chamo?", "afinal, qual é o meu nome?", "e o meu nome?",
        "qual é o nome do usuário?", "qual é o nome do seu dono?", "repete meu nome", "confirma meu nome?",
        "ainda lembra meu nome?", "tu sabe meu nome?", "vc lembra como eu me chamo?", "meu nome, você sabe?",
    };
    static final String[] USER_WHO = {
        "Quem sou eu?", "quem sou eu", "quem eu sou?", "você sabe quem eu sou?", "vc sabe quem sou?", "sabe quem sou eu?",
        "qm sou eu?", "quem e que eu sou?", "você me conhece?", "vc me conhece?", "me reconhece?", "quem é seu dono?",
        "quem é o seu usuário?", "quem está falando com você?",
    };
    static final String[] USER_ABOUT = {
        "O que você sabe sobre mim?", "oq vc sabe sobre mim?", "o que você lembra de mim?", "o que você guardou sobre mim?",
        "me conta o que você sabe de mim", "o que sabe a meu respeito?", "o que você tem sobre mim?", "meus dados", "meu perfil",
        "me descreva",
    };
    static final String[] ASSISTANT_NAME = {
        "Qual é o seu nome?", "qual seu nome?", "como é que você se chama?", "como vc se chama?", "como se chama?", "como eu te chamo?",
        "como posso te chamar?", "diz o teu nome", "tu se chama como?", "qual o nome da IA?", "seu nome é qual?",
    };
    static final String[] ASSISTANT_WHO = {
        "Quem é você?", "quem e vc?", "quem és tu?", "o que é você?", "você é uma IA?", "vc é um robô?", "fale sobre você",
        "se apresenta", "quem te criou?",
    };
    /** Not identity: someone else's name, statements, ordinary recall and unrelated questions must not be captured. */
    static final String[] NOT_IDENTITY = {
        "qual é o nome da minha mãe?", "como se chama meu pai?", "qual o nome do meu cachorro?", "meu nome é Jinho Dorval",
        "eu me chamo Ana", "qual é a minha cor favorita?", "onde eu moro?", "quanto é 2 mais 2?", "qual é a capital da França?",
        "me chame de chefe", "quem descobriu o Brasil?", "como funciona a internet?", "quem é o presidente do Brasil?",
    };

    @Test void userNameVariationsResolveToTheOwner() {
        for (String s : USER_NAME) { Identity.Query r = q(s); assertNotNull(r, s); assertEquals("USER_NAME", r.toString(), s); }
    }

    @Test void userWhoAndAboutVariations() {
        for (String s : USER_WHO) { Identity.Query r = q(s); assertNotNull(r, s); assertEquals("USER_WHO", r.toString(), s); }
        for (String s : USER_ABOUT) { Identity.Query r = q(s); assertNotNull(r, s); assertEquals("USER_ABOUT", r.toString(), s); }
    }

    @Test void assistantQuestionsStayWithTheAssistant() {
        for (String s : ASSISTANT_NAME) { Identity.Query r = q(s); assertNotNull(r, s); assertEquals("ASSISTANT_NAME", r.toString(), s); }
        for (String s : ASSISTANT_WHO) { Identity.Query r = q(s); assertNotNull(r, s); assertEquals("ASSISTANT_WHO", r.toString(), s); }
    }

    @Test void otherQuestionsAreNotIdentity() {
        for (String s : NOT_IDENTITY) assertNull(q(s), s);
        assertTrue(USER_NAME.length + USER_WHO.length + USER_ABOUT.length >= 50, "pelo menos 50 variações pessoais");
    }

    @Test void memoriesAreTurnedToSecondPerson() {
        assertEquals("Seu nome é Jinho Dorval.", Identity.toSecondPerson("Meu nome é Jinho Dorval."));
        assertEquals("Sua cor favorita é azul.", Identity.toSecondPerson("Minha cor favorita é azul."));
        assertEquals("Você mora em Salvador.", Identity.toSecondPerson("Eu moro em Salvador."));
        assertEquals("Você gosta de açaí.", Identity.toSecondPerson("Gosto de açaí."));
        assertEquals("Você não gosta de jiló.", Identity.toSecondPerson("Não gosto de jiló."));
        assertEquals("Ana é sua irmã.", Identity.toSecondPerson("Ana é minha irmã."));
        assertEquals("O aniversário da Ana é 3 de maio.", Identity.toSecondPerson("O aniversário da Ana é 3 de maio."), "fato de terceiro fica igual");
        assertEquals("Você é engenheiro.", Identity.toSecondPerson("Eu sou engenheiro."));
        assertEquals("O trabalho do seu irmão fica longe.", Identity.toSecondPerson("O trabalho do meu irmão fica longe."), "substantivo não vira verbo");
        assertEquals("Hoje você foi ao médico.", Identity.toSecondPerson("Hoje eu fui ao médico."));
    }

    // ---- end to end, as on the phone ----

    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 0, 28, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    Intelligence ai;
    FakeLlm llm = new FakeLlm();

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }

    Response ask(String text) { clock.addAndGet(1000); return ai.handle(Request.text(text), null); }

    @Test void theFourPhoneCasesAreAnsweredFromMemoryWithoutTheModel() {
        ask("lembre que meu nome é Jinho Dorval");
        ask("lembre que eu moro em Salvador");
        ask("lembre que minha cor favorita é azul");
        int loads = llm.loads;
        Response name = ask("Qual é meu nome?");
        assertEquals("Seu nome é Jinho Dorval.", name.text);
        Response how = ask("Como eu me chamo?");
        assertEquals("Seu nome é Jinho Dorval.", how.text, "não é a identidade do assistente");
        Response who = ask("Quem sou eu?");
        assertTrue(who.text.startsWith("Você é Jinho Dorval"), who.text);
        Response about = ask("O que você sabe sobre mim?");
        assertTrue(about.text.contains("Seu nome é Jinho Dorval.") && about.text.contains("Você mora em Salvador.") && about.text.contains("Sua cor favorita é azul."), about.text);
        assertEquals(loads, llm.loads, "nenhuma dessas perguntas carrega o LLM");
        Response mine = ask("qual é a minha cor favorita?");
        assertEquals("Sua cor favorita é azul.", mine.text);
        Response you = ask("Qual é o seu nome?");
        assertEquals("Meu nome é ELONEXT.", you.text, "a identidade do assistente continua separada");
        assertTrue(ask("Quem é você?").text.startsWith("Sou ELONEXT"));
        assertEquals(loads, llm.loads);
    }

    @Test void unknownNameIsSaidHonestlyAndBridgeNeedsPermission() {
        assertTrue(ask("qual é meu nome?").text.startsWith("Ainda não sei seu nome"));
        ask("lembre que meu nome é Jinho Dorval");
        Response leak = ai.handle(new Request("x1", "qual é meu nome?", "com.exemplo.cliente", "s1", true, 64, Collections.singleton(Request.CHAT)), null);
        assertEquals(Response.Route.REFUSE, leak.route);
        assertFalse(leak.text.contains("Jinho"));
    }
}
