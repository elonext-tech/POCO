package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.voice.SpokenText;

import static org.junit.jupiter.api.Assertions.*;

class SpokenTextTest {
    @Test
    void symbolsThatStoppedTheAppAreSaidOrDropped() {
        assertEquals("a casa", SpokenText.safe("...a casa"));
        assertEquals("casa", SpokenText.safe("— casa"));
        assertEquals("casa", SpokenText.safe("• casa"));
        assertEquals("casa", SpokenText.safe("🙂 casa"));
        assertEquals("", SpokenText.safe("🙂"));
        assertEquals("", SpokenText.safe("..."));
        assertEquals("", SpokenText.safe(null));
        assertEquals("x ao quadrado mais y ao quadrado", SpokenText.safe("x² + y²"));
        assertEquals("Brasil, a capital é Brasília.", SpokenText.safe("Brasil — a capital é Brasília…"));
    }

    @Test
    void ordinaryAnswersAreLeftAsTheyAre() {
        for (String s : new String[]{"Bom dia! Hoje a previsão é de sol com algumas nuvens à tarde.", "São 14:30, certo?", "Custa 3,50 reais (à vista).",
                "O 5º andar, à direita: sala 2-B.", "D'Ávila não veio; volta amanhã."})
            assertEquals(s, SpokenText.safe(s));
        assertEquals("Dvorák e Soren", SpokenText.safe("Dvořák e Søren"));
        assertEquals("oi", SpokenText.safe("oi 日本"));
    }
}
