package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.Intents;
import tech.elonext.ai.language.Translator;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** T55: a língua e o texto são lidos pelo código; o modelo (falso aqui) só traduz uma linha, sem histórico nem memórias. */
class TranslatorTest {
    static void job(String said, String lang, String text) {
        Translator.Job j = Translator.parse(said);
        assertNotNull(j, said);
        assertEquals(lang, j.language, said);
        assertEquals(text, j.text, said);
    }

    @Test void readsLanguageAndExactText() {
        job("traduz para o inglês: bom dia, tudo bem?", "inglês", "bom dia, tudo bem?");
        job("Traduza para o ingles: Eu gosto de café", "inglês", "Eu gosto de café");
        job("traduz pro espanhol onde fica o banheiro?", "espanhol", "onde fica o banheiro?");
        job("tradução para o francês: \"bom apetite\"", "francês", "bom apetite");
        job("como se diz obrigado pela ajuda em inglês", "inglês", "obrigado pela ajuda");
        job("Como se fala saudade em alemão?", "alemão", "saudade");
        job("traduz good night, see you tomorrow para o português", "português", "good night, see you tomorrow");
        job("traduza para o português: I am learning to cook", "português", "I am learning to cook");
        job("traduz para crioulo haitiano: bom dia", "crioulo haitiano", "bom dia");
    }

    @Test void referencesAndOtherRequestsKeepTheChatPath() {
        for (String s : new String[] {"traduz isso para o inglês", "traduz o documento para o francês", "traduza a última resposta para o espanhol",
                "traduz para o klingon: olá", "o que significa fotossíntese", "como se diz", "quanto é 2 mais 2", "traduz"})
            assertNull(Translator.parse(s), s);
    }

    @Test void cleansTheModelLine() {
        assertEquals("Good morning", Translator.clean("Tradução: \"Good morning\""));
        assertEquals("I love coffee.", Translator.clean("I love coffee.\nComo posso ajudar?"));
        assertEquals("Hola", Translator.clean("  “Hola”  "));
    }

    @Test void translationRunsWithoutHistoryOrMemoriesAndOneLineGrammar() {
        AtomicLong now = new AtomicLong(1_800_000_000_000L);
        Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        ai.setLlmProvider(llm);
        ai.handle(Request.text("lembre que minha irmã se chama Ana"), null);
        llm.answer = "Olá, tudo certo por aqui.";
        ai.handle(Request.text("me conta uma curiosidade sobre o mar"), null);
        llm.answer = "My sister lives in São Paulo.\nComo posso ajudar?";
        Response r = ai.handle(Request.text("traduz para o inglês: minha irmã mora em São Paulo"), null);
        assertEquals(Response.Route.GENERATIVE, r.route);
        assertEquals(Intents.TRANSLATE, r.intent);
        assertEquals("My sister lives in São Paulo.", r.text, "só a primeira linha");
        assertEquals(Translator.GRAMMAR, llm.lastGrammar);
        assertTrue(llm.lastPrompt.contains("Traduza para o inglês:\nminha irmã mora em São Paulo"), llm.lastPrompt);
        assertFalse(llm.lastPrompt.contains("curiosidade"), "sem histórico da conversa");
        assertFalse(llm.lastPrompt.contains("Ana"), "sem memórias");
        assertTrue(r.sources.isEmpty());
        llm.answer = "";
        assertEquals(Response.Route.CLARIFY, ai.handle(Request.text("traduz para o inglês: bom dia"), null).route, "saída vazia pede de novo");
    }
}
