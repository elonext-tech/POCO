package tech.elonext.ai.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.Set;
import tech.elonext.ai.nexus.GoogleEntry;
import tech.elonext.ai.nexus.NexusCentral;
import tech.elonext.ai.nexus.NexusSync;
import tech.elonext.nexus.AnswerCache;
import tech.elonext.nexus.NexusClient;
import tech.elonext.nexus.NexusException;

/**
 * The ELONEXT NEXUS central seen from the app (docs/app/NEXUS.md): entering an account, what the owner allowed and when
 * to keep it in step. Off until the owner connects; without it, or without internet, the phone answers by itself.
 * No provider key is in the app: only this phone's own credential, sealed by the Android Keystore and out of backups.
 */
final class Nexus {
    private static final String ON = "nexus_on", JOINED = "nexus_joined", LAST = "nexus_last";
    /** The longest silence inside one answer, and how often a round happens by itself when the app is opened. */
    private static final int CONNECT_MS = 4000, READ_MS = 14_000;
    private static final long OPEN_EVERY = 15 * 60_000L, JOB_EVERY = 6 * 3_600_000L;

    final NexusClient client;
    private final Core core;
    private final NexusTokenStore tokens;
    private final NexusSync sync;
    private volatile String problem = "";

    Nexus(Core core, Context c) {
        this.core = core;
        tokens = new NexusTokenStore(c);
        client = new NexusClient(BuildConfig.NEXUS_URL, tokens, new AnswerCache(new File(c.getNoBackupFilesDir(), "nexus"), AnswerCache.DEFAULT_BYTES), System::currentTimeMillis).timeouts(CONNECT_MS, READ_MS);
        sync = new NexusSync(core.ai);
    }

    NexusCentral central() { return new NexusCentral(client, () -> core.prefs.getBoolean(ON, false)); }

    private static String allowed(NexusSync.Kind k) { return "nexus_sync_" + k.name().toLowerCase(java.util.Locale.ROOT); }

    private Set<NexusSync.Kind> kinds() {
        Set<NexusSync.Kind> out = EnumSet.noneOf(NexusSync.Kind.class);
        for (NexusSync.Kind k : NexusSync.Kind.values()) if (core.prefs.getBoolean(allowed(k), false)) out.add(k);
        return out;
    }

    // ------------------------------------------------------------------ account

    /** An invitation opens an account; the code shown by another device enters the same one. Blocks. */
    private void connect(String typed) throws IOException {
        String v = typed.trim();
        boolean code = v.toUpperCase(java.util.Locale.ROOT).matches("[A-Z2-9]{5}-[A-Z2-9]{5}");
        client.register(BuildConfig.VERSION_NAME, android.os.Build.MODEL, code ? null : v, code ? v : null);
        joined("aparelho conectado à conta");
    }

    private void joined(String how) {
        sync.forget();   // it may be another account: nothing of the previous one is assumed
        android.content.SharedPreferences.Editor e = core.prefs.edit().putBoolean(ON, true).putBoolean(JOINED, true).remove(LAST);
        for (NexusSync.Kind k : NexusSync.Kind.values()) e.remove(allowed(k));   // what one account could receive is not allowed to the next
        e.apply();
        problem = "";
        core.ai.audit.record("nexus", "app", how);
        schedule();
    }

    private void leave(String why) {
        tokens.save(null);
        sync.forget();
        core.prefs.edit().putBoolean(ON, false).putBoolean(JOINED, false).remove(LAST).apply();
        JobScheduler js = core.context.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(SyncJob.ID);
        core.ai.audit.record("nexus", "app", why);
    }

    /** "Não foi útil" on an answer that came from the central: only with a yes the question and the answer go there for review. */
    void contest(MainActivity a, String responseId, tech.elonext.ai.core.Intelligence.Contest c) {
        Ui.confirm(a, "A resposta está errada?", "Ela sai deste celular e vai para revisão na central, com a sua pergunta: \"" + c.question + "\".", "Enviar para revisão", () -> {
            core.aiThread.execute(() -> core.ai.contested(responseId));
            work(a, () -> { client.feedback(c.ref, "wrong", c.question, c.text); return "Enviada para revisão."; });
        });
    }

