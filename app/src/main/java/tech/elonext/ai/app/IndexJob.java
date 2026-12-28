package tech.elonext.ai.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * Background indexing through JobScheduler (MASTER §39): memories and document chunks that still lack
 * vectors are embedded only while the phone is charging and the battery is not low, when Android decides
 * to run the job. The Resource Governor still decides (no indexing in Gamer, Térmico or with low memory)
 * and a conversation turn always comes first (Arbiter). Android may stop the job at any time; the work
 * left is picked up the next time. No wake lock is taken by the app.
 */
public final class IndexJob extends JobService {
    static final int ID = 4101;
    private volatile boolean stopped;

    /** Asks Android to run the job under the conditions above (replaces any earlier request). */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, IndexJob.class))
            .setRequiresCharging(true)
            .setRequiresBatteryNotLow(true)
            .build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        Core core = Core.get(this);
        if (core.safeMode) return false;   // crash loop: nothing heavy by itself until the owner leaves safe mode
        stopped = false;
        core.ioThread.execute(() -> {
            int n = 0;
            try { n = core.indexPending(() -> !stopped); }
            catch (RuntimeException e) { core.ai.audit.record("index", "job", "indexação em segundo plano falhou: " + e.getClass().getSimpleName()); }
            if (n > 0) core.ai.audit.record("index", "job", n + " itens indexados em segundo plano (carregando)");
            jobFinished(params, false);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        stopped = true;   // Android withdrew the conditions: stop between items, retry later
        return true;
    }
}
