package tech.elonext.ai.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import tech.elonext.ai.agent.Routines;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Response;

import java.util.List;

/**
 * Routines on the device (T26). Time routines use one inexact alarm (no exact-alarm permission); the other triggers come
 * from the event bus. When a routine fires, only volume and media steps run in the background; anything that opens a
 * screen waits for the owner's tap on the notification, because Android does not let an app start activities from the
 * background, and the tap is also the owner's confirmation. Place routines (T64) arrive from {@link PlaceWatcher}.
 */
public final class RoutineRunner extends BroadcastReceiver {
    static final String CHANNEL = "routines";
    static final String EXTRA = "routine_id", KEY = "routine_key";

    /** Known only to this app: MainActivity is open to other apps, and only our own notification may run a routine. */
    static synchronized String key(Core core) {
        String k = core.prefs.getString(KEY, "");
        if (k.isEmpty()) { k = java.util.UUID.randomUUID().toString(); core.prefs.edit().putString(KEY, k).apply(); }
        return k;
    }

    /** Hooks the sink and schedules the next time routine; called once from Core. */
    static void install(Context c, Core core) {
        Context app = c.getApplicationContext();
        core.ai.setRoutineSink(r -> core.ioThread.execute(() -> fired(app, core, r)));
        core.ai.setRoutinesChanged(() -> schedule(app, core));
        core.ai.routines.setUsageAccess(core.device.games::allowed);
        // Unplugged while the app lives: ask Android to wake it at the next plug.
        core.ai.events.subscribe("battery.changed", "rotinas-job", e -> { if ("false".equals(e.get("charging"))) RoutineJob.armPlug(app, core); });
        core.ioThread.execute(() -> schedule(app, core));
    }

    static void schedule(Context c, Core core) {
        PlaceWatcher.sync(c, core);   // T64: place routines listen only while needed and allowed
        long next = core.ai.nextRoutineTime();
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 2, new Intent(c, RoutineRunner.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (next == Long.MAX_VALUE) am.cancel(pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
        RoutineJob.schedule(c, core);
        watchApps(c.getApplicationContext(), core);
    }

    private static final int WATCH_SECONDS = 15;
    private static java.util.concurrent.ScheduledExecutorService watcher;

    /**
     * "Quando eu abrir o …": Android has no callback for the app in front, so it is read while a routine needs it, only
     * with the usage access the owner granted, with the screen on and while this process lives (the assistant on). No
     * job or alarm wakes the phone for this.
     */
    private static synchronized void watchApps(Context app, Core core) {
        boolean need = core.ai.routines.needsForeground();
        if (!need) { if (watcher != null) { watcher.shutdownNow(); watcher = null; } return; }
        if (watcher != null) return;
        watcher = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "elx-routine-apps"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t;
        });
        android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
        watcher.scheduleWithFixedDelay(() -> {
            try {
                if (!pm.isInteractive() || !core.device.games.allowed()) return;
                core.ai.budget();   // reads the device, which publishes game.changed
                core.ai.foregroundApp(core.device.games.currentApp());
            } catch (RuntimeException e) { core.ai.audit.record("routine", "sistema", "leitura do aplicativo em uso falhou: " + e.getClass().getSimpleName()); }
        }, 1, WATCH_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Override public void onReceive(Context c, Intent intent) {
        PendingResult pr = goAsync();
        Core core = Core.get(c);
        core.ioThread.execute(() -> {
            try { core.ai.fireDueRoutines(); schedule(c, core); }
            finally { pr.finish(); }
        });
    }

    private static void fired(Context c, Core core, Routines.Routine r) {
        List<String> steps = core.ai.routines.stepsOf(r);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Rotinas", NotificationManager.IMPORTANCE_DEFAULT));
        boolean notify = Reminders.shown(c, CHANNEL);
        boolean onlyNotices = !steps.isEmpty();
        for (String s : steps) onlyNotices &= Routines.isNotice(s);
        if (onlyNotices && !notify) {
            core.ai.routines.finished(r, false, "os avisos das rotinas estão desligados no Android");
            return;
        }
        if (onlyNotices) {
            core.ai.runRoutine(r.id);
            String text = Routines.noticeText(steps.get(0), r.trigger.describe());
            nm.notify(20_000 + (int) r.id, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark)
                .setContentTitle("Aviso do ELONEXT").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build());
            return;
        }
        if (Intelligence.backgroundSafe(steps)) {
            Response res = core.ai.runRoutine(r.id);
            if (notify) nm.notify(20_000 + (int) r.id, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark)
                .setContentTitle("Rotina executada").setContentText(r.trigger.describe())
                .setStyle(new Notification.BigTextStyle().bigText(res.text)).setAutoCancel(true).build());
            return;
        }
        if (!notify) {
            core.ai.routines.finished(r, false, "os avisos das rotinas estão desligados no Android");
            core.ai.audit.record("routine", "sistema", "não avisada (avisos desligados): " + r.describe());
            return;
        }
        PendingIntent run = PendingIntent.getActivity(c, 20_000 + (int) r.id,
            new Intent(c, MainActivity.class).putExtra(EXTRA, r.id).putExtra(KEY, key(core)).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(20_000 + (int) r.id, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark)
            .setContentTitle("Rotina: toque para rodar").setContentText(r.describe())
            .setStyle(new Notification.BigTextStyle().bigText(r.describe())).setContentIntent(run).setAutoCancel(true).build());
    }
}
