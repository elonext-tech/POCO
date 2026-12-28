package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.ModelRouting;
import tech.elonext.ai.governor.ModelRouting.Demand;
import tech.elonext.neural.core.Router;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** §21: light questions stay on light models, heavy ones get the advanced model the device can afford. */
class ModelRoutingTest {
    // Same ranks and RAM as assets/models.json (0.8B fast, 2B main, 4B advanced, 9B experimental).
    static final List<Router.Model> ALL = Arrays.asList(
        new Router.Model("q08", 950, 1, false), new Router.Model("q2", 2000, 2, false),
        new Router.Model("q4", 3400, 3, false), new Router.Model("q9", 6600, 4, true));
    static Router.Resources free(int mb) { return new Router.Resources(mb, 0, false, false); }

    @Test void demandFollowsTheQuestion() {
        assertEquals(Demand.LIGHT, ModelRouting.demand("oi tudo bem", 0));
        assertEquals(Demand.LIGHT, ModelRouting.demand("qual a capital da franca", 0));
        assertEquals(Demand.STANDARD, ModelRouting.demand("me conta uma curiosidade sobre os oceanos do planeta", 0));
        assertEquals(Demand.HEAVY, ModelRouting.demand("explique por que o ceu e azul", 0));
        assertEquals(Demand.HEAVY, ModelRouting.demand("compare python e java para iniciantes", 0));
        assertEquals(Demand.HEAVY, ModelRouting.demand("o que diz o contrato", 3000), "much evidence to read");
    }

    @Test void smallestModelThatMeetsTheDemand() {
        assertEquals("q08", ModelRouting.choose(ALL, free(8000), 1200, Demand.LIGHT, null, false).model.id);
        assertEquals("q2", ModelRouting.choose(ALL, free(8000), 1200, Demand.STANDARD, null, false).model.id);
        assertEquals("q4", ModelRouting.choose(ALL, free(8000), 1200, Demand.HEAVY, null, false).model.id);
        assertEquals("q2", ModelRouting.choose(ALL, free(3500), 1200, Demand.HEAVY, null, false).model.id, "4B does not fit: best below");
    }

    @Test void loadedModelIsKeptWhenGoodEnough() {
        ModelRouting.Pick p = ModelRouting.choose(ALL, free(2000), 1200, Demand.LIGHT, "q4", false);
        assertEquals("q4", p.model.id, "no reload for a light question after a heavy one");
        assertEquals("q2", ModelRouting.choose(ALL, free(8000), 1200, Demand.STANDARD, "q08", false).model.id, "too weak: switch");
    }

    @Test void deviceLimitsComeFirst() {
        assertNull(ModelRouting.choose(ALL, new Router.Resources(8000, 5, false, true), 1200, Demand.LIGHT, null, false), "thermal emergency");
        assertEquals("q08", ModelRouting.choose(ALL, new Router.Resources(8000, 0, true, true), 1200, Demand.HEAVY, null, false).model.id, "game: smallest");
        assertEquals("q4", ModelRouting.choose(ALL, free(8000), 1200, Demand.LIGHT, null, true).model.id, "Avançado: best non-experimental that fits");
        assertEquals("q9", ModelRouting.choose(ALL, new Router.Resources(8000, 0, false, true), 1200, Demand.LIGHT, null, true).model.id);
        assertNull(ModelRouting.choose(ALL, free(1500), 1200, Demand.LIGHT, null, false), "nothing fits");
    }
}
