package tech.elonext.ai.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import tech.elonext.ai.governor.BackgroundEngine.State;
import tech.elonext.ai.design.AssistantState;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.voice.WakeWord;

import java.util.List;

/**
 * Listening while the app is not on screen: a foreground service of type microphone with one quiet notification
 * (Android also shows the microphone indicator), where the owner pauses, resumes or turns it off. Android 14+ forbids
 * starting it from the background; it is started from something visible (the app, {@link ListenActivity}) or while
 * ELONEXT is the phone's assistant, and the app does not try to get around that. No wake lock is held: AudioRecord
 * keeps the process scheduled while capturing.
 */
public final class VoiceService extends Service {
    static final String STOP = "tech.elonext.ai.action.STOP_VOICE", SESSION = "tech.elonext.ai.action.VOICE_SESSION";
    static final String PAUSE = "tech.elonext.ai.action.PAUSE_VOICE", RESUME = "tech.elonext.ai.action.RESUME_VOICE";
    /** Continuous listening is on by the owner's word; still true with nothing running means Android ended the app (AndroidProbes). */
    static final String WANTED = "voice_wanted";
    /** Brought back by the app, not asked by the owner now. */
    private static final String BY_ITSELF = "volta";
    private static final String CHANNEL = "voice";
    private static final int ID = 7;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String shown = "";
    private final tech.elonext.ai.design.Island island = new tech.elonext.ai.design.Island();
    private final Runnable again = this::refresh;
    private GhostOverlay over;
    private boolean top;   // the last notification went to the top of the phone
    private tech.elonext.ai.core.Asked question;
    private boolean opened, ended;
    private int last;   // newest start: ending for an older one must not take down a start still on its way
    private Core core;

