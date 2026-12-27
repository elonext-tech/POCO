package tech.elonext.ai.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

/**
 * Battery and charger routines with the app closed. Two jobs, only while such a routine is active: a check every 15
 * minutes at most (Android may space it out more) and one that Android starts when charging begins, armed again after
 * the charger is taken off. They only read the battery and publish it on the event bus; the routine rules decide.
 */
public final class RoutineJob extends JobService {
    static final int CHECK = 4102, PLUG = 4103;
    private static final long EVERY_MS = 15 * 60_000L;

    static void schedule(Context c, Core core) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        if (!core.ai.routines.needsBattery()) { js.cancel(CHECK); js.cancel(PLUG); return; }
        if (js.getPendingJob(CHECK) == null)
            js.schedule(new JobInfo.Builder(CHECK, new ComponentName(c, RoutineJob.class)).setPeriodic(EVERY_MS).setPersisted(true).build());
        armPlug(c, core);
    }

    /** Waits for the next plug; not while charging already, or the job would start at once. */
    static void armPlug(Context c, Core core) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(PLUG) != null || !core.ai.routines.needsBattery()) return;
        int[] now = battery(c);
        if (now == null || now[1] == 1) return;
        js.schedule(new JobInfo.Builder(PLUG, new ComponentName(c, RoutineJob.class)).setRequiresCharging(true).setPersisted(true).build());
    }

    /** {percent, 1 when charging} from the sticky broadcast, or null. */
    private static int[] battery(Context c) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return null;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (level < 0 || scale <= 0) return null;
        return new int[] {level * 100 / scale, st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL ? 1 : 0};
    }

    @Override public boolean onStartJob(JobParameters params) {
        Core core = Core.get(this);
        boolean plug = params.getJobId() == PLUG;
        core.ioThread.execute(() -> {
            try {
                int[] b = battery(this);
                if (b != null) {
                    core.ai.events.publish("battery.changed", "job", "level", b[0], "charging", b[1] == 1, "plugged_now", plug && b[1] == 1);
                    core.ai.events.drain(3000);
                    Thread.sleep(500);   // the last delivery hands the routine to the same pool
                }
                armPlug(this, core);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                core.ai.audit.record("routine", "job", "verificação da bateria falhou: " + e.getClass().getSimpleName());
            }
            core.ioThread.execute(() -> jobFinished(params, false));
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return params.getJobId() == PLUG; }
}
