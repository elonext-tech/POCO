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
import tech.elonext.ai.nexus.NexusLink;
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
    /** Unset until the owner answers the first time; then the choice, changed in Ajustes › Sincronização NEXUS. */
    static final String IMAGES = "nexus_images";
    /** The voice of a request may go to the central to be written down. Off until the owner says yes; asked again for another account. */
    static final String VOICE = "nexus_voice";
    /** The longest silence inside one answer, and how often a round happens by itself when the app is opened. */
    private static final int CONNECT_MS = 4000, READ_MS = 14_000;
    private static final long OPEN_EVERY = 15 * 60_000L, JOB_EVERY = 6 * 3_600_000L;

    /** Ceiling of the answers kept on the phone; the ones unused for longest leave first. */
    static final long ANSWERS = 20L << 20;

    final NexusClient client;
    final AnswerCache answers;
    private final Core core;
    private final NexusCentral central;
    final NexusTokenStore tokens;
    private final NexusSync sync;
    private volatile String problem = "";
    /** What the owner is doing now to enter, and whether the central itself accepted this phone since the app opened. */
    private volatile NexusLink step;
    private volatile boolean confirmed, asking;
    /** An entry nobody finished does not hold the button forever, and a refused check waits before the next one. */
    private static final long STEP_MS = 180_000, AGAIN_MS = 30_000;
    private volatile long stepAt, quietUntil;

    Nexus(Core core, Context c) {
        this.core = core;
        tokens = new NexusTokenStore(c);
        answers = new AnswerCache(new File(c.getNoBackupFilesDir(), "nexus"), ANSWERS);
        client = new NexusClient(BuildConfig.NEXUS_URL, tokens, answers, System::currentTimeMillis).timeouts(CONNECT_MS, READ_MS);
        sync = new NexusSync(core.ai);
        central = new NexusCentral(client, () -> core.prefs.getBoolean(ON, false), e -> { confirmed = false; quietUntil = System.currentTimeMillis() + AGAIN_MS; problem = words(e); });
    }

    NexusCentral central() { return central; }

    // ------------------------------------------------------------------ images, only when the owner asks about one

    /** The largest side and the bytes of a picture that leaves the phone; the whole request has to stay under 1.5 MB. */
    static final int SIDE = 1024, MAX_JPEG = 900_000;

    /** An account is in use: a picture could be sent, if the owner allows it. */
    boolean connected() { return core.prefs.getBoolean(ON, false) && client.registered(); }
    boolean images() { return connected() && core.prefs.getBoolean(IMAGES, false); }
    /** The owner was never asked. */
    boolean undecided() { return connected() && !core.prefs.contains(IMAGES); }

    /** Asked once, before the first picture. {@code then} runs with either answer. */
    void consent(android.app.Activity a, Runnable then) {
        Ui.dialog(a).setTitle("Enviar a imagem à NEXUS?").setCancelable(false)
            .setMessage("Para descrever uma imagem, o ELONEXT envia à NEXUS uma cópia reduzida dela, sem local nem dados da câmera. Isso só acontece quando você pergunta sobre uma imagem. A central usa um serviço de inteligência para olhar a imagem e não a guarda. Ler textos e reconhecer o seu rosto continuam só no celular.\n\nDá para mudar depois em Ajustes › Sincronização NEXUS.")
            .setPositiveButton("Permitir", (d, w) -> { allowImages(true); then.run(); })
            .setNegativeButton("Não enviar", (d, w) -> { allowImages(false); then.run(); }).show();
    }

    void allowImages(boolean on) {
        core.prefs.edit().putBoolean(IMAGES, on).apply();
        core.ai.audit.record("nexus", "app", "enviar imagens quando o dono pede: " + (on ? "permitido" : "não permitido"));
    }

    static boolean voiceAllowed(android.content.SharedPreferences p) { return p.getBoolean(JOINED, false) && p.getBoolean(VOICE, false); }
    boolean voiceUndecided() { return client.registered() && !core.prefs.contains(VOICE); }

    /** A permission of its own: the one for pictures or for questions does not cover the voice. */
    void consentVoice(android.app.Activity a, Runnable then) {
        Ui.dialog(a).setTitle("Transcrever a sua voz pela NEXUS?").setCancelable(false)
            .setMessage("Quando nenhum reconhecimento deste celular conseguir ouvir, o ELONEXT envia à NEXUS o áudio do seu pedido, de até 15 segundos, para virar texto. Só vai o que você fala depois de tocar no microfone ou de me chamar, até a conversa fechar. O som do ambiente nunca é enviado.\n\nFica desligado se você não permitir. Dá para mudar em Ajustes › Sincronização NEXUS.")
            .setPositiveButton("Permitir", (d, w) -> { allowVoice(true); then.run(); })
            .setNegativeButton("Não enviar", (d, w) -> { allowVoice(false); then.run(); }).show();
    }

    void allowVoice(boolean on) {
        core.prefs.edit().putBoolean(VOICE, on).apply();
        core.ai.audit.record("nexus", "app", "transcrever a voz do pedido na central: " + (on ? "permitido" : "não permitido"));
        core.voice().earsChanged();
    }

    /** The picture was not described; the message is for the owner. */
    static final class Unseen extends IOException {
        private static final long serialVersionUID = 1L;
        Unseen(String why) { super(why); }
    }

    /** What the central says about one picture the owner asked about. Nothing is sent without the owner's permission. Blocks. */
    String look(byte[] picture, String question) throws IOException {
        if (!images()) throw new Unseen(connected() ? "Não enviei a imagem. Para eu descrever imagens, ligue \"Enviar imagens quando eu pedir\" em Ajustes › Sincronização NEXUS." : "Descrever imagens depende da NEXUS. Conecte à NEXUS em Ajustes.");
        byte[] jpeg = small(picture);
        tech.elonext.ai.knowledge.CentralSource.Answer a;
        try { a = central.look(tech.elonext.ai.security.Redactor.redact(question), android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)); }
        catch (IOException e) { core.ai.audit.record("nexus", "app", "imagem sem resposta da central"); throw new Unseen(words(e)); }
        finally { java.util.Arrays.fill(jpeg, (byte) 0); }
        core.ai.audit.record("nexus", "app", "uma imagem enviada à central a pedido do dono");
        if (a.text.isEmpty() || tech.elonext.ai.security.InjectionGuard.suspicious(a.text)) throw new Unseen("A NEXUS não conseguiu descrever a imagem agora. Tente de novo daqui a pouco.");
        return a.text;
    }

    /** A smaller upright copy, drawn again: the place, the date and the camera written in the file stay on the phone. */
    static byte[] small(byte[] picture) throws IOException {
        tech.elonext.ai.vision.RgbImage img = ImageSource.decode(picture, Vision.MAX_PIXELS);
        android.graphics.Bitmap whole = android.graphics.Bitmap.createBitmap(img.argb, img.width, img.height, android.graphics.Bitmap.Config.ARGB_8888);
        java.util.Arrays.fill(img.argb, 0);
        double k = Math.min(1, SIDE / (double) Math.max(img.width, img.height));
        android.graphics.Bitmap less = k == 1 ? whole : android.graphics.Bitmap.createScaledBitmap(whole, Math.max(1, (int) (img.width * k)), Math.max(1, (int) (img.height * k)), true);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            for (int q = 80; ; q -= 15) {
                out.reset();
                if (!less.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)) throw new IOException("imagem não convertida");
                if (out.size() <= MAX_JPEG || q <= 20) return out.toByteArray();
            }
        } finally { whole.recycle(); less.recycle(); }
    }

    /** Never waits for the network. */
    NexusLink link() { return NexusLink.of(step(), client.registered(), core.online() && client.ready() && System.currentTimeMillis() >= quietUntil, confirmed); }

    private NexusLink step() { return System.currentTimeMillis() - stepAt < STEP_MS ? step : null; }

    private void step(MainActivity a, NexusLink s) { step = s; stepAt = System.currentTimeMillis(); a.refresh(); }

    /** Asks the central whether this phone's credential is still good: a call only a connected account can make, with nothing of the owner in it. Blocks. */
    private void confirm() throws IOException {
        try { client.operations(9_007_199_254_740_991L); confirmed = true; quietUntil = 0; problem = ""; }   // "changes after the last possible one": none
        catch (IOException e) { confirmed = false; quietUntil = System.currentTimeMillis() + AGAIN_MS; problem = words(e); throw e; }
    }

    /** One quiet check each time a screen shows "Verificando conta"; the screen is drawn again with what the central said. */
    private void check(MainActivity a) {
        if (asking || link() != NexusLink.CHECKING) return;
        asking = true;
        core.ioThread.execute(() -> {
            try { confirm(); } catch (IOException | RuntimeException e) { failed(e); }
            finally { asking = false; }
            a.refresh();
        });
    }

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
        android.content.SharedPreferences.Editor e = core.prefs.edit().putBoolean(ON, true).putBoolean(JOINED, true).remove(LAST).remove(IMAGES).remove(VOICE);
        for (NexusSync.Kind k : NexusSync.Kind.values()) e.remove(allowed(k));   // what one account could receive is not allowed to the next
        e.apply();
        problem = "";
        confirmed = false;
        core.ai.audit.record("nexus", "app", how);
        schedule();
    }

    private void leave(String why) {
        tokens.save(null);
        confirmed = false;
        sync.forget();
        core.prefs.edit().putBoolean(ON, false).putBoolean(JOINED, false).remove(LAST).remove(VOICE).apply();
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
        if (NexusCentral.suspended(e)) return "O acesso desta conta à NEXUS está suspenso. Fale com o suporte.";
        if (x.status == 429) return "O limite da central foi atingido." + (x.retryAfter > 0 ? " Volto a tentar em " + Math.max(1, x.retryAfter / 60) + " min." : "");
        if (x.status >= 500) return "A central está fora do ar agora. O aparelho continua funcionando sozinho.";
        return x.getMessage();
    }

    // ------------------------------------------------------------------ screen (Ajustes › Sincronização NEXUS)

    /** The state, as it is, and the one thing to do about it. In the first setup and in Ajustes. */
    NexusLink card(MainActivity a, LinearLayout to) {
        NexusLink now = link();
        boolean lost = now == NexusLink.OFF && core.prefs.getBoolean(JOINED, false);
        String what = now == NexusLink.CONNECTING ? "Escolha a conta do Google na janela do Android." : now == NexusLink.CHECKING ? "Esperando a central confirmar a sua conta."
            : now == NexusLink.ACTIVE ? "A central confirmou a sua conta. " + (core.prefs.getBoolean(ON, false) ? "Levo a ela as perguntas, as conversas e os textos que o celular não faz sozinho." : "As perguntas a ela estão desligadas abaixo.")
            : now == NexusLink.UNAVAILABLE ? (!core.online() ? "Sem internet agora." : problem.isEmpty() ? "A central falhou há pouco. Volto a tentar sozinho." : problem) + " Comandos, contas, lembretes e memórias continuam funcionando."
            : lost ? "A autorização deste celular venceu ou foi retirada. Nada foi apagado do celular." : "A central responde perguntas, conversa, traduz e escreve textos. Só o que você pedir a ela sai do celular. Memórias e lembretes só são sincronizados se você ligar.";
        android.widget.TextView state = Ui.label(a, now.text);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        android.view.View wait = null;
        if (now == NexusLink.CONNECTING || now == NexusLink.CHECKING) { android.widget.ProgressBar b = Ui.progress(a); b.setIndeterminate(true); wait = b; }
        Ui.add(to, Ui.card(a, Ui.muted(a, "NEXUS"), state, Ui.muted(a, what), wait,
            now == NexusLink.OFF ? Ui.actions(a, Ui.primary(a, lost ? "Conectar de novo" : "Conectar à NEXUS", v -> google(a, false)), Ui.tertiary(a, "Tenho um código", v -> ask(a)))
            : now == NexusLink.UNAVAILABLE ? Ui.actions(a, Ui.button(a, "Tentar agora", false, v -> work(a, () -> { confirm(); return "Conexão confirmada."; }))) : null));
        check(a);
        return now;
    }

    void show(MainActivity a, LinearLayout col) {
        card(a, col);
        if (!client.registered()) return;
        long last = core.prefs.getLong(LAST, 0);
        String state = last == 0 ? "Nada sincronizado ainda." : "Sincronizada em " + new java.text.SimpleDateFormat("dd/MM 'às' HH:mm", java.util.Locale.ROOT).format(new java.util.Date(last)) + ".";
        Ui.add(col, Ui.card(a, Ui.body(a, "Sua conta"), Ui.muted(a, state), Ui.actions(a, Ui.button(a, "Sincronizar", false, v -> now(a)),
            Ui.button(a, "Vincular ao Google", false, v -> google(a, true)),
            Ui.button(a, "Desconectar", false, v -> Ui.confirm(a, "Desconectar", "O celular para de consultar a central e de sincronizar. O que está no celular e o que está na conta continuam.", "Desconectar",
                () -> work(a, () -> {
                    boolean told = client.signOut();
                    leave("desconectado pelo dono");
                    GoogleSheet.forget(a, a::runOnUiThread);
                    return told ? "Desconectada." : "Desconectada neste celular. A central não respondeu: remova o aparelho pela página da conta.";
                }))))));
        col.addView(Ui.switchRow(a, R.drawable.ic_search, "Perguntar à central", on -> on ? "Quando a resposta não está no celular" : "Desligado", core.prefs.getBoolean(ON, false), on -> core.prefs.edit().putBoolean(ON, on).apply()));
        col.addView(Ui.switchRow(a, R.drawable.ic_camera, "Enviar imagens quando eu pedir", on -> on ? "Só a imagem sobre a qual você perguntar" : "Nenhuma imagem sai do celular", images(), this::allowImages));
        col.addView(Ui.switchRow(a, R.drawable.ic_mic, "Transcrever minha voz pela NEXUS", on -> on ? "Só o pedido, e só quando o celular não conseguir ouvir" : "Nenhum áudio sai do celular", voiceAllowed(core.prefs),
            on -> { if (on) consentVoice(a, a::refresh); else allowVoice(false); }));
        kind(a, col, NexusSync.Kind.NOTES, R.drawable.ic_note, "Notas e listas");
        kind(a, col, NexusSync.Kind.AGENDA, R.drawable.ic_calendar, "Lembretes e tarefas");
        kind(a, col, NexusSync.Kind.MEMORIES, R.drawable.ic_memory, "O que você me ensinou");
        col.addView(Ui.muted(a, "Vai à central só o que você pede a ela e, quando o pedido depende disso, o que vocês acabaram de conversar. Memórias, contatos, documentos e rotinas não vão junto. A sua voz só vai se você ligar a transcrição acima. Item com senha, documento, telefone ou e-mail fica só no celular."));
        Ui.add(col, Ui.danger(a, "Apagar a conta da central", v -> a.guarded("Apagar a conta da central", () -> Ui.confirm(a, "Apagar a conta da central",
            "Apaga da central a conta e tudo o que foi sincronizado, em todos os aparelhos. O que está neste celular continua. Não dá para desfazer.", "Apagar",
            () -> work(a, () -> { client.deleteAccount(); leave("conta apagada pelo dono"); return "Conta apagada da central."; })))));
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
        if (step() != null) return;
        step(a, NexusLink.CONNECTING);
        core.ioThread.execute(() -> {
            GoogleEntry entry = new GoogleEntry(BuildConfig.NEXUS_URL, GoogleSheet.identity(a));
            GoogleEntry.Project p;
            try { p = entry.project(); }
            catch (IOException | RuntimeException e) { step(a, null); a.runOnUiThread(() -> page(a, "Não consegui preparar a entrada com Google: " + (e instanceof GoogleEntry.Refused ? e.getMessage() : "sem conexão") + ".")); return; }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) { step = null; return; }
                GoogleSheet.open(a, p.clientId, a::runOnUiThread, new GoogleSheet.Result() {
                    @Override public void cancelled() { step(a, null); a.toast("Entrada com Google cancelada."); }
                    @Override public void unavailable(String why) {
                        step(a, null);
                        core.ai.audit.record("nexus", "app", "entrada com Google indisponível: " + why);
                        page(a, why.startsWith("o Google recusou") ? "O Google não liberou a entrada neste aplicativo. Nada foi alterado na sua conta." : "Não consegui entrar com o Google. Confira se há uma conta Google neste celular.");
                    }
                    @Override public void token(String google) {
                        step(a, NexusLink.CHECKING);
                        work(a, () -> {
                            try {
                            String t = entry.token(p, google);
                            if (link) { client.linkGoogle(t); core.ai.audit.record("nexus", "app", "conta vinculada ao Google"); return "Conta vinculada ao Google."; }
                            client.registerGoogle(BuildConfig.VERSION_NAME, android.os.Build.MODEL, t);
                            joined("aparelho conectado com a conta Google");
                            confirm();
                            return "NEXUS ativa.";
                            } finally { step = null; }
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
            step(a, NexusLink.CHECKING);
            work(a, () -> { try { connect(v); confirm(); return "NEXUS ativa."; } finally { step = null; } });
        }).show();
    }
}