    static boolean mayListen(Context c) { return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    /** Opens a conversation (or continuous listening) in this service. Call only from something visible or as the assistant. */
    static void start(Context c, boolean session) { c.startForegroundService(new Intent(c, VoiceService.class).setAction(session ? SESSION : null)); }

    /** The notification says something else only when the owner has something else to do; every state passes here. */
    private final VoiceStack.View view = new VoiceStack.View() {
        @Override public void onState(String st) { main.post(VoiceService.this::refresh); }
        @Override public void onStage(String s) { main.post(VoiceService.this::refresh); }
        @Override public void onAnswer(tech.elonext.ai.core.Response r) { main.post(() -> { trouble = null; question = r.asked; card(r); }); outcome(tech.elonext.ai.design.RobotState.outcome(r)); if (r.asked != null) main.post(() -> { island.waits(android.os.SystemClock.uptimeMillis(), core.ai.left(r.asked)); refresh(); }); }
        @Override public void onLevel(double db, boolean speech) { GhostOverlay o = over; if (o != null) o.level((float) ((db + 55) / 40) * (speech ? 1f : 0.35f)); }
        @Override public void onSpeakLevel(float rms) { GhostOverlay o = over; if (o != null) o.level(rms * 4); }
        @Override public void onError(String m) { outcome(tech.elonext.ai.design.RobotState.ERROR); main.post(() -> notice(m)); }
        @Override public void onTouchNeeded(String why, tech.elonext.ai.core.Asked q, long left) {
            main.post(() -> {
                trouble = why; question = q;
                island.waits(android.os.SystemClock.uptimeMillis(), left);
                refresh();
                if (over != null && over.asking()) toast(why); else notice(why);      // the card with the buttons is not covered by the reason
            });
        }
        @Override public void onUnheard(tech.elonext.ai.core.Response r) { main.post(() -> unheard(r)); }
        private void outcome(tech.elonext.ai.design.RobotState o) { main.post(() -> { island.outcome(o, android.os.SystemClock.uptimeMillis()); refresh(); }); }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        last = startId;
        ended = false;
        // The listening was only of the guided test, and the test ended with the process: nothing to bring back.
        if (intent == null && !getSharedPreferences("elonext", Context.MODE_PRIVATE).getBoolean(WANTED, false)) { ended = true; stopSelf(startId); return START_NOT_STICKY; }
        // Android ended the app and brings the service back by itself. It may use the microphone again only as the assistant.
        if (intent == null && !ElxApp.visible && (!AssistantService.active() || OtherEdition.gaveWay(this))) { ended = true; offer(this); stopSelf(startId); return START_NOT_STICKY; }
        getSystemService(NotificationManager.class).cancel(OFFER);
        core = Core.get(this);
        String action = intent == null ? null : intent.getAction();
        VoiceStack voice = core.voice();
        if (STOP.equals(action) || !opened && (PAUSE.equals(action) || RESUME.equals(action) || TYPED.equals(action))) {
            if (STOP.equals(action)) core.prefs.edit().putBoolean(WANTED, false).apply();   // the only end that is the owner's
            voice.control(voice::stop); end(true); return START_NOT_STICKY;
        }
        if (PAUSE.equals(action)) { voice.pause(); return sticky(); }
        if (RESUME.equals(action)) { voice.resume(); return sticky(); }
        if (TYPED.equals(action)) { typed(intent); return sticky(); }

        boolean session = SESSION.equals(action), byItself = intent == null || intent.getBooleanExtra(BY_ITSELF, false);
        try {
            shown = key();
            if (Build.VERSION.SDK_INT >= 30) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);  // type required from API 30
            else startForeground(ID, notification());
        } catch (IllegalStateException | SecurityException e) {
            // Started from where Android does not allow it: say so instead of ending the app.
            core.ai.audit.record("voice", "app", "o Android não deixou a escuta ficar aberta: " + e.getClass().getSimpleName());
            String why = "O Android não deixou começar a ouvir agora. Abra o ELONEXT e tente de novo.";
            voice.failed(why);
            toast(why);     // the screen may not be in front, and this service watches nothing yet
            end(true);
            return START_NOT_STICKY;
        }
        OtherEdition.hush(this);
        PlaceWatcher.serviceForeground = true;
        ElxApp.watcher = this::refresh;
        PlaceWatcher.sync(this, core);
        voice.addView(view);
        // Loading the voice takes seconds: on the main thread it froze the app. The notification is already up.
        voice.control(() -> {
            try {
                if (destroyed) return;
                if (session) voice.openSession(); else voice.start(true);
                if (!session) core.prefs.edit().putBoolean(WANTED, true).apply();
                PhoneTest.opened(core, byItself && !session);
                main.post(() -> { opened = true; refresh(); });
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                core.ai.audit.record("voice", "app", "a escuta não começou: " + e.getMessage());
                voice.failed("A escuta não começou: " + e.getMessage());     // reaches notice(), before the end
                main.post(() -> end(false));
            }
        });
        return session ? sticky() : START_STICKY;
    }

    /** Continuous listening comes back if Android ends the app; a conversation opened by a tap does not. */
    private int sticky() { return core.prefs.getBoolean(WANTED, false) ? START_STICKY : START_NOT_STICKY; }

    private static final int OFFER = 8;

    /**
     * The owner left the listening on and nothing is running (the app was ended or updated, the phone restarted). Android
     * allows the microphone again from a screen of the app or while ELONEXT is the phone's assistant; otherwise it takes
     * one tap, and a quiet notification offers it. It never goes around that, nor around the battery settings.
     */
    static void back(Context c) {
        if (!c.getSharedPreferences("elonext", Context.MODE_PRIVATE).getBoolean(WANTED, false) || !mayListen(c)) return;
        Core running = Core.existing();
        if (running != null && running.voice().state() != State.STOPPED) return;
        if (!ElxApp.visible && (!AssistantService.active() || OtherEdition.gaveWay(c))) { offer(c); return; }
        Core core = Core.get(c);
        core.ioThread.execute(() -> {
            if (core.voice().state() != State.STOPPED) return;
            if (!core.voice().canBeCalled()) { offer(c, "Para me chamar pelo nome de novo, grave o nome em Ajustes › Voz e fala ou instale o pacote Voz sem internet."); return; }
            try { c.getApplicationContext().startForegroundService(new Intent(c, VoiceService.class).putExtra(BY_ITSELF, true)); }
            catch (RuntimeException e) { core.ai.audit.record("voice", "app", "a escuta não voltou sozinha: " + e.getClass().getSimpleName()); offer(c); }
        });
    }

