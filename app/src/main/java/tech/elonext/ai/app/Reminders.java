package tech.elonext.ai.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import tech.elonext.ai.agent.Reminders.Item;

/**
 * Delivers reminders created by the intelligence. Uses an inexact while-idle alarm (no special
 * permission; Android may delay it by some minutes under Doze) and a normal notification.
 */
public final class Reminders extends BroadcastReceiver {
    static final String CHANNEL = "reminders";

    static void schedule(Context c) {
        Core core = Core.get(c);
        Long next = null;
        long now = System.currentTimeMillis();
        boolean can = shown(c);     // one that could not be shown waits for the permission, not for an alarm every second
        for (Item i : core.ai.reminders.pending()) if (i.due != null && (can || i.due > now) && (next == null || i.due < next)) next = Math.max(i.due, now + 1000);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, new Intent(c, Reminders.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (next == null) am.cancel(pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
    }

    static boolean canNotify(Context c) {
        return Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean shown(Context c) { return shown(c, CHANNEL); }

    /** A notice of this kind really appears: the permission, the switch of the app and the one of the channel. */
    static boolean shown(Context c, String channel) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = nm.getNotificationChannel(channel);
        return canNotify(c) && nm.areNotificationsEnabled() && (ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    /** Android's own question, once, at the moment it matters: a reminder with a time, or the listening turned on. Outside the app the answer only says it. */
    static void ask(Context c) {
        android.content.SharedPreferences p = Core.get(c).prefs;
        String key = "asked_" + android.Manifest.permission.POST_NOTIFICATIONS;
        if (Build.VERSION.SDK_INT < 33 || canNotify(c) || !MainActivity.visible || p.getBoolean(key, false)) return;
        p.edit().putBoolean(key, true).apply();
        c.startActivity(AskPermission.of(c, android.Manifest.permission.POST_NOTIFICATIONS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** After an answer: the alarm for what it may have created, and the permission for it to appear. */
    static void after(Context c) {
        schedule(c);
        long now = System.currentTimeMillis();
        for (Item i : Core.get(c).ai.reminders.pending()) if (i.due != null && i.due > now) { ask(c); return; }
    }

    private static final String TOLD = "reminders_missed";

    @Override public void onReceive(Context c, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) { schedule(c); VoiceService.back(c); Core.get(c).ai.events.publish(tech.elonext.ai.core.EventBus.DEVICE_BOOTED, "boot"); return; }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) { schedule(c); VoiceService.back(c); return; }     // an update ends the app and its alarms
        PendingResult pr = goAsync();
        Core core = Core.get(c);
        core.ioThread.execute(() -> {
            try {
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Lembretes", NotificationManager.IMPORTANCE_HIGH));
                PendingIntent open = PendingIntent.getActivity(c, 6, new Intent(c, MainActivity.class).putExtra("screen", "lembretes"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                boolean can = shown(c);
                long told = core.prefs.getLong(TOLD, 0);
                for (Item i : core.ai.reminders.due()) {
                    if (!can && i.due <= told) continue;     // already recorded as not shown; it stays in Tarefas, late
                    if (can) {
                        nm.notify((int) i.id, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark)
                            .setContentTitle("Lembrete").setContentText(i.title).setContentIntent(open).setAutoCancel(true).build());
                    }
                    core.ai.events.publish(tech.elonext.ai.core.EventBus.REMINDER_DUE, "lembretes", "id", i.id, "notified", can);
                    if (can) core.ai.reminders.complete(i.id);   // delivered: it is not shown again
                    else core.prefs.edit().putLong(TOLD, Math.max(i.due, core.prefs.getLong(TOLD, 0))).apply();
                    core.ai.audit.record("reminder", "sistema", "lembrete #" + i.id + (can ? " notificado" : " vencido sem permissão de notificação"));
                }
                schedule(c);
            } finally { pr.finish(); }
        });
    }
}