    // ------------------------------------------------------------------ keeping in step

    /** Nothing happens while the owner allowed nothing. One round at a time. */
    synchronized NexusSync.Report sync(java.util.function.BooleanSupplier stop) throws IOException {
        Set<NexusSync.Kind> kinds = kinds();
        if (kinds.isEmpty() || core.safeMode || !client.ready()) return new NexusSync.Report();
        try {
            NexusSync.Report r = sync.run(client::sync, kinds, stop);
            core.prefs.edit().putLong(LAST, System.currentTimeMillis()).apply();
            problem = "";
            if (!r.nothing()) core.ai.audit.record("nexus", "app", "sincronizado: " + r.sent + " enviados, " + r.received + " recebidos, " + r.refused + " recusados");
            if (r.agenda) Reminders.schedule(core.context);
            return r;
        } catch (IOException e) { problem = words(e); throw e; }
    }

    void opened() {
        if (!client.ready() || kinds().isEmpty() || !core.online() || System.currentTimeMillis() - core.prefs.getLong(LAST, 0) < OPEN_EVERY) return;
        core.ioThread.execute(() -> { try { sync(() -> false); } catch (IOException | RuntimeException e) { failed(e); } });
    }

    private void failed(Exception e) { core.ai.audit.record("nexus", "app", "sem sincronizar: " + (e instanceof NexusException ? ((NexusException) e).code : e.getClass().getSimpleName())); }

