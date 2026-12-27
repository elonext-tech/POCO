package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.PromptBuilder;
import tech.elonext.ai.context.PromptBuilder.Template;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/** The text each family of conversation models was trained on; a wrong mark makes a good model answer badly. */
class PromptTemplateTest {
    @Test void gemma4HasItsOwnTurnMarks() {
        PromptBuilder b = new PromptBuilder(Template.of("gemma4")).system("Regras.").turn("user", "Oi").turn("assistant", "Olá").turn("user", "E aí?");
        assertEquals("<|turn>system\nRegras.<turn|>\n<|turn>user\nOi<turn|>\n<|turn>model\nOlá<turn|>\n<|turn>user\nE aí?<turn|>\n<|turn>model\n", b.open(false));
        assertEquals("<|turn>system\nRegras.<turn|>\n".getBytes(StandardCharsets.UTF_8).length, b.marks()[0]);
    }

    @Test void anUnknownNameStaysChatMl() {
        assertEquals(Template.CHATML, Template.of(null));
        assertEquals(Template.CHATML, Template.of("chatml"));
        assertEquals(Template.GEMMA, Template.of("gemma"));
    }

    @Test void thoughtsAndMarksNeverReachTheOwner() {
        assertEquals("Resposta.", PromptBuilder.stopCleanup("<|channel>thought\npensando\n<channel|>Resposta.<turn|>"));
        assertEquals("Certo.", PromptBuilder.stopCleanup("Certo.\n<|channel>thought\nsem fim"));
    }
}
