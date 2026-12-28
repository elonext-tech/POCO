package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.rag.RerankCost;
import tech.elonext.neural.core.Router;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** T67: the model is ready before the question, and a loaded recognizer does not make the answer worse. */
class ReadyModelTest {
    static final class Provider implements LlmProvider {
        final FakeLlm llm = new FakeLlm();
        final List<String> acquired = new ArrayList<>();
        int reclaimable;
        String loaded;
        @Override public List<Router.Model> installed() { return Arrays.asList(new Router.Model("leve", 950, 1, false), new Router.Model("medio", 2000, 2, false)); }
        @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { acquired.add(id); loaded = id; return llm; }
        @Override public String loadedModelId() { return loaded; }
        @Override public int reclaimableMb() { return reclaimable; }
        @Override public String template(String id) { return "chatml"; }
    }

    static DeviceSnapshot phone(int avail, int thermal, boolean game) { return new DeviceSnapshot(7500, avail, false, thermal, 80, false, false, game, 8, 300); }

    final Provider p = new Provider();
    final AtomicReference<DeviceSnapshot> state = new AtomicReference<>(phone(4000, 0, false));
    final Intelligence ai;
    {
        ZoneId sp = ZoneId.of("America/Sao_Paulo");
        long now = ZonedDateTime.of(2026, 12, 22, 15, 0, 0, 0, sp).toInstant().toEpochMilli();
        ai = new Intelligence(JdbcDb.memory(), () -> now, () -> sp);
        ai.setLlmProvider(p);
        ai.setDevice(state::get);
    }

    @Test void thePromptPreparedAheadIsTheStartOfTheRealOne() {
        assertEquals("medio", ai.prewarm(0));
        String ready = p.llm.lastPrompt;
        String system = ready.substring(0, ready.indexOf("<|im_end|>") + 11);
        Response r = ai.handle(Request.text("me conte uma curiosidade sobre o oceano Pacífico"), null);
        assertEquals(Response.Route.GENERATIVE, r.route);
        assertTrue(p.llm.lastPrompt.startsWith(system), "o começo já calculado serve para a pergunta real");
        assertEquals(Arrays.asList("medio", "medio"), p.acquired);
        assertEquals(1, ai.handle(Request.text("o que eu te disse hoje?"), null) == null ? 0 : 1);
    }

    @Test void nothingIsPreparedInAGameHotOrWithoutRoom() {
        for (DeviceSnapshot d : new DeviceSnapshot[] {phone(4000, 3, false), phone(4000, 0, true), phone(1500, 0, false)}) {
            state.set(d);
            assertNull(ai.prewarm(0), d.toString());
        }
        assertTrue(p.acquired.isEmpty());
    }

    @Test void aSmallerModelIsNotLoadedWhenTheAnswerWouldReplaceIt() {
        state.set(phone(2900, 0, false));   // 1.576 MB for models: only the light one fits now
        assertNull(ai.prewarm(690));
        assertEquals("leve", ai.prewarm(0), "sem nada a liberar, o leve é o que a resposta usaria");
    }

    @Test void memoryTheRecognizerGivesBackCountsForTheChoice() {
        state.set(phone(2900, 0, false));
        String question = "me conte uma curiosidade sobre o oceano Pacífico e as ilhas";
        ai.handle(Request.text(question), null);
        assertEquals("leve", p.acquired.get(0));
        p.loaded = null; p.reclaimable = 690;
        ai.handle(Request.text("me conte uma curiosidade sobre os vulcões e as montanhas"), null);
        assertEquals("medio", p.acquired.get(1));
    }

    @Test void theRerankerLearnsWhatItCostsHere() {
        RerankCost big = RerankCost.guess(1100), small = RerankCost.guess(350);
        assertTrue(big.estimate(8) > 1200 && small.estimate(8) < 1200);
        RerankCost slow = small.after(8, 4000);
        assertEquals(4000, slow.estimate(8), 5);
        assertEquals(slow.estimate(8), RerankCost.parse(slow.toString(), 350).estimate(8), 5);
        assertTrue(slow.after(8, 1000).estimate(8) < 4000, "uma medida melhor volta a valer");
        assertFalse(RerankCost.parse("", 350).measured);
        assertFalse(RerankCost.parse("x;y", 350).measured);
    }
}
