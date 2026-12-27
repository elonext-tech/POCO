package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

class OutputFormTest {
    private final Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_766_400_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
    private String say(String s) { return ai.handle(Request.text(s), null).text; }

    @Test void theShapeAskedForIsKept() {
        assertEquals("48", say("Responda só com o número: quanto é 6 vezes 8?"));
        assertEquals("A CAPITAL DO PERU É LIMA.", say("Escreva tudo em letras maiúsculas: qual é a capital do Peru?"));
        assertEquals("Roma.", say("Responda em no máximo duas palavras: qual é a capital da Itália?"));
    }

    @Test void aQuestionInsideAnOrderIsNotAYesOrNo() {
        assertFalse(say("me diz rapidinho qual é a capital da Itália?").startsWith("Não"));
        assertTrue(say("Roma é a capital da França?").startsWith("Não"));
    }
}
