package tech.elonext.ai.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;
import tech.elonext.nexus.NexusReleases;
import tech.elonext.nexus.NexusUpdate;

/**
 * New versions of the app itself, from the official centre: it says there is one, downloads only what changed, checks every piece and
 * hands the file to Android, which asks the owner whatever it wants to ask and refuses another signature. No account is needed and
 * nothing about the phone is sent. Memories, settings and accounts are not touched: it installs over the current version.
 */
final class Updates {
    static final String SCREEN = "Atualizações", CHANNEL = "updates", ACTION = "tech.elonext.ai.app.INSTALLED";
    private static final String BETA = "update_beta", TELL = "update_tell", TOLD = "update_told";
    static final int NOTE = 4106;
    enum Step { IDLE, LOOKING, DOWNLOADING, INSTALLING }

    private final Core core;
    private final Context app;
    private final NexusReleases releases;
    volatile Step step = Step.IDLE;
    volatile List<NexusUpdate> all = Collections.emptyList();
    volatile String said = "";
    volatile long got, total;
    private volatile boolean stop, looked;
    private volatile Runnable onChange;

    Updates(Core core, Context c, String server) { this.core = core; app = c.getApplicationContext(); releases = new NexusReleases(server); }

    boolean beta() { return core.prefs.getBoolean(BETA, false); }
    boolean tells() { return core.prefs.getBoolean(TELL, true); }
    /** The test edition has another package: the centre has nothing to offer it. */
    static boolean official(Context c) { return "tech.elonext.ai".equals(c.getPackageName()); }
    NexusUpdate newer() { return NexusReleases.newer(all, BuildConfig.VERSION_CODE); }
    private void change(Step s, String text) { step = s; said = text; changed(); }
    private void changed() { Runnable r = onChange; if (r != null) r.run(); }

    /** Blocks: only off the screen's thread. */
    NexusUpdate look() throws IOException {
        all = releases.published(app.getPackageName(), Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS, beta()); looked = true;
        return newer();
    }

    void lookNow() {
        if (step != Step.IDLE) return;
        change(Step.LOOKING, "Procurando...");
        core.ioThread.execute(() -> {
            try { change(Step.IDLE, look() == null ? "Você já está na versão mais nova." : ""); }
            catch (IOException e) { change(Step.IDLE, "Não consegui falar com a central. Confira a internet e tente de novo."); }
        });
    }

