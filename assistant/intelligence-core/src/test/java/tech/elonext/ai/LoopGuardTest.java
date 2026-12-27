package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.LoopGuard;
import static org.junit.jupiter.api.Assertions.*;

/** §23: degenerate repetition is cut while generating; normal answers pass untouched. */
class LoopGuardTest {
    static boolean loops(String text) {
        LoopGuard g = new LoopGuard();
        StringBuilder b = new StringBuilder();
        for (char c : text.toCharArray()) { b.append(c); if (g.feed(b)) return true; }   // fed piece by piece, as streamed
        return false;
    }

    @Test void sentenceLoopIsCaughtAndTrimmed() {
        String loop = "O céu é azul por causa da dispersão. A luz azul se espalha mais. A luz azul se espalha mais. A luz azul se espalha mais. A luz";
        assertTrue(loops(loop));
        assertEquals("O céu é azul por causa da dispersão. A luz azul se espalha mais.", LoopGuard.trim(loop));
    }

    @Test void phraseLoopWithoutPunctuationIsCaught() {
        assertTrue(loops("Claro! Posso ajudar e depois disso e depois disso e depois disso e depois disso"));
    }

    @Test void normalAnswersAreNotLoops() {
        assertFalse(loops("Bom dia! Hoje está ensolarado. Leve água e protetor solar."));
        assertFalse(loops("Passos:\n1. Ligue o forno.\n2. Misture os ingredientes.\n3. Asse por 30 minutos.\n"));
        assertFalse(loops("Sim, sim. Sim, sim. Sim, sim. Pode deixar."), "short repeats are not loops");
        assertFalse(loops("Ana tem 3 maçãs, Bia tem 3 maçãs e Carla tem 3 maçãs."));
        String ok = "Primeiro ponto importante. Segundo ponto importante.";
        assertEquals(ok, LoopGuard.trim(ok));
    }
}
