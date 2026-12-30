package tech.elonext.ai.app;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.content.Context;
import java.io.File;
import tech.elonext.ai.governor.CrashLoop;
import tech.elonext.ai.governor.MemoryPlan;

/**
 * Releases model memory when Android asks for it, before the system has to kill anything, and records crashes
 * (time and exception class only) so that a crash loop starts the next launch in safe mode (§14 Guardian).
 */
public final class ElxApp extends Application {
    /** Three crashes in ten minutes: the next start does nothing heavy by itself. */
    static CrashLoop crashLoop(Context c) { return new CrashLoop(new File(c.getFilesDir(), "crashes.txt"), System::currentTimeMillis, 3, 600_000L); }

    @Override public void onCreate() {
        super.onCreate();
        // Capability 124: the owner's NPU switch (NNAPI with CPU fallback) applies to every ONNX session opened from now on.
        tech.elonext.ai.onnx.OnnxSession.preferNpu(EngineBinary.npuOn(this));
        final CrashLoop crashes = crashLoop(this);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            crashes.record(e);
            if (previous != null) previous.uncaughtException(t, e);   // Android's own handler ends the process as usual
        });
        PhoneTest.afterRestart(this);   // before anything may bring the listening back
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            private int started;
            @Override public void onActivityStarted(android.app.Activity a) { started++; hiddenAt = 0; visible = true; changed(); }
            @Override public void onActivityStopped(android.app.Activity a) { if (--started <= 0) { started = 0; visible = false; changed(); hiddenAt = android.os.SystemClock.elapsedRealtime(); check.postDelayed(idle, MemoryPlan.HIDDEN_MS + 500); } }
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityResumed(android.app.Activity a) { check.removeCallbacks(idle); check.postDelayed(idle, 60_000); Core c = Core.existing(); if (c != null) c.warm(true); }
            @Override public void onActivityPaused(android.app.Activity a) { }
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(android.app.Activity a) { }
        });
    }

    private final android.os.Handler check = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile long hiddenAt;
    /** Some screen of the app is in front of the owner. */
    static volatile boolean visible;
    /** Told on the main thread when that changes: the listening service, for its capsule over other apps. */
    static Runnable watcher;
    static void changed() { Runnable r = watcher; if (r != null) r.run(); }
    /** Once a minute while something may be loaded: frees what is idle (MemoryPlan), instead of waiting for a warning that Android 14+ never sends. */
    private final Runnable idle = new Runnable() {
        @Override public void run() {
            Core c = Core.existing();
            if (c == null) return;
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
            long h = hiddenAt;
            c.ioThread.execute(() -> {
                VoiceStack v = c.voice();
                long hidden = h == 0 ? -1 : android.os.SystemClock.elapsedRealtime() - h;
                if (v.handsFree()) { v.gameInFront(c.device.games.gameInForeground()); if (MemoryPlan.restRecognizer(hidden, v.quietMs(), mi.lowMemory)) v.lighten(); }
                free(c, MemoryPlan.onIdle(hidden, v.idleMs(), v.inUse(), mi.lowMemory), -1);
            });
            check.removeCallbacks(this);
            check.postDelayed(this, 60_000);
        }
    };

    /** Applies a plan off the main thread: closing a model can take a moment. */
    private static void free(Core c, MemoryPlan p, int level) {
        StringBuilder freed = new StringBuilder();   // codes for the event bus: llm, embedder, voice
        if (p.languageModel && c.engines.unloadLlmIfIdle()) freed.append("llm");
        if (p.embedder && c.engines.unloadEmbedderIfIdle()) freed.append(freed.length() == 0 ? "" : "+").append("embedder");
        if (p.voice && c.voice().unloadIfIdle()) freed.append(freed.length() == 0 ? "" : "+").append("voice");
        // The audit log records it as the bus consumer (Intelligence); the Diagnóstico shows the event.
        if (level >= 0 || freed.length() > 0) c.ai.events.publish(tech.elonext.ai.core.EventBus.MEMORY_PRESSURE, "app", "level", level, "freed", freed.toString());
    }

    private static volatile long pressureUntil;

    /** True for a minute after Android reported memory pressure: the character stands still meanwhile. */
    static boolean memoryPressure() { return android.os.SystemClock.uptimeMillis() < pressureUntil; }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) pressureUntil = android.os.SystemClock.uptimeMillis() + 60_000;
        Core c = Core.existing();
        if (c == null) return;   // nothing was loaded: creating the core here would only use memory
        c.ioThread.execute(() -> free(c, MemoryPlan.onTrim(level, c.voice().inUse()), level));
    }
}
