package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.Personality;
import tech.elonext.ai.context.StyleFeedback;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.Normalizer;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

/** T33, objetivo 19: o estilo muda pelas palavras do dono, um passo por vez, com aviso e volta; nunca as regras. */
class PersonalityAdaptiveTest {
    static Response say(Intelligence ai, String t) { return ai.handle(Request.text(t), null); }

    @Test void ownerWordsMoveOneStepAndCanBeUndone() {
        JdbcDb db = JdbcDb.memory();
        Intelligence ai = new Intelligence(db, System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals(1, ai.personality().length);
        Response r = say(ai, "Responda mais curto daqui pra frente");
        assertEquals(Response.Route.RULE, r.route, r.text);
        assertTrue(r.text.contains("respostas curtas e diretas") && r.text.contains("volte ao estilo anterior"), r.text);
        assertEquals(0, ai.personality().length);
        assertTrue(say(ai, "fale menos").text.startsWith("Já estou usando"), "no limite, nada muda");
        say(ai, "pode ser mais formal");
        say(ai, "sem piadas");
        assertEquals(2, ai.personality().formality);
        assertEquals(0, ai.personality().humor);
        assertEquals(3, ai.styleChanges().size());
        String prompt = ai.personality().systemPrompt(null, null, null);
        assertTrue(prompt.contains("respostas curtas e diretas") && prompt.contains("formal") && prompt.contains("sem humor"), prompt);
        assertTrue(prompt.contains("não tem consciência") && prompt.contains("não invente"), "as regras ficam iguais");

        Intelligence reopened = new Intelligence(db, System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals(0, reopened.personality().length, "fica guardado");
        assertTrue(say(reopened, "volte ao estilo anterior").text.startsWith("Voltei"));
        assertEquals(1, reopened.personality().humor);
        say(reopened, "desfaça a mudança de estilo");
        say(reopened, "volte ao estilo anterior");
        assertEquals(1, reopened.personality().length);
        assertEquals(1, reopened.personality().formality);
        assertTrue(say(reopened, "volte ao estilo anterior").text.startsWith("Não há mudança"));
    }

    @Test void ordinaryRequestsNeverChangeTheStyle() {
        Normalizer n = new Normalizer();
        for (String s : new String[] {"resuma isso", "responda", "fale sobre o tempo amanha", "as respostas do teste", "seja feliz",
                "explique com mais detalhes", "explique fotossintese com mais detalhes", "menos de 10 reais", "fale com a maria",
                "responda a mensagem do joao", "o que e humor", "conte uma piada", "quero respostas para a prova"})
            assertNull(StyleFeedback.parse(n.normalize(s)), s);
        for (String s : new String[] {"responda mais curto", "suas respostas estão muito longas", "quero respostas mais detalhadas",
                "pode falar de um jeito mais informal", "não precisa ser tão formal", "para de piadas", "pode brincar mais"})
            assertNotNull(StyleFeedback.parse(n.normalize(s)), s);
    }

    @Test void onlyTheOwnerChangesTheStyle() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.handle(new Request("1", "responda mais curto", "com.example.cliente", "s", true, 64), null);
        assertEquals(1, ai.personality().length);
        assertTrue(ai.styleChanges().isEmpty());
        Personality p = ai.personality();
        assertEquals("ELONEXT", p.assistantName, "o nome não muda por conversa");
    }
}