    private void schedule() {
        JobScheduler js = core.context.getSystemService(JobScheduler.class);
        if (js == null) return;
        if (kinds().isEmpty() || !client.registered()) { js.cancel(SyncJob.ID); return; }
        js.schedule(new JobInfo.Builder(SyncJob.ID, new ComponentName(core.context, SyncJob.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(true).setPeriodic(JOB_EVERY).build());
    }

    public static final class SyncJob extends JobService {
        static final int ID = 4108;
        private volatile boolean stopped;

        @Override public boolean onStartJob(JobParameters p) {
            Core core = Core.get(this);
            if (core.safeMode || !core.nexus.client.ready()) return false;
            stopped = false;
            core.ioThread.execute(() -> {
                try { core.nexus.sync(() -> stopped); }
                catch (IOException | RuntimeException e) { core.nexus.failed(e); }
                jobFinished(p, false);
            });
            return true;
        }

        @Override public boolean onStopJob(JobParameters p) { stopped = true; return false; }
    }

    /** What went wrong, in the owner's words; the technical text of a network failure helps nobody. */
    static String words(IOException e) {
        if (e instanceof GoogleEntry.Refused) return "Não entrei com o Google: " + e.getMessage() + ".";
        if (!(e instanceof NexusException)) return "Sem conexão com a central. O aparelho continua funcionando sozinho.";
        NexusException x = (NexusException) e;
        if (x.status == 401) return "A autorização deste aparelho venceu ou foi retirada. Conecte de novo.";
        if (x.status == 429) return "O limite da central foi atingido." + (x.retryAfter > 0 ? " Volto a tentar em " + Math.max(1, x.retryAfter / 60) + " min." : "");
        if (x.status >= 500) return "A central está fora do ar agora. O aparelho continua funcionando sozinho.";
        return x.getMessage();
    }

    // ------------------------------------------------------------------ screen (Conhecimento › Pesquisa online)

    void show(MainActivity a, LinearLayout col) {
        col.addView(Ui.label(a, "Central ELONEXT NEXUS"));
        if (!client.registered()) {
            boolean lost = core.prefs.getBoolean(JOINED, false);
            Ui.add(col, Ui.card(a, Ui.body(a, lost ? "Conexão perdida" : "Desconectada"),
                Ui.muted(a, lost ? "A autorização deste aparelho venceu ou foi retirada. Nada foi apagado do celular." : "Responde o que o aparelho não sabe, com a fonte. Os comandos do celular nunca dependem dela."),
                Ui.actions(a, Ui.button(a, lost ? "Conectar de novo" : "Conectar", true, v -> ask(a)), Ui.button(a, "Entrar com Google", false, v -> google(a, false)))));
            return;
        }
        long last = core.prefs.getLong(LAST, 0);
        String state = !problem.isEmpty() ? problem : !client.ready() ? "A central falhou há pouco. Volto a tentar sozinho." : last == 0 ? "Conectada." : "Conectada. Sincronizada em " + new java.text.SimpleDateFormat("dd/MM 'às' HH:mm", java.util.Locale.ROOT).format(new java.util.Date(last)) + ".";
        Ui.add(col, Ui.card(a, Ui.body(a, "Conta conectada"), Ui.muted(a, state), Ui.actions(a, Ui.button(a, "Sincronizar", false, v -> now(a)),
            Ui.button(a, "Vincular ao Google", false, v -> google(a, true)),
            Ui.button(a, "Desconectar", false, v -> Ui.confirm(a, "Desconectar", "O celular para de consultar a central e de sincronizar. O que está no celular e o que está na conta continuam.", "Desconectar",
                () -> work(a, () -> {
                    boolean told = client.signOut();
                    leave("desconectado pelo dono");
                    GoogleSheet.forget(a, a::runOnUiThread);
                    return told ? "Desconectada." : "Desconectada neste celular. A central não respondeu: remova o aparelho pela página da conta.";
                }))))));
        col.addView(Ui.switchRow(a, R.drawable.ic_search, "Perguntar à central", on -> on ? "Só quando o aparelho não souber" : "Desligado", core.prefs.getBoolean(ON, false), on -> core.prefs.edit().putBoolean(ON, on).apply()));
        kind(a, col, NexusSync.Kind.NOTES, R.drawable.ic_note, "Notas e listas");
        kind(a, col, NexusSync.Kind.AGENDA, R.drawable.ic_calendar, "Lembretes e tarefas");
        kind(a, col, NexusSync.Kind.MEMORIES, R.drawable.ic_memory, "O que você me ensinou");
        col.addView(Ui.muted(a, "Conversas, documentos, gravações e rotinas nunca são enviados. Item com senha, documento, telefone ou e-mail fica só no celular."));
        Ui.add(col, Ui.danger(a, "Apagar a conta da central", v -> a.guarded("Apagar a conta da central", () -> Ui.confirm(a, "Apagar a conta da central",
            "Apaga da central a conta e tudo o que foi sincronizado, em todos os aparelhos. O que está neste celular continua. Não dá para desfazer.", "Apagar",
            () -> work(a, () -> { client.deleteAccount(); leave("conta apagada pelo dono"); return "Conta apagada da central."; })))));
    }

    /** Only says that there is a newer version and opens the official page: Android itself refuses a file with another signature. */
    void update(MainActivity a) {
        if (!client.registered()) { Ui.confirm(a, "Atualizações", "As versões novas ficam na sua conta NEXUS. Quer abrir a página oficial?", "Abrir", () -> site(a)); return; }
        core.ioThread.execute(() -> {
            try {
                java.util.Map<String, Object> u = client.update(BuildConfig.VERSION_CODE, android.os.Build.VERSION.SDK_INT, "arm64-v8a");
                if (u.isEmpty()) { a.toast("Você já está na versão mais nova publicada."); return; }
                Object size = u.get("size");
                a.runOnUiThread(() -> { if (!a.isDestroyed()) Ui.confirm(a, "Versão " + u.get("version_name") + " disponível", "O arquivo vem da sua conta" + (size instanceof Number ? " (" + Ui.size(((Number) size).longValue()) + ")" : "")
                    + ". Instale por cima desta: nada do que está no celular se perde.", "Abrir a página", () -> site(a)); });
            } catch (IOException e) { a.toast(words(e)); }
        });
    }

    private void kind(MainActivity a, LinearLayout col, NexusSync.Kind k, int icon, String title) {
        col.addView(Ui.switchRow(a, icon, title, on -> on ? "Sincronizado com a sua conta" : "Só neste celular", core.prefs.getBoolean(allowed(k), false), on -> {
            core.prefs.edit().putBoolean(allowed(k), on).apply();
            core.ai.audit.record("nexus", "app", "sincronizar " + title.toLowerCase(java.util.Locale.ROOT) + ": " + (on ? "ligado" : "desligado"));
            schedule();
        }));
    }

    private void now(MainActivity a) {
        if (kinds().isEmpty()) { a.toast("Escolha abaixo o que sincronizar."); return; }
        work(a, () -> {
            if (!client.ready()) return "A central está em pausa. Tente daqui a pouco.";
            NexusSync.Report r = sync(() -> false);
            return (r.nothing() ? "Tudo em dia." : "Sincronizado: " + r.sent + " enviados, " + r.received + " recebidos.") + (r.held > 0 ? " " + r.held + " ficaram só no celular." : "");
        });
    }

    private interface Work { String run() throws IOException; }

    private void work(MainActivity a, Work w) {
        core.ioThread.execute(() -> {
            String said;
            try { said = w.run(); } catch (IOException e) { said = words(e); }
            a.toast(said);
            a.runOnUiThread(a::refresh);
        });
    }

    /**
     * Entering with Google inside the app: the account sheet of Android, then the central checks the login and gives this
     * phone its own credential, so nothing is asked again. Already connected by an invitation, the account is joined to
     * Google and keeps what was synchronized. Without Google services, the page in the browser stays as the way in.
     */
    private void google(MainActivity a, boolean link) {
        a.toast("Abrindo as contas do Google…");
        core.ioThread.execute(() -> {
            GoogleEntry entry = new GoogleEntry(BuildConfig.NEXUS_URL, GoogleSheet.identity(a));
            GoogleEntry.Project p;
            try { p = entry.project(); }
            catch (IOException e) { a.runOnUiThread(() -> page(a, "Não consegui preparar a entrada com Google: " + (e instanceof GoogleEntry.Refused ? e.getMessage() : "sem conexão") + ".")); return; }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                GoogleSheet.open(a, p.clientId, a::runOnUiThread, new GoogleSheet.Result() {
                    @Override public void cancelled() { a.toast("Entrada com Google cancelada."); }
                    @Override public void unavailable(String why) {
                        core.ai.audit.record("nexus", "app", "entrada com Google indisponível: " + why);
                        page(a, "Este aparelho não concluiu a entrada com Google. Pode faltar uma conta Google, os serviços do Google ou o cadastro deste aplicativo no projeto.");
                    }
                    @Override public void token(String google) {
                        work(a, () -> {
                            String t = entry.token(p, google);
                            if (link) { client.linkGoogle(t); core.ai.audit.record("nexus", "app", "conta vinculada ao Google"); return "Conta vinculada ao Google."; }
                            client.registerGoogle(BuildConfig.VERSION_NAME, android.os.Build.MODEL, t);
                            joined("aparelho conectado com a conta Google");
                            return "Conectada. Escolha o que sincronizar.";
                        });
                    }
                });
            });
        });
    }