    // ------------------------------------------------------------------ download and install
    void install(MainActivity a) {
        NexusUpdate u = newer();
        if (u == null || step != Step.IDLE) return;
        if (!app.getPackageManager().canRequestPackageInstalls()) {
            Ui.confirm(a, "Permitir a atualização", "O Android pede uma liberação, uma vez só, para o ELONEXT poder instalar as próprias versões novas. Na tela que vai abrir, ligue \"Permitir desta fonte\" e volte.", "Abrir",
                () -> PermissionCenter.open(a, new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName())), new Intent(Settings.ACTION_SECURITY_SETTINGS)));
            return;
        }
        stop = false; got = total = 0;
        change(Step.DOWNLOADING, "Preparando...");
        Thread t = new Thread(() -> bring(u), "elx-update");
        t.setDaemon(true); t.start();
    }
    void cancel() { stop = true; }

    private void bring(NexusUpdate u) {
        PackageInstaller pi = app.getPackageManager().getPackageInstaller();
        int id = -1;
        boolean handed = false;
        try {
            if (!sameCertificate(u)) throw new IOException("esta versão tem outra assinatura");
            File installed = new File(app.getApplicationInfo().sourceDir), cache = new File(app.getCacheDir(), "atualizacao");
            NexusReleases.Plan plan = releases.plan(u, installed);
            if (app.getCacheDir().getUsableSpace() < u.size * 2 + (200L << 20)) throw new IOException("falta espaço: libere " + Ui.size(u.size * 2 + (200L << 20) - app.getCacheDir().getUsableSpace()));
            for (PackageInstaller.SessionInfo old : pi.getMySessions()) try { pi.abandonSession(old.getSessionId()); } catch (RuntimeException ignored) { /* already gone */ }
            PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            p.setAppPackageName(app.getPackageName()); p.setSize(u.size);
            // The owner already said yes in this screen. Android still asks when it wants to, and always the first time.
            if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            id = pi.createSession(p);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (OutputStream out = s.openWrite("elonext.apk", 0, u.size)) {
                    total = plan.bytes;
                    if (!releases.write(plan, installed, cache, out, (n, all) -> { got = n; said = "Baixando " + Ui.size(n) + " de " + Ui.size(all); changed(); return !stop; })) { change(Step.IDLE, "Atualização parada. O que já chegou fica guardado."); return; }
                    s.fsync(out);
                }
                change(Step.INSTALLING, "Conferido. Entregando ao Android...");
                core.ai.audit.record("update", "app", "versão " + u.versionName + " conferida (SHA-256 " + u.sha256.substring(0, 12) + ") e entregue ao Android");
                s.commit(PendingIntent.getBroadcast(app, 12, new Intent(app, Result.class).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
                handed = true;
            }
        } catch (IOException | RuntimeException e) {
            core.ai.audit.record("update", "app", "atualização não instalada: " + e.getClass().getSimpleName());
            change(Step.IDLE, "Não atualizei: " + (e.getClass() == IOException.class || e instanceof tech.elonext.nexus.NexusException ? e.getMessage() : e instanceof IOException ? "a conexão caiu" : "o Android não aceitou o arquivo") + ". A versão atual continua como estava.");
        } finally { if (id >= 0 && !handed) try { pi.abandonSession(id); } catch (RuntimeException ignored) { /* already closed */ } }
    }

    /** The centre announces the certificate; a different one is refused before spending the download. Android checks the file itself again. */
    private boolean sameCertificate(NexusUpdate u) {
        if (Build.VERSION.SDK_INT < 28) return true;
        try {
            PackageInfo i = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (i.signingInfo == null) return false;
            for (android.content.pm.Signature s : i.signingInfo.getApkContentsSigners()) {
                StringBuilder h = new StringBuilder();
                for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) h.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
                if (h.toString().equals(u.certSha256)) return true;
            }
            return false;
        } catch (PackageManager.NameNotFoundException | java.security.NoSuchAlgorithmException e) { return false; }
    }

    /** What Android answered. Not exported: only the system, through our own PendingIntent, reaches it. */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (!ACTION.equals(i.getAction())) return;
            Updates u = Core.get(c).updates;
            int code = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class) : legacy(i);
                if (ask == null) { u.change(Step.IDLE, "O Android não abriu a confirmação. Tente de novo."); return; }
                u.change(Step.INSTALLING, "Confirme na tela do Android.");
                ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (MainActivity.visible) c.startActivity(ask);
                else note(c, "Atualização pronta", "Toque para confirmar a instalação.", PendingIntent.getActivity(c, 13, ask, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else if (code == PackageInstaller.STATUS_SUCCESS) u.change(Step.IDLE, "Atualizado.");
            else u.change(Step.IDLE, words(code));
        }
        @SuppressWarnings("deprecation") private static Intent legacy(Intent i) { return i.getParcelableExtra(Intent.EXTRA_INTENT); }
    }
    static String words(int code) {
        switch (code) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: return "Instalação cancelada. A versão atual continua como estava.";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "O Android ou o Play Protect bloqueou a instalação. A versão atual continua como estava.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return "O arquivo tem outra assinatura e foi recusado. A versão atual continua como estava.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return "Esta versão não serve neste celular.";
            case PackageInstaller.STATUS_FAILURE_STORAGE: return "Falta espaço no celular para instalar.";
            default: return "O Android não instalou a versão nova. A atual continua como estava.";
        }
    }

    // ------------------------------------------------------------------ once a day, a notice
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || !official(c) || js.getPendingJob(Check.ID) != null) return;
        js.schedule(new JobInfo.Builder(Check.ID, new ComponentName(c, Check.class)).setPeriodic(24 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true).setPersisted(true).build());
    }
    public static final class Check extends JobService {
        static final int ID = 4106;
        @Override public boolean onStartJob(JobParameters params) {
            Core core = Core.get(this);
            if (core.safeMode || !core.updates.tells()) return false;
            core.ioThread.execute(() -> {
                try { NexusUpdate u = core.updates.look(); if (u != null) core.updates.tell(u); } catch (IOException | RuntimeException e) { /* tomorrow again */ }
                jobFinished(params, false);
            });
            return true;
        }
        @Override public boolean onStopJob(JobParameters params) { return false; }
    }
    /** Each version is announced once. */
    void tell(NexusUpdate u) {
        if (!Reminders.canNotify(app) || core.prefs.getLong(TOLD, 0) >= u.versionCode) return;
        core.prefs.edit().putLong(TOLD, u.versionCode).apply();
        note(app, "ELONEXT " + u.versionName + " disponível", "Toque para ver as novidades e atualizar.", PendingIntent.getActivity(app, 14, new Intent(app, MainActivity.class).putExtra("screen", "atualizacoes"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }
    private static void note(Context c, String title, String text, PendingIntent open) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Versões novas", NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(NOTE, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mark).setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).build());
    }

    // ------------------------------------------------------------------ screen
    static View build(MainActivity a, Core core) {
        Updates u = core.updates;
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        LinearLayout now = Ui.stack(a);
        col.addView(now);
        LinearLayout set = Ui.group(col, "Como receber");
        set.addView(Ui.switchRow(a, R.drawable.ic_bell, "Avisar quando sair versão nova", on -> on ? "Procuro uma vez por dia, sem enviar nada seu" : "Só quando você procurar", u.tells(), on -> core.prefs.edit().putBoolean(TELL, on).apply()));
        set.addView(Ui.switchRow(a, R.drawable.ic_info, "Receber versões Beta", on -> on ? "Chegam antes e podem ter falhas" : "Só as versões estáveis", u.beta(), on -> { core.prefs.edit().putBoolean(BETA, on).apply(); u.all = Collections.emptyList(); u.lookNow(); }));
        Runnable[] draw = new Runnable[1];
        draw[0] = () -> { if (!a.isDestroyed()) { now.removeAllViews(); u.state(a, now); } };
        java.util.concurrent.atomic.AtomicLong last = new java.util.concurrent.atomic.AtomicLong();
        Step[] shown = {u.step};
        u.onChange = () -> {   // while downloading, at most four drawings a second
            long t = android.os.SystemClock.uptimeMillis();
            if (u.step == shown[0] && u.step == Step.DOWNLOADING && t - last.get() < 250) return;
            shown[0] = u.step; last.set(t); a.runOnUiThread(draw[0]);
        };
        now.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { u.onChange = null; }
        });
        draw[0].run();
        if (!u.looked && official(a)) u.lookNow();
        return root[0];
    }

    private void state(MainActivity a, LinearLayout col) {
        Ui.intro(col, "ELONEXT " + BuildConfig.VERSION_NAME, "A versão instalada neste celular.");
        if (!official(a)) { Ui.add(col, Ui.card(a, Ui.label(a, "Versão de teste"), Ui.body(a, "Esta edição fica ao lado da oficial e não se atualiza sozinha."))); return; }
        NexusUpdate n = newer();
        if (step == Step.DOWNLOADING || step == Step.INSTALLING) {
            ProgressBar bar = Ui.progress(a);
            bar.setIndeterminate(step == Step.INSTALLING || total <= 0); bar.setMax(1000); bar.setProgress(total > 0 ? (int) (1000 * got / total) : 0);
            LinearLayout card = Ui.card(a, Ui.label(a, n == null ? "Atualizando" : "Atualizando para " + n.versionName), Ui.body(a, said), bar);
            if (step == Step.DOWNLOADING) card.addView(Ui.actions(a, Ui.button(a, "Parar", false, v -> cancel())));
            Ui.add(col, card); return;
        }
        if (n != null) {
            LinearLayout card = Ui.card(a, Ui.label(a, "Versão " + n.versionName + ("beta".equals(n.channel) ? " Beta" : "") + " disponível"));
            if (!n.notes.isEmpty()) card.addView(Ui.body(a, n.notes.replaceAll("(?m)^- ", "• ")));
            card.addView(Ui.muted(a, "Baixo só o que mudou, confiro o arquivo e o Android confirma a instalação. Memórias, contas e ajustes continuam."));
            card.addView(Ui.actions(a, Ui.button(a, "Atualizar", true, v -> install(a))));
            Ui.add(col, card);
        }
        if (!said.isEmpty()) Ui.add(col, Ui.body(a, said));
        if (n == null) Ui.add(col, Ui.actions(a, Ui.button(a, "Procurar atualização", step == Step.IDLE, v -> lookNow())));
        if (all.isEmpty()) return;
        LinearLayout old = Ui.group(col, "Histórico");
        for (NexusUpdate h : all) old.addView(Ui.listRow(a, 0, h.versionName + ("beta".equals(h.channel) ? " Beta" : ""), Ui.size(h.size) + (h.versionCode == BuildConfig.VERSION_CODE ? " · instalada" : ""), v -> Ui.confirm(a, "ELONEXT " + h.versionName, (h.notes.isEmpty() ? "" : h.notes.replaceAll("(?m)^- ", "• ") + "\n\n") + "SHA-256\n" + h.sha256, "Fechar", () -> { })));
    }
}
