package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.EngineProcess;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.governor.ResourceGovernor.Budget;
import tech.elonext.ai.governor.ResourceGovernor.Profile;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Capabilities 108 (state awareness, the pure part: the measured RAM, heat and battery drive the decisions) and 129
 * (adaptive threads: the thread count and the context follow the budget, and reach the engine as a THREADS line).
 * The Android side (DeviceMonitor reading ActivityManager, PowerManager and BatteryManager; Engines resending the
 * threads to a loaded model) is not exercised here.
 */
class AdaptiveThreadsTest {
    final ResourceGovernor g = new ResourceGovernor();

    static DeviceSnapshot device(int avail, boolean low, int thermal, int battery, boolean charging, boolean powerSave, int cores) {
        return new DeviceSnapshot(8192, avail, low, thermal, battery, charging, powerSave, false, cores, 900);
    }

    @Test void heatLowersThreadsAndContextStepByStep() {
        int[] threads = new int[7];
        for (int t = 0; t <= 6; t++) {
            Budget b = g.budget(device(5000, false, t, 80, false, false, 8), Profile.AUTO);
            threads[t] = b.threads;
            if (t > 0) assertTrue(threads[t] <= threads[t - 1], "mais calor nunca dá mais threads: " + Arrays.toString(threads));
            if (t >= 3) { assertEquals(Profile.THERMAL, b.effective); assertEquals(2048, b.contextTokens); assertFalse(b.allowIndexing); }
        }
        assertEquals(4, threads[0], "frio: metade dos 8 núcleos");
        assertEquals(2, threads[3]);
        assertEquals(1, threads[4]);
        Budget critical = g.budget(device(5000, false, 5, 80, false, false, 8), Profile.ADVANCED);
        assertEquals(Profile.THERMAL, critical.effective, "o calor vence a escolha manual");
        assertEquals(0, critical.maxModelRamMb);
        assertFalse(critical.allowGeneration, "térmico crítico: nenhum modelo");
    }

    @Test void lowBatteryAndPowerSaveSwitchToEconomy() {
        Budget full = g.budget(device(5000, false, 0, 80, false, false, 8), Profile.AUTO);
        Budget low = g.budget(device(5000, false, 0, 15, false, false, 8), Profile.AUTO);
        Budget saver = g.budget(device(5000, false, 0, 80, false, true, 8), Profile.AUTO);
        Budget lowCharging = g.budget(device(5000, false, 0, 15, true, false, 8), Profile.AUTO);
        assertEquals(Profile.SMART, full.effective);
        assertEquals(Profile.ECONOMIC, low.effective, low.toString());
        assertEquals(Profile.ECONOMIC, saver.effective, saver.toString());
        assertEquals(Profile.SMART, lowCharging.effective, "carregando, a bateria baixa não força economia");
        for (Budget b : new Budget[] {low, saver}) {
            assertTrue(b.threads < full.threads, b.toString());
            assertTrue(b.contextTokens < full.contextTokens, b.toString());
            assertTrue(b.maxModelRamMb <= 900, b.toString());
            assertFalse(b.allowIndexing, "fora da tomada não indexa");
        }
    }

    @Test void freeRamBoundsTheModelAndLowMemoryStopsGeneration() {
        int reserve = ResourceGovernor.reserveMb(device(0, false, 0, 80, true, false, 8));
        int last = Integer.MAX_VALUE;
        for (int avail : new int[] {7000, 5000, 3500, 2500, 2000, 1500, 1000}) {
            Budget b = g.budget(device(avail, false, 0, 80, true, false, 8), Profile.SMART);
            assertTrue(b.maxModelRamMb >= 0 && b.maxModelRamMb <= Math.max(0, avail - reserve), avail + ": " + b);
            assertTrue(b.maxModelRamMb <= last, "menos RAM livre nunca dá mais memória ao modelo");
            last = b.maxModelRamMb;
            assertEquals(b.maxModelRamMb > 400 || avail - reserve > 400, b.allowGeneration, b.toString());
        }
        Budget pressed = g.budget(device(6000, true, 0, 80, true, false, 8), Profile.ADVANCED);
        assertTrue(pressed.maxModelRamMb <= 300, "o sistema avisou memória baixa: " + pressed);
        assertFalse(pressed.allowGeneration);
    }