    private static void site(MainActivity a) {
        try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.NEXUS_URL))); }
        catch (android.content.ActivityNotFoundException e) { a.toast("Não achei um navegador neste aparelho."); }
    }

    private void page(MainActivity a, String why) {
        if (a.isFinishing() || a.isDestroyed()) return;
        Ui.dialog(a).setTitle("Entrar pelo navegador").setMessage(why + " Você pode entrar na página da central, gerar lá o código para outro aparelho e digitar o código aqui.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Abrir a página", (d, w) -> {
                try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.NEXUS_URL + "/entrar"))); }
                catch (android.content.ActivityNotFoundException e) { a.toast("Não achei um navegador neste aparelho."); }
            }).show();
    }

    private void ask(MainActivity a) {
        EditText code = Ui.input(a, "Convite ou código", false);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout box = Ui.column(a);
        int p = Ui.dp(a, 20);
        box.setPadding(p, p / 2, p, 0);
        Ui.add(box, Ui.muted(a, "Use o convite, ou o código mostrado em outro aparelho seu."));
        Ui.add(box, code);
        Ui.dialog(a).setTitle("Conectar à central").setView(box).setNegativeButton("Cancelar", null).setPositiveButton("Conectar", (d, w) -> {
            String v = code.getText().toString();
            if (v.trim().isEmpty()) return;
            a.toast("Conectando…");
            work(a, () -> { connect(v); return "Conectada. Escolha o que sincronizar."; });
        }).show();
    }
}
