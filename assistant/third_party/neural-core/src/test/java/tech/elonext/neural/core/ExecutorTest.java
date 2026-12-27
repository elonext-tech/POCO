package tech.elonext.neural.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import tech.elonext.neural.api.*;
import tech.elonext.neural.api.Outcome.Status;

class ExecutorTest {
    private final AtomicLong now = new AtomicLong(1_000);
    private final List<Long> sleeps = new ArrayList<>();
    private Executor ex;

    @BeforeEach void setUp() { ex = new Executor(now::get, sleeps::add, new Backoff(100, 1_000, new Random(7)), 2, 15_000); }
    @AfterEach void tearDown() { ex.close(); }

    /** A tool whose behaviour each test scripts. */
    static final class Fake implements Tool {
        final ToolSpec spec; final Deque<Object> script = new ArrayDeque<>(); final AtomicInteger runs = new AtomicInteger(); Boolean verify;
        Fake(ToolSpec spec) { this.spec = spec; }
        public ToolSpec spec() { return spec; }
        public Outcome run(Map<String, String> args) throws Exception {
            runs.incrementAndGet();
            Object next = script.isEmpty() ? Outcome.of(Status.COMPLETED, "ok") : script.poll();
            if (next instanceof Exception) throw (Exception) next;
            if (next instanceof Long) { Thread.sleep((Long) next); return Outcome.of(Status.COMPLETED, "tarde"); }
            return (Outcome) next;
        }
        @Override public Boolean verify(Map<String, String> args) { return verify; }
    }

    private static ToolSpec torch() {
        return ToolSpec.builder("device.torch", Risk.REVERSIBLE).arg(ArgSpec.bool("on", true)).maxAttempts(3).timeoutMs(200).build();
    }
    private static ToolSpec call() {
        return ToolSpec.builder("phone.dial", Risk.SENSITIVE).arg(ArgSpec.text("number", true, 15, "[0-9]{3,15}")).timeoutMs(200).build();
    }
    private static ToolCall c(String tool, ToolCall.Origin o, String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return new ToolCall(tool, m, null, o);
    }

    @Test void unknownToolsAndBadArgumentsNeverRun() {
        Fake t = new Fake(torch()); ex.register(t);
        assertEquals(Status.REJECTED, ex.execute(c("shell.exec", ToolCall.Origin.MODEL, "cmd", "ls"), null).status);
        assertEquals(Status.REJECTED, ex.execute(c("device.torch", ToolCall.Origin.MODEL, "on", "yes"), null).status);
        assertEquals(0, t.runs.get());
    }