    @Test void threadsStayWithinTheCoresAndTheEngineLimits() {
        for (int cores = 1; cores <= 12; cores++)
            for (Profile p : Profile.values())
                for (int t = 0; t <= 6; t++)
                    for (boolean saver : new boolean[] {false, true}) {
                        Budget b = g.budget(device(5000, false, t, 50, false, saver, cores), p);
                        assertTrue(b.threads >= 1 && b.threads <= 16, "elxengine aceita 1..16: " + b);
                        assertTrue(b.threads <= cores, cores + " núcleos, " + p + ", térmico " + t + ": " + b);
                        assertTrue(b.contextTokens >= 2048 && b.contextTokens <= 8192, b.toString());
                    }
    }

    /** A provider that records the budget of every load, like the app's Engines (which resends the threads). */
    static final class Recording implements LlmProvider {
        final FakeLlm llm = new FakeLlm();
        final List<Budget> budgets = new ArrayList<>();
        final List<Integer> threadsSent = new ArrayList<>();
        @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model("leve", 500, 1, false)); }
        @Override public LlmEngine acquire(String id, Budget b) { budgets.add(b); threadsSent.add(b.threads); llm.setThreads(b.threads, b.threads); return llm; }
        @Override public String template(String id) { return "chatml"; }
    }

    @Test void eachRequestUsesTheBudgetOfTheDeviceAsItIsNow() {
        ZoneId sp = ZoneId.of("America/Sao_Paulo");
        long now = ZonedDateTime.of(2026, 12, 22, 15, 0, 0, 0, sp).toInstant().toEpochMilli();
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now, () -> sp);
        Recording rec = new Recording();
        ai.setLlmProvider(rec);
        AtomicReference<DeviceSnapshot> state = new AtomicReference<>(device(5000, false, 0, 80, false, false, 8));
        ai.setDevice(state::get);

        assertEquals(Response.Route.GENERATIVE, ai.handle(Request.text("me conte uma curiosidade sobre o oceano Pacífico"), null).route);
        state.set(device(5000, false, 4, 80, false, false, 8));
        assertEquals(Profile.THERMAL, ai.budget().effective, "o estado lido muda a decisão: " + ai.budget());
        assertEquals(Response.Route.GENERATIVE, ai.handle(Request.text("me conte uma curiosidade sobre a Lua"), null).route);
        state.set(device(5000, false, 0, 12, false, false, 8));
        ai.handle(Request.text("me conte uma curiosidade sobre os vulcões"), null);
        assertEquals(Arrays.asList(4, 1, 2), rec.threadsSent, "frio, quente, bateria baixa");
        assertEquals(Arrays.asList(Profile.SMART, Profile.THERMAL, Profile.ECONOMIC),
            Arrays.asList(rec.budgets.get(0).effective, rec.budgets.get(1).effective, rec.budgets.get(2).effective));
        assertEquals(4096, rec.budgets.get(0).contextTokens);
        assertEquals(2048, rec.budgets.get(1).contextTokens);

        state.set(device(5000, false, 5, 80, false, false, 8));
        Response refused = ai.handle(Request.text("me conte uma curiosidade sobre Saturno"), null);
        assertEquals(Response.Route.REFUSE, refused.route, refused.text);
        assertTrue(refused.text.contains("quente"), refused.text);
        assertEquals(3, rec.budgets.size(), "nenhum modelo carregado no calor crítico");
    }

    @Test void theThreadCountReachesTheEngineAsAControlLine(@TempDir Path dir) throws Exception {
        assumeTrue(new File("/bin/sh").canExecute(), "precisa de /bin/sh para o motor simulado");
        Path log = dir.resolve("controle.txt");
        // A stand-in for elxengine: announces READY and logs every control line until QUIT.
        String script = "echo 'READY 4096 4 0'; while IFS= read -r l; do echo \"$l\" >> \"$0\"; [ \"$l\" = QUIT ] && exit 0; done";
        EngineProcess p = EngineProcess.start(Arrays.asList("/bin/sh", "-c", script, log.toString()), 5000);
        assertEquals(4, p.threads);
        NativeLlm llm = new NativeLlm("leve", p);
        for (int thermal : new int[] {0, 3, 4}) {
            Budget b = g.budget(device(5000, false, thermal, 80, false, false, 8), Profile.AUTO);
            llm.setThreads(b.threads, b.threads);
        }
        llm.close();
        List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
        assertEquals(Arrays.asList("THREADS 4 4", "THREADS 2 2", "THREADS 1 1", "QUIT"), lines);
    }
}
