package tech.elonext.ai.app;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.os.Build;
import android.os.PowerManager;
import tech.elonext.ai.diagnostics.SelfDiagnosis;
import tech.elonext.ai.governor.*;
import tech.elonext.ai.models.*;
import tech.elonext.ai.storage.DbHealth;
import java.util.*;

/** Reads this phone for {@link SelfDiagnosis}. Reads only; what Android does not tell stays null ("não verificado"). */
final class AndroidProbes implements SelfDiagnosis.Probes {
    private final Core core;
    AndroidProbes(Core core) { this.core = core; }

    @Override public SelfDiagnosis.Facts measure() {
        SelfDiagnosis.Facts f = new SelfDiagnosis.Facts();
        Context c = core.context;
        // One reading that fails leaves only its own facts unknown.
        read(() -> microphone(c, f));
        read(() -> voice(c, f));
        read(() -> models(f));
        read(() -> f.database = DbHealth.check(core.db));
        f.databaseRecovered = core.databaseRecovered;
        read(() -> f.freeBytes = c.getFilesDir().getUsableSpace());
        read(() -> f.notificationsAllowed = Reminders.canNotify(c) && c.getSystemService(NotificationManager.class).areNotificationsEnabled());
        if (Build.VERSION.SDK_INT >= 28) read(() -> f.backgroundRestricted = c.getSystemService(ActivityManager.class).isBackgroundRestricted());
        read(() -> f.batteryOptimized = !c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()));
        read(() -> {
            DeviceSnapshot s = core.device.snapshot();
            f.batteryPercent = s.batteryPct; f.charging = s.charging; f.powerSaving = s.powerSave;
            if (Build.VERSION.SDK_INT >= 29) f.thermalStatus = s.thermal;
        });
        read(() -> f.recentCrashes = core.crashes.recent().size());
        f.safeMode = core.safeMode;
        List<String> stopped = core.ai.guardian.troubled();
        stopped.removeAll(Arrays.asList("asr", "llm", "database"));   // each has its own line
        f.stoppedParts = stopped;
        return f;
    }

    private static void read(Runnable r) { try { r.run(); } catch (RuntimeException e) { /* stays unknown */ } }

    private void microphone(Context c, SelfDiagnosis.Facts f) {
        f.microphoneAllowed = VoiceService.mayListen(c);
        AudioManager am = c.getSystemService(AudioManager.class);
        boolean mine = core.voice().listening(), silenced = false;
        List<AudioRecordingConfiguration> all = am.getActiveRecordingConfigurations();
        if (Build.VERSION.SDK_INT >= 29) for (AudioRecordingConfiguration r : all) silenced |= mine && all.size() == 1 && r.isClientSilenced();
        f.microphoneBusy = all.size() > (mine ? 1 : 0) || am.getMode() == AudioManager.MODE_IN_CALL || am.getMode() == AudioManager.MODE_IN_COMMUNICATION;
        // From Android 12 the quick-settings switch silences without a public way to read it: "open" is only known while recording.
        f.microphoneMuted = am.isMicrophoneMute() || silenced ? Boolean.TRUE : Build.VERSION.SDK_INT >= 31 && !mine ? null : Boolean.FALSE;
    }

    private void voice(Context c, SelfDiagnosis.Facts f) {
        boolean asr = false;
        for (String id : VoiceStack.ASR_ORDER) asr |= core.installer.state(id) == ModelInstaller.State.INSTALLED;
        f.recognitionInstalled = asr && core.installer.state(VoiceStack.VAD) == ModelInstaller.State.INSTALLED;
        f.recognitionPaused = core.ai.guardian.health("asr") == Guardian.Health.DOWN;
        VoiceStack v = core.voice();
        f.serviceRunning = v.state() != BackgroundEngine.State.STOPPED;
        f.lastEnd = lastEnd(c);
        f.serviceWanted = v.handsFree() || core.prefs.getBoolean(VoiceService.WANTED, false);
        for (BackgroundEngine.PauseReason r : core.background.pausedBy()) f.servicePausedBy = words(r);
    }

    /** Why the app ended before this process, as Android recorded it (11+); null when unknown. */
    static Integer lastEnd(Context c) {
        if (Build.VERSION.SDK_INT < 30) return null;
        for (android.app.ApplicationExitInfo e : c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(c.getPackageName(), 0, 8))
            if (c.getPackageName().equals(e.getProcessName())) return e.getReason();      // the main process: the engine ends by our own choice
        return null;
    }

    private static String words(BackgroundEngine.PauseReason r) {
        switch (r) {
            case GAME: return "um jogo aberto";
            case CALL: return "uma ligação";
            case THERMAL: return "o celular estar quente";
            case MEMORY: return "o celular estar sem folga para tudo que está aberto";
            default: return "um pedido seu";
        }
    }

    private void models(SelfDiagnosis.Facts f) {
        Set<String> bad = new LinkedHashSet<>();
        int n = 0; boolean talk = false;
        for (ModelSpec s : core.catalog) {
            if (core.installer.state(s.id) != ModelInstaller.State.INSTALLED) continue;
            n++; talk |= Engines.isLanguageModel(s);
            if (!core.installer.quickCheck(s)) bad.add(use(s));
        }
        f.installedModels = n; f.damagedModels = new ArrayList<>(bad);
        if (talk) { f.engineWorks = core.ai.guardian.health("llm") != Guardian.Health.DOWN; f.engineDetail = "guardião: llm " + core.ai.guardian.health("llm"); }
    }

    /** What the model is for, in the owner's words. */
    private static String use(ModelSpec s) {
        switch (String.valueOf(s.role)) {
            case "fast": case "main": case "advanced": return "a conversa";
            case "asr": return "o reconhecimento de voz";
            case "tts": return "a voz";
            case "vision": return "a visão";
            default: return "a busca nas memórias";
        }
    }
}
