package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** T55: a métrica chrF usada em TranslationIT. */
class ChrFTest {
    @Test void identicalDisjointAndPartial() {
        assertEquals(100.0, ChrF.score("Good morning, how are you?", "Good morning, how are you?"), 1e-9);
        assertEquals(100.0, ChrF.score("Good  morning", "Good morning"), 1e-9, "espaços não contam");
        assertEquals(0.0, ChrF.score("xyz", "abc"), 1e-9);
        assertEquals(0.0, ChrF.score("", "abc"), 1e-9);
        double close = ChrF.score("Good morning, how are you doing?", "Good morning, how are you?");
        double far = ChrF.score("The weather is nice", "Good morning, how are you?");
        assertTrue(close > 70 && close < 100, "parecida: " + close);
        assertTrue(far < 30, "diferente: " + far);
        assertTrue(ChrF.score("Good morning", "Good morning, how are you?") < ChrF.score("Good morning, how are you", "Good morning, how are you?"),
            "recall pesa: tradução incompleta perde mais");
    }
}
