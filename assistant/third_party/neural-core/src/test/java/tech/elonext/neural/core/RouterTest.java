package tech.elonext.neural.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import tech.elonext.neural.core.Router.*;

class RouterTest {
    // RAM figures are placeholders for the test, not measurements; real values come from on-device runs.
    private final Router router = new Router(0.85, 0.5, 0.15, 1_500, Arrays.asList(
            new Model("small", 900, 1, false), new Model("medium", 2_200, 2, false),
            new Model("large", 4_000, 3, false), new Model("xl", 8_000, 4, true)));
    private final Resources roomy = new Resources(12_000, 0, false, false);

    private Route r(boolean rule, int steps, String intent, double conf, double margin, boolean action) {
        return router.route(new Signal(rule, steps, intent, conf, margin, action), roomy);
    }

    @Test void cheapestCorrectLevelFirst() {
        assertEquals(Kind.DETERMINISTIC, r(true, 1, "torch.on", 1, 1, true).kind);
        assertEquals(Kind.PLANNER, r(false, 3, null, 0, 0, true).kind);
        assertEquals(Kind.SEMANTIC, r(false, 1, "torch.on", 0.93, 0.4, true).kind);
        assertEquals(Kind.GENERATIVE, r(false, 1, null, 0, 0, false).kind);
    }

    @Test void uncertainActionsAskInsteadOfGuessing() {
        assertEquals(Kind.CLARIFY, r(false, 1, "phone.dial", 0.7, 0.4, true).kind, "abaixo do aceite");
        assertEquals(Kind.CLARIFY, r(false, 1, "phone.dial", 0.9, 0.05, true).kind, "empate com a segunda intenção");
        Route ood = r(false, 1, "torch.on", 0.2, 0.1, true);
        assertEquals(Kind.CLARIFY, ood.kind);
        assertTrue(ood.reason.contains("fora"));
    }

    @Test void modelFollowsRamHeatAndGames() {
        assertEquals("large", router.model(roomy).id, "experimental fora sem permissão");
        assertEquals("xl", router.model(new Resources(12_000, 0, false, true)).id);
        assertEquals("medium", router.model(new Resources(3_800, 0, false, false)).id);
        assertEquals("small", router.model(new Resources(12_000, 0, true, true)).id, "jogo: só o menor");
        assertEquals("small", router.model(new Resources(12_000, 3, false, false)).id, "quente: só o menor");
        assertNull(router.model(new Resources(12_000, 5, false, false)), "emergência térmica: nenhum");
        assertNull(router.model(new Resources(2_000, 0, false, false)), "sem RAM: nenhum");
        assertEquals(Kind.REFUSE, router.route(new Signal(false, 1, null, 0, 0, false), new Resources(2_000, 0, false, false)).kind);
    }

    @Test void thresholdsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> new Router(0.5, 0.6, 0.1, 0, Arrays.<Model>asList()));
    }
}
