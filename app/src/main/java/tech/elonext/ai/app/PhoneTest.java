package tech.elonext.ai.app;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.diagnostics.PhoneTrial;
import tech.elonext.ai.diagnostics.PhoneTrial.Place;
import tech.elonext.ai.diagnostics.ProcessEnd;
import tech.elonext.ai.voice.VoiceDiagnostics;
import tech.elonext.ai.voice.VoiceTrial;
import tech.elonext.ai.voice.WakeWord;

/**
 * "Testar neste celular": a guided test the owner does alone, speaking to the real assistant with its real listening. What it
 * watches is what every screen watches ({@link VoiceStack.View}), so it does not depend on which engine hears or speaks.
 * {@link PhoneTrial} judges; here only the steps, the waiting and what Android says of the phone.
 */
final class PhoneTest {
    static final String SCREEN = "Testar neste celular";
    private static final String KEPT = "teste_celular", STEP = "teste_celular_passo";
    /** Speaking again is part of it: only this long without being understood counts as a failure. */
    private static final int PATIENCE_MS = 30_000, OPENING_MS = 25_000, AWAY_MS = 10_000;

    private enum Step { INTRO, OPENING, HOUR, SUM, DAY, HEARD, OTHER, OTHER_ASK, OFF, OFF_ASK, DONE }

    private static PhoneTest live;

    private final Core core;
    private final Handler main = new Handler(Looper.getMainLooper());
    private PhoneTrial trial = new PhoneTrial();
    private Step step = Step.INTRO;
    private String note = "";
    private long stepAt, awayAt, offAt;
    private boolean wrong, wasOn, watching;
    private WeakReference<MainActivity> screen = new WeakReference<>(null);
    private WeakReference<TextView> status = new WeakReference<>(null);

    // One request on its way: from the words recognized to the answer ready.
    private String asked;
    private long heardAt, waitMs;
    private Place where;
    private boolean right, sound;

    private PhoneTest(Core core) {
        this.core = core;
        PhoneTrial before = PhoneTrial.of(core.prefs.getString(KEPT, null));
        if (before == null) return;
        trial = before;
        if (trial.finished()) { step = Step.DONE; return; }
        Integer end = AndroidProbes.lastEnd(core.context);
        trial.resumed(process(), end == null ? null : ProcessEnd.words(end));
        try { step = Step.valueOf(core.prefs.getString(STEP, "")); } catch (IllegalArgumentException e) { step = Step.INTRO; }
        note = "O aplicativo foi encerrado no meio do teste, e isso já ficou anotado. Pode continuar.";
        if (step == Step.INTRO || step == Step.DONE) step = Step.OPENING;
        watch(true);
    }

    private static long process() { return android.os.Process.getStartElapsedRealtime(); }

    static View build(MainActivity a, Core core) {
        if (live == null) live = new PhoneTest(core);
        return live.draw(a);
    }

    // ------------------------------------------------------------------ tela

