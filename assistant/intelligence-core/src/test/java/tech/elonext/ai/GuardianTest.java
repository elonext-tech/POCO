package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.LlmProvider;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.governor.CrashLoop;
import tech.elonext.ai.governor.Guardian;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.governor.Watchdog;
import tech.elonext.ai.storage.DbHealth;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Guardian step (MASTER §40): event-driven watchdog with cancel → kill escalation, crash-loop safe mode, DB health. */
class GuardianTest {
    static Guardian guardian() { return new Guardian(System::currentTimeMillis, new Random(1), 5, 600_000); }

    @Test void watchdogCancelsThenKillsAStalledTask() throws Exception {
        Guardian g = guardian();
        try (Watchdog w = new Watchdog(g, () -> System.nanoTime() / 1_000_000L)) {
            CountDownLatch cancelled = new CountDownLatch(1), killed = new CountDownLatch(1);
            Watchdog.Lease l = w.watch("llm", 60, 60, 60, cancelled::countDown, killed::countDown);
            assertTrue(cancelled.await(2, TimeUnit.SECONDS), "stall → cancel");
            assertTrue(l.cancelled());
            assertEquals(Guardian.Health.DEGRADED, g.health("llm"), g.report().toString());
            assertTrue(killed.await(2, TimeUnit.SECONDS), "cancel ignored → kill");
            assertTrue(l.killed());
            l.close();
        }
    }

    @Test void beatsKeepTheTaskAliveAndCloseStopsTheTimer() throws Exception {
        Guardian g = guardian();
        try (Watchdog w = new Watchdog(g, () -> System.nanoTime() / 1_000_000L)) {
            AtomicInteger fired = new AtomicInteger();
            Watchdog.Lease l = w.watch("llm", 150, 150, 50, fired::incrementAndGet, fired::incrementAndGet);
            for (int i = 0; i < 10; i++) { Thread.sleep(40); l.beat(); }
            assertEquals(0, fired.get(), "progress means no intervention");
            l.close();
            Thread.sleep(400);
            assertEquals(0, fired.get(), "closed lease never fires");
            assertFalse(l.cancelled());
            assertEquals(Guardian.Health.OK, g.health("llm"));
        }
    }

    /** An engine whose generation hangs until it is cancelled (or killed, if cancel is ignored). */
    static final class HangingLlm implements LlmProvider, LlmEngine {
        final boolean obeysCancel;
        final CountDownLatch stop = new CountDownLatch(1);
        volatile boolean closed, cancelled;
        HangingLlm(boolean obeysCancel) { this.obeysCancel = obeysCancel; }
        @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model("hang-2b", 1600, 2, false)); }
        @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return this; }
        @Override public String template(String id) { return "chatml"; }
        @Override public String modelId() { return "hang-2b"; }
        @Override public int contextSize() { return 4096; }
        @Override public Stats generate(String prompt, int[] marks, int max, String grammar, TokenSink sink) throws Exception {
            sink.piece("Começo ");
            stop.await(5, TimeUnit.SECONDS);
            if (closed) throw new java.io.IOException("motor encerrou durante a geração");
            return new Stats(cancelled ? "cancel" : "eos", 10, 0, 1, 1, 1, 1000);
        }
        @Override public void cancel() { cancelled = true; if (obeysCancel) stop.countDown(); }
        @Override public void reset() {}
        @Override public void setThreads(int t, int tb) {}
        @Override public boolean healthy() { return !closed; }
        @Override public void close() { closed = true; stop.countDown(); }
    }

    static Intelligence ai(HangingLlm llm) {
        AtomicLong clock = new AtomicLong(1_750_000_000_000L);
        Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        ai.setWatchdogLimits(150, 150, 150);
        return ai;
    }

    @Test void hungGenerationIsCancelledWithAnHonestMessage() {
        HangingLlm llm = new HangingLlm(true);
        Intelligence ai = ai(llm);
        long t = System.nanoTime();
        Response r = ai.handle(Request.text("escreva um parágrafo sobre o inverno em Curitiba"), null);
        assertTrue((System.nanoTime() - t) / 1_000_000L < 4000, "did not wait for the engine's own 5 s");
        assertTrue(llm.cancelled && !llm.closed, "cancel was enough");
        assertTrue(r.text.contains("sem terminar"), r.text);
        assertNotEquals(Guardian.Health.OK, ai.guardian.health("llm"), "the stall counts as a failure");
        ai.close();
    }

    @Test void engineThatIgnoresCancelIsKilledAndTheTurnEndsCleanly() {
        HangingLlm llm = new HangingLlm(false);
        Intelligence ai = ai(llm);
        Response r = ai.handle(Request.text("escreva um parágrafo sobre o inverno em Curitiba"), null);
        assertTrue(llm.closed, "escalated to kill");
        assertEquals(Response.Route.ERROR, r.route);
        assertTrue(r.engineStats.contains("parou de responder"), "o motivo técnico fica no diagnóstico: " + r.engineStats);
        assertFalse(r.text.contains("motor"), r.text);
        ai.close();
    }

    @Test void crashLoopEntersSafeModeAndTheWindowOrTheOwnerEndsIt(@TempDir File dir) {
        AtomicLong now = new AtomicLong(1_000_000);
        CrashLoop c = new CrashLoop(new File(dir, "crashes.txt"), now::get, 3, 600_000);
        assertFalse(c.safeMode());
        for (int i = 0; i < 2; i++) { c.record(new IllegalStateException("texto do usuário: segredo")); now.addAndGet(60_000); }
        assertFalse(c.safeMode(), "two crashes are not a loop");
        c.record(new OutOfMemoryError());
        assertTrue(c.safeMode(), "three in ten minutes");
        assertFalse(String.join("\n", c.recent()).contains("segredo"), "only the exception class is kept");
        now.addAndGet(600_001);
        assertFalse(new CrashLoop(new File(dir, "crashes.txt"), now::get, 3, 600_000).safeMode(), "old crashes expire");
        for (int i = 0; i < 3; i++) c.record(null);
        assertTrue(c.safeMode());
        c.clear();
        assertFalse(c.safeMode(), "the owner leaves safe mode");
    }

    @Test void databaseQuickCheck() {
        assertEquals("ok", DbHealth.check(JdbcDb.memory()));
    }
}
