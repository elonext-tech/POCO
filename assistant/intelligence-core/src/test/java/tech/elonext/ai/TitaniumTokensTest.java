package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.Palette;
import tech.elonext.ai.design.TitaniumTokens;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** T51: the Titanium tokens handed to the JARVIS agent are the app's own values and pass the shared rules. */
class TitaniumTokensTest {

    @Test
    void committedTokensEqualTheCode() throws Exception {
        String file = new String(Files.readAllBytes(Paths.get("..", "docs", "design", "titanium-tokens.json")), StandardCharsets.UTF_8);
        assertEquals(TitaniumTokens.json(), file, "docs/design/titanium-tokens.json ficou diferente do código: gere de novo");
        assertTrue(file.contains("\"esmeralda\": {\"$type\": \"color\", \"$value\": \"#328D72\"}"));
        assertTrue(file.contains("\"navegacao\": {\"$type\": \"duration\", \"$value\": \"" + Motion.NAV + "ms\"}"));
    }

    @Test
    void bothBrandsPassTheSameContrastRules() {
        assertEquals(Arrays.asList(), TitaniumTokens.violations(TitaniumTokens.ELONEXT));
        assertEquals(Arrays.asList(), TitaniumTokens.violations(TitaniumTokens.JARVIS));
    }

    @Test
    void aBrandThatBreaksARuleIsNamed() {
        TitaniumTokens.Brand weak = new TitaniumTokens.Brand("fraca", Palette.OBSIDIAN, Palette.CARBON, Palette.CARBON_RAISED,
            Palette.TITANIUM, Palette.STEEL, Palette.TITANIUM, Palette.EMERALD, Palette.EMERALD_ACTIVE, Palette.PLATINUM);
        List<String> v = TitaniumTokens.violations(weak);
        assertTrue(v.stream().anyMatch(s -> s.startsWith("texto sobre superfície:")), v.toString());
        assertTrue(v.stream().anyMatch(s -> s.startsWith("secundário sobre superfície elevada")), v.toString());
        assertTrue(v.stream().anyMatch(s -> s.startsWith("texto do botão sobre destaque")), v.toString());
    }
}
