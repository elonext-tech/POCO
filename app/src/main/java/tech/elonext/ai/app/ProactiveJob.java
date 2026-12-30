package tech.elonext.ai.app;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.graphics.drawable.Icon;
import tech.elonext.ai.agent.Proactive;

/**
 * Asks the core about once an hour whether there is something worth saying (module 70) and shows it as a quiet
 * notification with "Sim", "Agora não" and "Não avisar mais". The limits, the silence and the choice are the core's
 * ({@link Proactive}); this never runs anything by itself.
 */
public final class ProactiveJob extends JobService {
    static final int ID = 4104;
    static final String CHANNEL = "proactive", NEWS = "noticias", NOTICE = "notice_id";
    private static final String MUTE = "mute";
    private static final int NOTE = 30_000;

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(ID) != null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, ProactiveJob.class)).setPeriodic(60 * 60_000L).setRequiresBatteryNotLow(true).setPersisted(true).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        Core core = Core.get(this);
        if (core.safeMode || !Reminders.canNotify(this)) return false;   // a notice nobody sees must not count for the day
        core.ioThread.execute(() -> {
            try { if (!core.device.snapshot().game && !core.voice().inUse()) { if (Reminders.shown(this, CHANNEL)) show(this, core.ai.nextNotice()); if (Reminders.shown(this, NEWS)) news(this, core.ai.day.nextNews()); } }
            catch (RuntimeException e) { core.ai.audit.record("proactive", "job", "aviso falhou: " + e.getClass().getSimpleName()); }
            jobFinished(params, false);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return false; }

    private static void show(Context c, Proactive.Notice n) {
        if (n == null) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Sugestões do ELONEXT", NotificationManager.IMPORTANCE_LOW));
        String text = n.item.text();
        PendingIntent open = PendingIntent.getActivity(c, 7, new Intent(c, MainActivity.class).putExtra("screen", n.item.offer == null ? "lembretes" : "conversa"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark).setContentTitle("ELONEXT").setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).setTimeoutAfter(6 * 60 * 60_000L);
        // "Sim" needs something visible: from Android 12 a receiver of a notification may not open an app.
        if (n.item.offer != null) b.addAction(new Notification.Action.Builder((Icon) null, "Sim", PendingIntent.getActivity(c, 8,
            new Intent(c, ProactiveYes.class).putExtra(NOTICE, n.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        b.addAction(reply(c, "Agora não", n.id, false, 9)).addAction(reply(c, "Não avisar mais", n.id, true, 10));
        nm.notify(NOTE, b.build());
    }

    /** Something new about a subject the owner asked to follow. */
    private static void news(Context c, String text) {
        if (text == null) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(NEWS, "Assuntos que você acompanha", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(c, 11, new Intent(c, MainActivity.class).putExtra("screen", "conversa"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTE + 1, new Notification.Builder(c, NEWS).setSmallIcon(R.drawable.ic_mark).setContentTitle("Novidade").setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build());
    }

    private static Notification.Action reply(Context c, String label, long id, boolean mute, int code) {
        return new Notification.Action.Builder((Icon) null, label, PendingIntent.getBroadcast(c, code, new Intent(c, Reply.class).putExtra(NOTICE, id).putExtra(MUTE, mute), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
    }

    static void clear(Context c) { c.getSystemService(NotificationManager.class).cancel(NOTE); }

    /** The two refusals; not exported, so only our own notification reaches it. */
    public static final class Reply extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            clear(c);
            long id = i.getLongExtra(NOTICE, -1);
            PendingResult pr = goAsync();
            Core core = Core.get(c);
            core.ioThread.execute(() -> {
                try { if (i.getBooleanExtra(MUTE, false)) core.ai.muteNotice(id); else core.ai.answerNotice(id, false); }
                finally { pr.finish(); }
            });
        }
    }
}
