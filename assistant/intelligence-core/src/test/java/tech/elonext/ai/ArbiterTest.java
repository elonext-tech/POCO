package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.Arbiter;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Trabalho interativo (conversa, voz) tem prioridade: o de fundo espera entre itens e nunca roda junto. */
@SuppressWarnings("try")
class ArbiterTest {
    @Test void backgroundNeverOverlapsInteractiveWork() throws Exception {
        Arbiter a = new Arbiter(0);
        AtomicBoolean overlap = new AtomicBoolean(), stop = new AtomicBoolean();
        AtomicInteger done = new AtomicInteger();
        ExecutorService bg = Executors.newSingleThreadExecutor();
        Future<?> f = bg.submit(() -> {
            while (!stop.get() && a.yieldToInteractive(5_000)) {
                if (a.busy()) overlap.set(true);
                done.incrementAndGet();
                try { Thread.sleep(2); } catch (InterruptedException e) { return; }
            }
        });
        for (int i = 0; i < 5; i++) {
            try (Arbiter.Ticket t = a.interactive()) {
                int before = done.get();
                Thread.sleep(40);
                assertTrue(done.get() - before <= 1, "no máximo o item que já estava em andamento termina");
            }
            Thread.sleep(20);
        }
        stop.set(true);
        f.get(5, TimeUnit.SECONDS);
        bg.shutdown();
        assertFalse(overlap.get());
        assertTrue(done.get() > 5, "o fundo avança entre os turnos");
    }

    @Test void backgroundGivesUpWhenInteractiveWorkLasts() throws Exception {
        Arbiter a = new Arbiter(0);
        try (Arbiter.Ticket t = a.interactive()) {
            long t0 = System.nanoTime();
            assertFalse(a.yieldToInteractive(50), "desiste e retoma depois");
            assertTrue(System.nanoTime() - t0 >= 40_000_000L);
        }
        assertTrue(a.yieldToInteractive(50));
    }

    @Test void graceAfterATurnLetsTheFollowUpGoFirst() throws Exception {
        Arbiter a = new Arbiter(80);
        try (Arbiter.Ticket t = a.interactive()) { /* turno curto */ }
        long t0 = System.nanoTime();
        assertTrue(a.yieldToInteractive(1_000));
        assertTrue(System.nanoTime() - t0 >= 60_000_000L, "espera a carência depois do turno");
        Arbiter.Ticket t = a.interactive();
        t.close();
        t.close(); // fechar duas vezes não deixa o contador negativo
        assertFalse(a.busy());
    }

    @Test void indexingStopsWhenTheArbiterSaysSo() {
        tech.elonext.ai.core.Intelligence ai = new tech.elonext.ai.core.Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        AtomicInteger embedded = new AtomicInteger();
        ai.memory.setEmbedder(new tech.elonext.ai.rag.Embedder() {
            public String modelId() { return "fake"; }
            public int dimension() { return 2; }
            public float[] embedQuery(String t) { return new float[]{1, 0}; }
            public float[] embedDocument(String t) { embedded.incrementAndGet(); return new float[]{1, 0}; }
        });
        ai.handle(tech.elonext.ai.core.Request.text("lembre que o Thor gosta de bola"), null);
        ai.handle(tech.elonext.ai.core.Request.text("lembre que a Mel gosta de osso"), null);
        int before = embedded.get();
        assertEquals(0, ai.memory.indexPending(() -> false), "o árbitro negou: nada indexado");
        assertEquals(before, embedded.get());
        assertFalse(ai.arbiter.busy(), "o turno terminado devolveu o bilhete");
    }
}
