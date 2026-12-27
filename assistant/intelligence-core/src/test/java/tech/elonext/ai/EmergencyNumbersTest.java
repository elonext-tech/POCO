package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.reasoning.EmergencyNumbers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T67: 0.10.0 told the owner 190 for the SAMU. These numbers no longer pass through the model. */
class EmergencyNumbersTest {
    private static String q(String s) { EmergencyNumbers.Service x = EmergencyNumbers.asked(s, false); return x == null ? null : x.number; }
    private static String call(String s) { EmergencyNumbers.Service x = EmergencyNumbers.asked(s, true); return x == null ? null : x.number; }

    @Test void numbers() {
        String[][] cases = {{"qual numero eu ligo pro SAMU", "192"}, {"Qual o número do SAMU?", "192"}, {"pra que número eu ligo pra chamar uma ambulância", "192"}, {"como eu chamo uma ambulância", "192"}, {"como ligo para o samu", "192"},
            {"telefone dos bombeiros", "193"}, {"qual é o telefone do corpo de bombeiros", "193"}, {"número da polícia", "190"}, {"que numero disco pra policia", "190"}, {"número da PRF", "191"}, {"telefone da polícia rodoviária federal", "191"},
            {"qual o número da defesa civil", "199"}, {"número pra denunciar violência contra a mulher", "180"}, {"qual o telefone do CVV", "188"}, {"numero do disque denuncia", "181"}, {"numero da policia civil", "197"}};
        for (String[] c : cases) assertEquals(c[1], q(c[0]), c[0]);
    }

    @Test void ordersToCall() {
        assertEquals("192", call("liga pro samu"));
        assertEquals("190", call("chama a polícia"));
        assertEquals("193", call("Liga para os bombeiros!"));
        assertEquals("192", call("chama uma ambulância"));
        assertNull(call("liga a luz"));
        assertNull(call("liga para minha mãe"));
    }

    @Test void whatIsNotAskingForANumber() {
        for (String s : new String[] {"o que é o SAMU", "qual o número de policiais no Brasil", "quando foi criado o samu", "qual o número da polícia e dos bombeiros", "o filme da polícia", "qual o telefone do meu amigo da polícia", "qual o número do João", "quantos bombeiros tem na cidade"})
            assertNull(q(s), s);
    }

    @Test void theAnswerNamesTheNumber() { assertTrue(EmergencyNumbers.answer(EmergencyNumbers.asked("número do samu", false)).startsWith("O SAMU, a ambulância pública: 192.")); }
}