    private static void offer(Context c) {
        Integer end = AndroidProbes.lastEnd(c);
        String why = end == null ? null : tech.elonext.ai.diagnostics.ProcessEnd.words(end);
        offer(c, why == null ? "Toque para voltar a ouvir." : Character.toUpperCase(why.charAt(0)) + why.substring(1) + ". Toque para voltar a ouvir.");
    }

    private static void offer(Context c, String text) {
        if (!Reminders.canNotify(c)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Escuta por voz", NotificationManager.IMPORTANCE_LOW));
        PendingIntent tap = PendingIntent.getActivity(c, 9, new Intent(c, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(OFFER, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_ghost).setContentTitle("A escuta foi interrompida")
            .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(tap).setAutoCancel(true).setShowWhen(false).build());
    }

    private String key() {
        VoiceStack v = core.voice();
        return opened && over(v) && holds() ? "asking" : v.pausedByOwner() ? "paused" : v.state() == State.PAUSED ? "held" : v.muted() ? "muted" : v.handsFree() || !opened ? "on " + v.wakeNames() : "session";
    }

    private void refresh() {
        if (ended || destroyed) return;
        VoiceStack v = core.voice();
        // The conversation is over. After what is already on its way to this thread: the answer itself may still be there.
        if (opened && over(v) && !holds()) { main.post(() -> { if (opened && over(v) && !holds()) end(false); }); return; }
        long now = android.os.SystemClock.uptimeMillis();
        boolean own = opened && GhostOverlay.on(this);
        island.live(opened && (own || GhostIsland.on(this)) ? live(v) : AssistantState.DESATIVADO);
        main.removeCallbacks(again);
        capsule(own, now);
        long wait = own ? -1 : island.delay(now), change = island.pending(now);   // with the capsule, Android's chip would say the same twice
        if (wait > 0) { main.postDelayed(again, wait); return; }
        if (change > 0) main.postDelayed(again, change);
        String k = key();
        if (wait < 0 && k.equals(shown) && !(own && top)) return;
        if (!k.equals(shown)) written = null;
        shown = k;
        GhostState s = own ? GhostState.IDLE : island.send(now);
        top = s != GhostState.IDLE;
        getSystemService(NotificationManager.class).notify(ID, s == GhostState.IDLE ? notification()
            : GhostIsland.build(this, builder(), s, v.stage(), action(s == GhostState.ERROR ? "Tentar de novo" : "Encerrar", s == GhostState.ERROR ? SESSION : v.handsFree() ? PAUSE : STOP, s == GhostState.ERROR ? 4 : 6)));
    }

    /** The microphone is closed and a question over the other app still waits for a touch: this stays until the answer or the end of its time. */
    private boolean holds() {
        return question != null && !ElxApp.visible && GhostOverlay.on(this) && !getSystemService(android.app.KeyguardManager.class).isDeviceLocked()
            && island.now(android.os.SystemClock.uptimeMillis()) == GhostState.CONFIRM;
    }

    private static boolean over(VoiceStack v) { return v.state() == State.STOPPED && !v.inUse(); }

    /** "Ouvindo" only with the microphone really open and Android delivering its sound. */
    private static AssistantState live(VoiceStack v) {
        if (v.muted() && !v.speaking()) return AssistantState.PAUSADO;
        AssistantState s = AssistantState.of(v.state().name(), v.sessionOpen() || !v.handsFree(), v.stage());
        return s == AssistantState.ESCUTANDO && !v.listening() ? AssistantState.INICIALIZANDO : s;
    }

    /** The animated capsule, only outside the app: inside it the app has its own. */
    private void capsule(boolean own, long now) {
        GhostState s = island.now(now);
        if (s == GhostState.IDLE && (core.voice().state() == State.PAUSED || core.voice().muted())) s = GhostState.SILENT;
        boolean show = own && !ElxApp.visible && (s.open() || core.prefs.getBoolean(GhostOverlay.RESTING, false) || over != null && over.reading());
        if (!show) { if (over != null) over.show(null); return; }
        if (over == null) over = new GhostOverlay(this, touch);
        over.show(s);
        if (s == GhostState.CONFIRM) { if (question == null) over.ask(); else over.ask(question); }
    }

    private final GhostOverlay.Touch touch = new GhostOverlay.Touch() {
        @Override public void tap(GhostState s) {
            VoiceStack v = core.voice();
            switch (s) {
                case THINKING: case EXECUTING: case RESPONDING: v.interrupt(); break;
                case LISTENING: v.endSession(); break;
                case SILENT: v.resume(); break;
                default:   // resting, or something to try again: the microphone is already with this service
                    v.control(() -> { try { v.openSession(); } catch (RuntimeException | UnsatisfiedLinkError e) { v.failed("Não consegui ouvir agora."); } });
            }
        }
        @Override public void closed() { refresh(); }
        @Override public void answer(String word) { if (core.voice().reply(word)) { question = null; if (over != null) over.ask(); } else toast("Ainda estou no pedido anterior. Toque de novo em instantes."); }
    };

    /** What was asked, to read over the other app. Never over the lock screen. */
    private void card(tech.elonext.ai.core.Response r) {
        String heading = GhostOverlay.heading(r);
        if (over == null || heading == null || ElxApp.visible || !core.prefs.getBoolean(GhostOverlay.CARDS, true) || getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) return;
        over.result(heading, r.text);
    }

    /** The answer nobody heard: the whole of it to read or, where a card cannot be, where to find it. */
    private void unheard(tech.elonext.ai.core.Response r) {
        if (ElxApp.visible || r == null || MainActivity.waits(r)) return;     // the question that waits has its own card
        // The app that was opened took the sound: what was asked is on the screen.
        if (core.voice().lost() && tech.elonext.ai.design.RobotState.outcome(r) == tech.elonext.ai.design.RobotState.SUCCESS) return;
        boolean own = r.route == tech.elonext.ai.core.Response.Route.MEMORY;     // what is remembered about the owner is not shown over other apps
        if (own || !cards()) { notice("Já respondi. Abra o ELONEXT para ler."); trouble = null; return; }
        String heading = GhostOverlay.heading(r);
        over.result(heading == null ? "Resposta" : heading, r.text);
    }

    /** The place for a card, also when the capsule was resting out of the screen. */
    private boolean place() {
        if (ended || destroyed || !GhostOverlay.on(this) || getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) return false;
        if (over == null) over = new GhostOverlay(this, touch);
        if (!over.attached()) over.show(island.now(android.os.SystemClock.uptimeMillis()));
        return over.attached();
    }

    private boolean cards() { return core.prefs.getBoolean(GhostOverlay.CARDS, true) && place(); }

    private String trouble;   // the last problem told and not followed by an answer: what the notification says if the listening ends with it

    /** A problem said where the owner is: over the app in front or, without the capsule or with the phone locked, in the notification. Never what was said or answered. */
    private void notice(String m) {
        if (ElxApp.visible || m == null || m.isEmpty()) return;     // the app shows it by itself
        trouble = m;
        if (place()) { over.result("Aviso", m); return; }
        String[] w = {"Aviso", m};
        show(w);
        main.postDelayed(() -> { if (written == w) show(null); }, 60_000);
        toast(m);
    }

    private void toast(String m) { if (!ElxApp.visible) android.widget.Toast.makeText(getApplicationContext(), m, android.widget.Toast.LENGTH_LONG).show(); }

    private void uncover(boolean now) { ElxApp.watcher = null; if (over != null) { if (now) over.show(null); else over.leave(); } over = null; }

    private Notification.Builder builder() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Escuta por voz", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 5, new Intent(this, MainActivity.class).putExtra("screen", "voz"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ghost).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE);
    }

    private Notification notification() {
        Notification.Builder b = builder();
        switch (shown) {
            case "paused": b.setContentTitle("Escuta pausada").addAction(action("Retomar", RESUME, 2)); break;
            case "held": b.setContentTitle("Escuta em espera").setContentText("Volta sozinha daqui a pouco."); break;
            case "muted": b.setContentTitle("Não estou ouvindo").setContentText(OtherEdition.installed(this) ? "O " + OtherEdition.label() + " pode estar com o microfone." : "Outro aplicativo está com o microfone."); break;
            case "asking": b.setContentTitle("Esperando a sua confirmação").setContentText("O microfone está desligado."); break;
            case "session": b.setContentTitle("Ouvindo você"); break;
            default: b.setContentTitle("Pronto para ouvir").setContentText("Diga " + names(core.voice().wakeNames()) + ".").addAction(action("Pausar", PAUSE, 3));
        }
        if (written != null) b.setContentTitle(written[0]).setContentText(written[1]).setStyle(new Notification.BigTextStyle().bigText(written[1]));
        return b.addAction(write()).addAction(action("Desligar", STOP, 1)).build();
    }

    static final String TYPED = "tech.elonext.ai.TYPED", TEXT = "texto";
    private String[] written;   // the last written request and its answer, until the listening changes

    /** A request in writing without opening the app: Android's own answer field in this notification. */
    private Notification.Action write() {
        // Mutable because Android writes the text into it; the explicit class keeps anyone else from redirecting it.
        PendingIntent to = PendingIntent.getService(this, 7, new Intent(this, VoiceService.class).setAction(TYPED), PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        Notification.Action.Builder b = new Notification.Action.Builder(null, "Escrever", to).addRemoteInput(new android.app.RemoteInput.Builder(TEXT).setLabel("Seu pedido").build()).setAllowGeneratedReplies(false);
        if (Build.VERSION.SDK_INT >= 31) b.setAuthenticationRequired(true);
        return b.build();
    }

    private void typed(Intent intent) {
        android.os.Bundle in = android.app.RemoteInput.getResultsFromIntent(intent);
        CharSequence said = in == null ? null : in.getCharSequence(TEXT);
        String text = said == null ? "" : tech.elonext.ai.util.Text.clip(said.toString().trim(), 500);
        // Android keeps the field spinning until this notification changes, so every path shows it again.
        if (text.isEmpty() || getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) { show(text.isEmpty() ? null : new String[] {"Desbloqueie o aparelho", "Depois escreva o pedido de novo."}); return; }
        show(new String[] {text, "Pensando…"});
        core.aiThread.execute(() -> {
            tech.elonext.ai.core.Response r = core.ai.handle(tech.elonext.ai.core.Request.text(text), null);
            Reminders.schedule(this);
            main.post(() -> show(new String[] {text, r.text}));
        });
    }

    private void show(String[] w) {
        if (ended || destroyed) return;
        written = w; shown = key(); top = false;
        getSystemService(NotificationManager.class).notify(ID, notification());
    }

    private Notification.Action action(String label, String action, int code) {
        return new Notification.Action.Builder(null, label, PendingIntent.getService(this, code, new Intent(this, VoiceService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build();
    }

    /** "Elonext", "IT" ou "Jarvis": the first three are enough for a notification. */
    static String names(String list) {
        List<String> n = WakeWord.names(list);
        StringBuilder b = new StringBuilder();
        int last = Math.min(3, n.size()) - 1;
        for (int i = 0; i <= last; i++) b.append(i == 0 ? "" : i == last ? " ou " : ", ").append('“').append(n.get(i)).append('”');
        return b.toString();
    }

    /** @param asked by the owner, or never begun: nothing to explain */
    private void end(boolean asked) {
        if (ended) return;
        ended = true; opened = false;
        main.removeCallbacks(again);
        uncover(asked);
        // The listening the owner left on ended by a problem: it is said and stays, with the tap that brings it back.
        if (!asked && trouble != null && !ElxApp.visible && core.prefs.getBoolean(WANTED, false)) offer(this, trouble);
        trouble = null;
        PlaceWatcher.serviceForeground = false;
        if (core != null) { core.voice().removeView(view); PlaceWatcher.sync(this, core); }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(last);
    }

    private volatile boolean destroyed;

    @Override public void onDestroy() {
        destroyed = true;
        main.removeCallbacks(again);
        uncover(true);
        PlaceWatcher.serviceForeground = false;
        if (core != null) PlaceWatcher.sync(this, core);
        // Ended by Android and not by the owner: the microphone goes with the service that announced it.
        if (!ended && core != null) { VoiceStack v = core.voice(); v.removeView(view); v.control(v::stop); }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
