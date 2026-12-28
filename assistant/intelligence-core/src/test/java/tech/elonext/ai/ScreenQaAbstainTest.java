package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The ScreenQaIT abstention rule: the wording VisualAssistant asks for ("diga que não tem certeza") counts. */
class ScreenQaAbstainTest {
    @Test void abstentionWordings() {
        assertTrue(ScreenQaIT.abstains("Não tem certeza."));
        assertTrue(ScreenQaIT.abstains("não tenho certeza"));
        assertTrue(ScreenQaIT.abstains("A idade não aparece na tela."));
        assertFalse(ScreenQaIT.abstains("Favourites"));
        assertFalse(ScreenQaIT.abstains("Tenho certeza: é $3.50"));
    }
}
