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
        for (Item i : core.ai.reminders.pending()) if (i.due != null && (next == null || i.due < next)) next = Math.max(i.due, now + 1000);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, new Intent(c, Reminders.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (next == null) am.cancel(pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
    }

    static boolean canNotify(Context c) {
        return Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onReceive(Context c, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) { schedule(c); VoiceService.back(c); Core.get(c).ai.events.publish(tech.elonext.ai.core.EventBus.DEVICE_BOOTED, "boot"); return; }
        PendingResult pr = goAsync();
        Core core = Core.get(c);
        core.ioThread.execute(() -> {
            try {
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Lembretes", NotificationManager.IMPORTANCE_HIGH));
                PendingIntent open = PendingIntent.getActivity(c, 6, new Intent(c, MainActivity.class).putExtra("screen", "lembretes"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                for (Item i : core.ai.reminders.due()) {
                    if (canNotify(c)) {
                        nm.notify((int) i.id, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark)
                            .setContentTitle("Lembrete").setContentText(i.title).setContentIntent(open).setAutoCancel(true).build());
                    }
                    core.ai.events.publish(tech.elonext.ai.core.EventBus.REMINDER_DUE, "lembretes", "id", i.id, "notified", canNotify(c));
                    core.ai.reminders.complete(i.id);   // delivered (or not deliverable): it is not shown again
                    core.ai.audit.record("reminder", "sistema", "lembrete #" + i.id + (canNotify(c) ? " notificado" : " vencido sem permissão de notificação"));
                }
                schedule(c);
            } finally { pr.finish(); }
        });
    }
}
