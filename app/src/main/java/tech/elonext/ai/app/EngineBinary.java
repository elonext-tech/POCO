package tech.elonext.ai.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

/**
 * Chooses the engine build for this CPU. The optimized build (armv8.2-a + dotprod + i8mm) is used only
 * when every core reports both features; on SIGILL (exit 132) it is disabled permanently and the
 * baseline armv8-a build is used. Both are packaged as lib*.so so Android extracts them as executables.
 */
final class EngineBinary {
    private static final String PREF = "engine", FAILED = "i8mm_failed";

    static String path(Context c) {
        File dir = new File(c.getApplicationInfo().nativeLibraryDir);
        File fast = new File(dir, "libelxengine_i8mm.so"), base = new File(dir, "libelxengine.so");
        if (fast.canExecute() && allCoresHave("i8mm", "asimddp") && !prefs(c).getBoolean(FAILED, false)) return fast.getPath();
        return base.getPath();
    }

    /** False only in the Lite app on a processor without i8mm: no language model runs there; everything else works. */
    static boolean available(Context c) { return new File(path(c)).canExecute(); }

    static boolean optimized(String path) { return path.endsWith("_i8mm.so"); }

    // T45: optional GPU (Vulkan) build, packaged from 0.9.1 (native-runtime/build-android.sh with ELX_VULKAN=1);
    // without it the switch says so and everything stays on the CPU.
    static final String GPU_ON = "gpu_offload";
    static final String NPU_ON = "npu_nnapi";

    static String gpuPath(Context c) {
        // Built against API 28: the Vulkan 1.1 entry points it links are exported by libvulkan.so from Android 9 on.
        if (android.os.Build.VERSION.SDK_INT < 28) return null;
        File f = new File(c.getApplicationInfo().nativeLibraryDir, "libelxengine_vk.so");
        return f.canExecute() ? f.getPath() : null;
    }

    static boolean gpuOn(Context c) { return prefs(c).getBoolean(GPU_ON, false); }

    static void setGpuOn(Context c, boolean on) { prefs(c).edit().putBoolean(GPU_ON, on).apply(); }

    /** NNAPI (Android 8.1+) hands the vision and voice ONNX models to the phone's NPU/DSP drivers; off by default. */
    static boolean npuAvailable() { return android.os.Build.VERSION.SDK_INT >= 27; }

    static boolean npuOn(Context c) { return npuAvailable() && prefs(c).getBoolean(NPU_ON, false); }

    static void setNpuOn(Context c, boolean on) {
        prefs(c).edit().putBoolean(NPU_ON, on).apply();
        tech.elonext.ai.onnx.OnnxSession.preferNpu(on && npuAvailable());
    }

    static tech.elonext.ai.governor.GpuOffload.Record gpuRecord(Context c, String model) {
        return tech.elonext.ai.governor.GpuOffload.Record.parse(prefs(c).getString("gpu:" + model, ""));
    }

    static void saveGpuRecord(Context c, String model, tech.elonext.ai.governor.GpuOffload.Record r) {
        prefs(c).edit().putString("gpu:" + model, r.line()).apply();
    }

    static float cpuTps(Context c, String model) { return prefs(c).getFloat("cpu_tps:" + model, 0f); }

    static void saveCpuTps(Context c, String model, double tps) { prefs(c).edit().putFloat("cpu_tps:" + model, (float) tps).apply(); }

    /** Clears what the GPU learned on this device, so the next load tries it again (owner action only). */
    static void resetGpu(Context c) {
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("gpu:")) e.remove(k);
        e.apply();
    }

    /** Called when the optimized build died on an illegal instruction. */
    static void markOptimizedFailed(Context c) { prefs(c).edit().putBoolean(FAILED, true).apply(); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREF, Context.MODE_PRIVATE); }

    static String describe(Context c) {
        String p = path(c);
        if (!available(c)) return "este aplicativo não traz motor de texto para este processador";
        return (optimized(p) ? "otimizado (armv8.2-a + dotprod + i8mm)" : "básico (armv8-a)") + (prefs(c).getBoolean(FAILED, false) ? " — otimizado desativado após falha" : "");
    }

    static boolean allCoresHave(String... features) {
        int blocks = 0;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.startsWith("Features")) continue;
                blocks++;
                String f = " " + line.substring(line.indexOf(':') + 1).trim() + " ";
                for (String x : features) if (!f.contains(" " + x + " ")) return false;
            }
        } catch (IOException e) {
            return false;
        }
        return blocks > 0;
    }
}
