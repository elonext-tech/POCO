package tech.elonext.ai.voice;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EarLadderTest {
    private final AtomicInteger open = new AtomicInteger(), most = new AtomicInteger();

    private class Fake implements EarLadder.Ear {
        final String id; final boolean local;
        volatile String missing, says = "texto"; volatile EarLadder.Unheard fails; volatile boolean hangs, stubborn, breaks;
        volatile long patience; volatile int calls; final CountDownLatch free = new CountDownLatch(1);
        Fake(String id, boolean local) { this.id = id; this.local = local; }
        @Override public String id() { return id; }
        @Override public boolean local() { return local; }
        @Override public String missing() { return missing; }
        @Override public long patienceMs(int ms) { return patience; }
        @Override public String hear(float[] pcm, int sr, String names) throws EarLadder.Unheard {
            calls++;
            most.accumulateAndGet(open.incrementAndGet(), Math::max);
            try {
                if (hangs) free.await();
                if (breaks) throw new IllegalStateException("x");
                if (fails != null) throw fails;
                return says;
            } catch (InterruptedException x) { return ""; }
            finally { open.decrementAndGet(); }
        }
        @Override public void cancel() { if (!stubborn) free.countDown(); }
    }

    private long now = 1_000;
    private boolean toUs = true;
    private final Fake pack = new Fake("pacote", true), phone = new Fake("celular", true), nexus = new Fake("nexus", false);
    private final EarLadder ladder = new EarLadder(() -> toUs, () -> now, pack, phone, nexus);
    private String hear() { return ladder.transcribe(new float[16000], 16000); }

    @AfterEach void close() { pack.free.countDown(); phone.free.countDown(); ladder.close(); }

    @Test void theFirstOneThatCanHearsAndTheOthersStayQuiet() {
        pack.says = "liga a lanterna";
        assertEquals("liga a lanterna", hear());
        assertEquals("pacote", ladder.id());
        assertEquals(0, phone.calls + nexus.calls);
        assertNull(ladder.trouble());
    }

    @Test void withoutThePackThePhoneHears() {
        pack.missing = "o pacote não está instalado"; phone.says = "que horas são";
        assertEquals("que horas são", hear());
        assertEquals("celular", ladder.id());
        assertEquals(0, pack.calls);
        assertEquals("o pacote não está instalado", ladder.state().get("pacote"));
    }

    @Test void aFailureGoesDownOneStepAndIsWrittenDown() {
        pack.breaks = true; phone.fails = new EarLadder.Unheard("o português não está baixado", true); nexus.says = "abre o mapa";
        assertEquals("abre o mapa", hear());
        assertEquals(3, ladder.tries().size());
        assertEquals("o português não está baixado", ladder.tries().get(1).why);
        assertEquals("", ladder.tries().get(2).why);
        assertNull(ladder.trouble());
    }

    @Test void silenceIsAnAnswerAndGoesNoFurther() {
        pack.says = "";
        assertEquals("", hear());
        assertNull(ladder.trouble(), "ouviu e não entendeu: não é defeito");
        assertEquals(0, phone.calls + nexus.calls);
    }

    @Test void onlyWhatWasSaidToTheAssistantLeavesThePhone() {
        pack.missing = "x"; phone.missing = "y"; toUs = false;
        assertEquals("", hear());
        assertEquals(0, nexus.calls);
        assertEquals("x", ladder.trouble());
        assertNull(ladder.first(false));
        toUs = true;
        hear();
        assertEquals(1, nexus.calls);
    }

    @Test void theLateOneIsStoppedBeforeTheNextStarts() {
        pack.hangs = true; pack.patience = 60;
        assertEquals("texto", hear());
        assertEquals("celular", ladder.id());
        assertEquals(EarLadder.LATE, ladder.tries().get(0).why);
        assertEquals(1, most.get(), "nunca dois ao mesmo tempo");
    }

    @Test void theOneThatWillNotStopIsLeftOutUntilItDoes() throws Exception {
        pack.hangs = pack.stubborn = true; pack.patience = 40;
        hear();
        now += EarLadder.MAX_REST_MS * 2;
        hear();
        assertEquals(1, pack.calls);
        pack.hangs = false; pack.free.countDown();
        for (int i = 0; i < 200 && !ladder.first(true).id().equals("pacote"); i++) Thread.sleep(10);
        hear();
        assertEquals(2, pack.calls);
    }

    @Test void whatFailedRestsLongerEachTimeAndComesBackByItself() {
        pack.fails = new EarLadder.Unheard("sem resposta", false);
        hear(); hear();
        assertEquals(1, pack.calls, "descansando");
        now += EarLadder.REST_MS + 1; hear();
        assertEquals(2, pack.calls);
        now += EarLadder.REST_MS + 1; hear();
        assertEquals(2, pack.calls, "o segundo descanso é maior");
        now += EarLadder.REST_MS + 1; pack.fails = null; hear();
        assertEquals("pacote", ladder.id(), "voltou sozinho");
    }

    @Test void theOnlyOneLeftIsTriedEvenResting() {
        phone.missing = nexus.missing = "não há"; pack.fails = new EarLadder.Unheard("sem resposta", false);
        hear();
        assertEquals("sem resposta", ladder.trouble());
        pack.fails = null;
        assertEquals("texto", hear());
        assertNull(ladder.trouble());
    }

    @Test void whatNeedsAChangeWaitsForIt() {
        phone.missing = nexus.missing = "não há"; pack.fails = new EarLadder.Unheard("falta o idioma", true);
        hear(); pack.fails = null; now += EarLadder.MAX_REST_MS * 9;
        hear();
        assertEquals("falta o idioma", ladder.trouble());
        assertEquals(1, pack.calls);
        ladder.refresh();
        assertEquals("texto", hear());
    }

    @Test void nobodyToHearSaysWhatIsMissing() {
        pack.missing = "o pacote não está instalado"; phone.missing = "o Android não reconhece português"; nexus.missing = "desligada";
        assertEquals("", hear());
        assertEquals("o pacote não está instalado", ladder.trouble());
        assertFalse(ladder.ready());
        assertTrue(ladder.tries().isEmpty());
        assertEquals("nenhum", new EarLadder(() -> true, () -> 0, new ArrayList<EarLadder.Ear>(List.of()).toArray(new EarLadder.Ear[0])).id());
    }

    @Test void cancelFreesTheOneListening() throws Exception {
        pack.hangs = true; pack.patience = 20_000;
        Thread t = new Thread(this::hear); t.start();
        for (int i = 0; i < 200 && pack.calls == 0; i++) TimeUnit.MILLISECONDS.sleep(5);
        ladder.cancel();
        t.join(2_000);
        assertFalse(t.isAlive());
    }
}