    @Test void completedOnlyWithIndependentVerification() {
        Fake t = new Fake(torch()); ex.register(t);
        assertEquals(Status.REQUESTED, ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", "true"), null).status, "sem verificação");
        t.verify = true; now.addAndGet(20_000);
        assertEquals(Status.COMPLETED, ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", "true"), null).status);
        t.verify = false; now.addAndGet(20_000);
        assertEquals(Status.FAILED, ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", "true"), null).status);
    }

    @Test void sensitiveNeedsUserConfirmationAndNeverRepeats() {
        Fake t = new Fake(call()); t.verify = true; ex.register(t);
        assertEquals(Status.NEEDS_CONFIRMATION, ex.execute(c("phone.dial", ToolCall.Origin.MODEL, "number", "190"), null).status);
        assertEquals(Status.NEEDS_CONFIRMATION, ex.execute(c("phone.dial", ToolCall.Origin.MODEL, "number", "190"), (s, a) -> false).status);
        assertEquals(Status.REJECTED, ex.execute(c("phone.dial", ToolCall.Origin.ROUTINE, "number", "190"), (s, a) -> true).status, "nunca em rotina");
        assertEquals(0, t.runs.get());
        assertEquals(Status.COMPLETED, ex.execute(c("phone.dial", ToolCall.Origin.USER_RULE, "number", "190"), (s, a) -> true).status);
        assertEquals(Status.DUPLICATE, ex.execute(c("phone.dial", ToolCall.Origin.USER_RULE, "number", "190"), (s, a) -> true).status);
        assertEquals(1, t.runs.get());
        now.addAndGet(15_001);
        assertTrue(ex.execute(c("phone.dial", ToolCall.Origin.USER_RULE, "number", "190"), (s, a) -> true).ok(), "depois da janela, com nova confirmação");
    }

    @Test void reversibleTogglesAreNotDuplicatesButRedeliveredRequestsAre() {
        Fake t = new Fake(torch()); t.verify = true; ex.register(t);
        for (String on : new String[]{"true", "false", "true"})
            assertEquals(Status.COMPLETED, ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", on), null).status, "liga, desliga, liga");
        Map<String, String> args = Collections.singletonMap("on", "true");
        assertEquals(Status.COMPLETED, ex.execute(new ToolCall("device.torch", args, "req-42", ToolCall.Origin.USER_RULE), null).status);
        assertEquals(Status.DUPLICATE, ex.execute(new ToolCall("device.torch", args, "req-42", ToolCall.Origin.USER_RULE), null).status, "mesmo pedido entregue duas vezes");
        assertEquals(4, t.runs.get());
    }

    @Test void sensitiveFailureIsNotRetried() {
        Fake t = new Fake(call()); t.script.add(new Tool.TransientFailure("ocupado")); ex.register(t);
        Outcome o = ex.execute(c("phone.dial", ToolCall.Origin.USER_RULE, "number", "190"), (s, a) -> true);
        assertEquals(Status.FAILED, o.status);
        assertEquals(1, t.runs.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test void transientFailuresRetryWithBoundedJitteredBackoff() {
        Fake t = new Fake(torch()); t.verify = true;
        t.script.add(new Tool.TransientFailure("a")); t.script.add(new Tool.TransientFailure("b"));
        ex.register(t);
        Outcome o = ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", "true"), null);
        assertEquals(Status.COMPLETED, o.status);
        assertEquals(3, o.attempts);
        assertEquals(2, sleeps.size());
        assertTrue(sleeps.get(0) <= 100 && sleeps.get(1) <= 200, "full jitter dentro do teto: " + sleeps);
    }

    @Test void permanentFailureIsNotRetried() {
        Fake t = new Fake(torch()); t.script.add(new IllegalStateException("bug")); ex.register(t);
        Outcome o = ex.execute(c("device.torch", ToolCall.Origin.USER_RULE, "on", "true"), null);
        assertEquals(Status.FAILED, o.status);
        assertEquals(1, t.runs.get());
    }

    @Test void hungToolTimesOut() {
        ToolSpec spec = ToolSpec.builder("device.slow", Risk.SENSITIVE).timeoutMs(100).build();
        Fake t = new Fake(spec); t.script.add(5_000L); ex.register(t);
        long start = System.nanoTime();
        assertEquals(Status.TIMED_OUT, ex.execute(c("device.slow", ToolCall.Origin.USER_RULE), (s, a) -> true).status);
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000, "não espera a ferramenta travada");
    }

    @Test void circuitOpensAfterRepeatedFailuresAndRecoversAfterTrial() {
        ToolSpec spec = ToolSpec.builder("app.flaky", Risk.READ_ONLY).build();
        Fake t = new Fake(spec); ex.register(t);
        for (int i = 0; i < 3; i++) t.script.add(new IllegalStateException("x"));
        for (int i = 0; i < 3; i++) assertEquals(Status.FAILED, ex.execute(c("app.flaky", ToolCall.Origin.USER_RULE), null).status);
        assertEquals(Status.CIRCUIT_OPEN, ex.execute(c("app.flaky", ToolCall.Origin.USER_RULE), null).status);
        assertEquals(3, t.runs.get());
        now.addAndGet(30_000);
        assertEquals(Status.COMPLETED, ex.execute(c("app.flaky", ToolCall.Origin.USER_RULE), null).status, "tentativa de teste fecha o disjuntor");
        assertEquals(Status.COMPLETED, ex.execute(c("app.flaky", ToolCall.Origin.USER_RULE), null).status);
    }

    @Test void bulkheadRejectsInsteadOfQueueing() throws Exception {
        ToolSpec spec = ToolSpec.builder("app.busy", Risk.READ_ONLY).timeoutMs(2_000).build();
        CountDownLatch inside = new CountDownLatch(2), release = new CountDownLatch(1);
        ex.register(new Tool() {
            public ToolSpec spec() { return spec; }
            public Outcome run(Map<String, String> a) throws Exception { inside.countDown(); release.await(); return Outcome.of(Status.COMPLETED, "ok"); }
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Outcome> a = pool.submit(() -> ex.execute(c("app.busy", ToolCall.Origin.USER_RULE), null));
        Future<Outcome> b = pool.submit(() -> ex.execute(c("app.busy", ToolCall.Origin.USER_RULE), null));
        assertTrue(inside.await(2, TimeUnit.SECONDS));
        Outcome third = ex.execute(c("app.busy", ToolCall.Origin.USER_RULE), null);
        assertEquals(Status.REJECTED, third.status);
        release.countDown();
        assertTrue(a.get().ok() && b.get().ok());
        pool.shutdown();
        assertEquals(Status.COMPLETED, ex.execute(c("app.busy", ToolCall.Origin.USER_RULE), null).status, "ocupado não abre o disjuntor");
    }

    @Test void forbiddenNeverRunsAndDuplicatesAreRejected() {
        Fake f = new Fake(ToolSpec.builder("system.root", Risk.FORBIDDEN).build()); ex.register(f);
        assertEquals(Status.REJECTED, ex.execute(c("system.root", ToolCall.Origin.USER_RULE), (s, a) -> true).status);
        assertEquals(0, f.runs.get());
        ex.register(new Fake(torch()));
        assertThrows(IllegalStateException.class, () -> ex.register(new Fake(torch())), "id repetido");
    }
}