    private View draw(MainActivity a) {
        screen = new WeakReference<>(a);
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        TextView st = Ui.muted(a, note);
        st.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status = new WeakReference<>(st);
        String name = name();
        switch (step) {
            case INTRO:
                Ui.intro(col, null, "Em uns três minutos, você fala comigo e eu mostro o que funciona de verdade neste celular.");
                Ui.add(col, Ui.card(a, Ui.body(a, "Você vai:\n1. Fazer três pedidos por voz.\n2. Fazer um pedido com outro aplicativo aberto.\n3. Fazer um pedido com a tela apagada.")));
                Ui.add(col, Ui.muted(a, "Fique em um lugar calmo, aumente o volume e tire o celular do carregador. O resultado é só texto: sem áudio, sem o que você disse e sem dados pessoais."));
                Ui.add(col, Ui.actions(a, Ui.button(a, "Começar", true, v -> begin())));
                break;
            case OPENING:
                ask(a, col, 1, "Ligando a escuta", "Se o Android pedir o microfone, permita.", st);
                if (wrong) Ui.add(col, Ui.actions(a, Ui.button(a, "Tentar de novo", true, v -> go(Step.OPENING)), Ui.button(a, "Terminar", false, v -> finish())));
                break;
            case HOUR: case SUM: case DAY:
                ask(a, col, step.ordinal(), "Diga: “" + name + ", " + phrase() + "”", "Fale normalmente, com o celular à sua frente.", st);
                skip(a, col, step == Step.DAY ? Step.HEARD : Step.values()[step.ordinal() + 1]);
                break;
            case HEARD: question(a, col, 4, "Você ouviu as respostas?", "Vale a minha voz saindo do celular, não o texto na tela.", Place.FRONT, Step.OTHER); break;
            case OTHER:
                ask(a, col, 5, "Agora, fora do ELONEXT", "Toque no botão. Na tela inicial, abra qualquer aplicativo e diga: “" + name + ", " + phrase() + "”. Depois volte aqui.", st);
                Ui.add(col, Ui.actions(a, Ui.button(a, "Ir para a tela inicial", true, v -> {
                    try { a.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); } catch (android.content.ActivityNotFoundException e) { a.moveTaskToBack(true); }
                })));
                skip(a, col, Step.OFF);
                break;
            case OTHER_ASK: question(a, col, 5, "As configurações do celular abriram e você me ouviu?", "Responda “Não” se faltou uma das duas coisas.", Place.OTHER_APP, Step.OFF); break;
            case OFF:
                ask(a, col, 6, "Com a tela apagada", "Aperte o botão de desligar a tela e espere uns " + (PhoneTrial.SCREEN_OFF_S + 5) + " segundos. Com ela ainda apagada, diga: “" + name + ", " + phrase() + "”. Depois ligue a tela e volte aqui.", st);
                skip(a, col, Step.DONE);
                break;
            case OFF_ASK: question(a, col, 6, "Você ouviu a resposta com a tela apagada?", "Vale mesmo que a tela tenha acendido depois.", Place.SCREEN_OFF, Step.DONE); break;
            default: result(a, col);
        }
        return root[0];
    }

    private void ask(MainActivity a, LinearLayout col, int n, String what, String how, TextView st) {
        Ui.add(col, Ui.muted(a, "Passo " + n + " de 6"));
        TextView t = Ui.title(a, what);
        Ui.add(col, t);
        Ui.add(col, Ui.body(a, how));
        Ui.add(col, Ui.card(a, st));
    }

    private void skip(MainActivity a, LinearLayout col, Step next) {
        Ui.add(col, Ui.actions(a, wrong ? Ui.button(a, "Tentar de novo", true, v -> go(step)) : null, Ui.button(a, wrong ? "Continuar" : "Pular", false, v -> advance(next))));
    }

    private void question(MainActivity a, LinearLayout col, int n, String what, String how, Place p, Step next) {
        Ui.add(col, Ui.muted(a, "Passo " + n + " de 6"));
        Ui.add(col, Ui.title(a, what));
        Ui.add(col, Ui.body(a, how));
        Ui.add(col, Ui.actions(a, Ui.button(a, "Sim", true, v -> { trial.confirm(p, true); advance(next); }), Ui.button(a, "Não", false, v -> { trial.confirm(p, false); advance(next); })));
    }

    private void result(MainActivity a, LinearLayout col) {
        int ok = trial.count(PhoneTrial.Verdict.PASSED), bad = trial.count(PhoneTrial.Verdict.FAILED), not = trial.count(PhoneTrial.Verdict.NOT_TESTED);
        Ui.intro(col, null, bad == 0 && not == 0 ? "Tudo o que testei passou neste celular." : ok + " passaram, " + bad + (bad == 1 ? " não passou" : " não passaram") + " e " + not + (not == 1 ? " ficou" : " ficaram") + " sem teste.");
        LinearLayout list = Ui.group(col, "Resultado");
        for (PhoneTrial.Line l : trial.lines()) {
            String why = l.why.isEmpty() ? null : Character.toUpperCase(l.why.charAt(0)) + l.why.substring(1);
            list.addView(Ui.listRow(a, 0, l.item.title, why, Ui.text(a, l.verdict.label, 13, l.verdict == PhoneTrial.Verdict.FAILED ? Ui.ACCENT : Ui.MUTED, false), null));
        }
        Ui.add(col, Ui.actions(a, Ui.button(a, "Compartilhar", true, v -> {
                String text = report();
                Ui.confirm(a, "Compartilhar resultado", "Vai só o texto abaixo, para quem você escolher.\n\n" + text, "Escolher para quem",
                    () -> a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Teste do ELONEXT").putExtra(Intent.EXTRA_TEXT, text), "Compartilhar")));
            }),
            Ui.button(a, "Copiar", false, v -> { a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Teste do ELONEXT", report())); a.toast("Resultado copiado."); }),
            Ui.button(a, "Testar de novo", false, v -> { trial = new PhoneTrial(); core.prefs.edit().remove(KEPT).remove(STEP).apply(); go(Step.INTRO); })));
        Ui.add(col, Ui.muted(a, "“Não testado” não conta como aprovado. A bateria é só uma medida curta."));
    }

    private void redraw() {
        MainActivity a = screen.get();
        TextView t = status.get();
        if (a != null && !a.isDestroyed() && (t == null || t.getParent() == null || t.isAttachedToWindow())) a.later(() -> { if (MainActivity.visible) a.refreshIf(SCREEN); }, 0);
    }

    private void tell(String s) { note = s; TextView t = status.get(); if (t != null && !s.contentEquals(t.getText())) t.setText(s); }

    // ------------------------------------------------------------------ roteiro

    private String name() {
        List<String> n = WakeWord.names(core.prefs.getString("voice_wake", null));
        return n.isEmpty() ? "Elonext" : n.get(0);
    }

    private String phrase() { return step == Step.SUM ? "quanto é doze mais oito?" : step == Step.DAY ? "que dia é hoje?" : step == Step.OTHER ? "abre as configurações" : "que horas são?"; }

    private void begin() {
        trial = new PhoneTrial();
        trial.begin(System.currentTimeMillis(), process());
        wasOn = core.voice().handsFree();
        measure();
        go(Step.OPENING);
        watch(true);
    }

    private void advance(Step next) { if (next == Step.DONE) finish(); else go(next); }

    private void go(Step next) {
        step = next; wrong = false; asked = null; awayAt = offAt = 0;
        stepAt = SystemClock.elapsedRealtime();
        keep();
        tell(next == Step.OPENING ? "Abrindo o microfone…" : "Estou ouvindo.");
        MainActivity a = screen.get();
        if (next == Step.OPENING && a != null && !open()) a.activate();
        redraw();
    }

    private void keep() { core.prefs.edit().putString(KEPT, trial.begun() ? trial.toJson() : null).putString(STEP, step.name()).apply(); }

    private boolean open() { VoiceStack v = core.voice(); return v.handsFree() && v.listening() && !v.muted(); }

    private void finish() {
        watch(false);
        measure();
        MainActivity a = screen.get();
        // As it was before the test: a listening that only the test wanted does not stay on.
        if (!wasOn && core.voice().handsFree() && a != null) a.startService(new Intent(a, VoiceService.class).setAction(VoiceService.STOP));
        core.ioThread.execute(() -> main.post(() -> { trial.end(System.currentTimeMillis()); step = Step.DONE; wrong = false; note = ""; keep(); redraw(); }));   // after the last measure, on the same thread
    }

    /** Off the main thread: reading the memory of the process takes a moment. */
    private void measure() {
        final PhoneTrial t = trial;
        Context c = core.context;
        core.ioThread.execute(() -> {
            android.os.Debug.MemoryInfo m = new android.os.Debug.MemoryInfo();
            android.os.Debug.getMemoryInfo(m);
            ActivityManager.MemoryInfo all = new ActivityManager.MemoryInfo();
            c.getSystemService(ActivityManager.class).getMemoryInfo(all);
            t.memory(m.getTotalPss() / 1024, all.lowMemory);
            BatteryManager b = c.getSystemService(BatteryManager.class);
            t.battery(b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), core.device.snapshot().charging);
        });
    }

    // ------------------------------------------------------------------ o que acontece enquanto a pessoa fala

    private final BroadcastReceiver light = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (step != Step.OFF) return;
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) offAt = SystemClock.elapsedRealtime();
            else if (offAt > 0) back();
        }
    };

    private void watch(boolean on) {
        if (on == watching) return;
        watching = on;
        main.removeCallbacks(tick);
        if (!on) { core.voice().removeView(ears); core.context.unregisterReceiver(light); return; }
        core.voice().addView(ears);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        core.context.registerReceiver(light, f);
        main.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!watching) return;
            main.postDelayed(this, 500);
            long now = SystemClock.elapsedRealtime();
            if (wrong || asked != null && now - heardAt < PATIENCE_MS) return;
            switch (step) {
                case OPENING:
                    if (open()) { trial.listening(true); go(Step.HOUR); }
                    else if (now - stepAt > OPENING_MS) { trial.listening(false); fail(core.voice().muted() ? "O microfone abriu, mas veio mudo. Feche outros aplicativos que gravam." : "A escuta não ligou."); }
                    break;
                case HOUR: case SUM: case DAY:
                    if (!ElxApp.visible) stepAt = now;   // the time counts only in front of this screen
                    else if (now - stepAt > PATIENCE_MS) { trial.nothing(Place.FRONT); fail("Não entendi nenhum pedido em 30 segundos."); }
                    break;
                case OTHER:
                    if (!ElxApp.visible) { if (awayAt == 0) awayAt = now; }
                    else if (awayAt > 0) { boolean long_ = now - awayAt > AWAY_MS; awayAt = 0; if (long_) { trial.nothing(Place.OTHER_APP); fail("Não atendi enquanto você estava em outro aplicativo."); } }
                    break;
                default:
            }
        }
    };

    /** The screen is on again: either the request was answered, or it was not. */
    private void back() {
        int s = (int) ((SystemClock.elapsedRealtime() - offAt) / 1000);
        offAt = 0;
        if (asked != null || step != Step.OFF) return;
        if (s < PhoneTrial.SCREEN_OFF_S) { tell("A tela ficou apagada só " + s + " segundos. Tente de novo, esperando um pouco mais."); return; }
        trial.screenOff(s); trial.nothing(Place.SCREEN_OFF);
        fail("Não atendi com a tela apagada.");
    }

    private void fail(String why) { wrong = true; asked = null; keep(); tell(why); redraw(); }

    /** What the sentence means, compared without doing it, as in the voice test. Its text is not kept. */
    private boolean understood(String heard) {
        String want = phrase();
        return new VoiceTrial(core.ai::meaning, WakeWord.fromList(core.prefs.getString("voice_wake", null)))
            .add(VoiceTrial.Place.QUIET, want, heard, new VoiceDiagnostics.Turn()).outcome == VoiceTrial.Outcome.RIGHT;
    }

    private Place place() { return !core.context.getSystemService(PowerManager.class).isInteractive() ? Place.SCREEN_OFF : ElxApp.visible ? Place.FRONT : Place.OTHER_APP; }

    private Place wanted() { return step == Step.OTHER ? Place.OTHER_APP : step == Step.OFF ? Place.SCREEN_OFF : step == Step.HOUR || step == Step.SUM || step == Step.DAY ? Place.FRONT : null; }

    private final VoiceStack.View ears = new VoiceStack.View() {
        @Override public void onUser(String text) {
            final long at = SystemClock.elapsedRealtime();
            final Place p = place();
            VoiceDiagnostics.Turn d = core.voice().diagnostics.last();
            final long waited = d == null ? 0 : d.endSilenceMs + (d.ahead ? 0 : d.recognizeMs);
            main.post(() -> {
                if (wanted() != p || wrong || asked != null) return;
                if (p == Place.SCREEN_OFF && offAt > 0) trial.screenOff((int) ((at - offAt) / 1000));
                asked = text; heardAt = at; where = p; waitMs = waited; sound = false; right = understood(text);
                tell("Entendi. Respondendo…");
            });
        }
        @Override public void onSpeakLevel(float rms) { if (rms > 0.01f) sound = true; }
        @Override public void onAnswer(Response r) {
            final long at = SystemClock.elapsedRealtime();
            main.post(() -> {
                if (asked == null) return;
                final boolean ok = right && r.route != Response.Route.ERROR && r.route != Response.Route.REFUSE && r.route != Response.Route.CLARIFY;
                final long took = Math.max(1, at - heardAt);
                sound |= core.voice().speaking();
                main.postDelayed(() -> answered(ok, took), 2500);   // the sound starts together with the answer or a little after it
            });
        }
    };

    private void answered(boolean ok, long took) {
        if (asked == null) return;
        sound |= core.voice().speaking();
        trial.said(where, ok, took, waitMs, sound);
        asked = null;
        if (!ok) { fail("Entendi outra coisa. Isso já ficou anotado."); return; }
        switch (step) {
            case HOUR: go(Step.SUM); break;
            case SUM: go(Step.DAY); break;
            case DAY: go(Step.HEARD); break;
            case OTHER: go(Step.OTHER_ASK); break;
            case OFF: go(Step.OFF_ASK); break;
            default:
        }
    }

    // ------------------------------------------------------------------ relatório

    private String report() {
        Context c = core.context;
        List<String> how = new ArrayList<>();
        AudioManager am = c.getSystemService(AudioManager.class);
        how.add("volume em " + Math.round(am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))) + "%");
        how.add(c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()) ? "bateria sem restrição" : "bateria com restrição do Android");
        how.add(c.getSystemService(PowerManager.class).isPowerSaveMode() ? "economia de bateria ligada" : "economia de bateria desligada");
        how.add(GhostOverlay.allowed(c) ? "pode aparecer sobre outros aplicativos" : "não pode aparecer sobre outros aplicativos");
        how.add(AssistantRole.held(c) ? "é o assistente do celular" : "não é o assistente do celular");
        return trial.report(BuildConfig.VERSION_NAME, Build.MANUFACTURER + " " + Build.MODEL + ", " + PhoneRead.maker().system + ", Android " + Build.VERSION.RELEASE, how);
    }
}
