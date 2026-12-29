package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.Answers;
import static org.junit.jupiter.api.Assertions.*;

/** A bare refusal of the model becomes one honest sentence; an answer with content is never touched. */
class PlainDoubtTest {
    @Test void excusesBecomeOneSentence() {
        for (String s : new String[] {"Não sei.", "Não conheço o nome dessa condição.",
            "Não tenho acesso a dados sobre plantas específicas. Se você tiver uma fonte confiável, posso consultá-la para confirmar.",
            "Não tenho acesso a registros históricos sobre isso. Não posso inventar nomes ou fatos que não existam."}) {
            String a = Answers.doubt(s, "qual filosofo tomou cicuta", false);
            assertNotNull(a, s); assertTrue(a.contains("não sei") && a.contains("Capacidades › Conhecimento"), a);
            assertFalse(Answers.doubt(s, "qual filosofo tomou cicuta", true).contains("Central"));
        }
    }

    @Test void answersWithContentStay() {
        for (String s : new String[] {"Eu não sei a resposta exata, mas geralmente as pessoas têm 24 costelas.",
            "Não tenho acesso ao manual do carro. Os pneus devem ser calibrados frios.", "O tratado foi o de Versalhes.", "Não. A água ferve a 100 °C."})
            assertNull(Answers.doubt(s, "qual filosofo tomou cicuta", false), s);
        assertNull(Answers.doubt("Não sei.", "qual remedio eu disse que nao posso tomar", false));
    }
}
