package tech.elonext.ai.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import tech.elonext.ai.agent.Reminders.Item;
import tech.elonext.ai.bridge.ClientRegistry;
import tech.elonext.ai.context.Personality;
import tech.elonext.ai.context.PromptBuilder;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.knowledge.DocumentParser;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.memory.Memory;
import tech.elonext.ai.memory.MemoryStore;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelPacks;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.sdk.ElonextClient;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.voice.Calibration;
import tech.elonext.ai.voice.SpeakerGate;
import tech.elonext.ai.voice.VoiceDiagnostics;
import tech.elonext.ai.voice.VoiceEnrollment;
import java.io.File;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The owner's interface. Every control here calls real code in intelligence-core or the Android adapters;
 * nothing is decorative. Work runs on Core's threads and results are posted back to the UI thread.
 */
public final class MainActivity extends Activity {
    private static final int REQ_DOC = 10, REQ_MODEL = 11, REQ_EXPORT = 12, REQ_IMPORT_MEM = 13, REQ_MIC = 14, REQ_NOTIF = 15, REQ_READ_IMAGE = 16, REQ_UNDERSTAND = 17, REQ_VIDEO = 18, REQ_PLUGIN = 19, REQ_SAVE_DOC = 20, REQ_ATTACH = 21, REQ_ENROLL = 22, REQ_SCREEN = 24, REQ_ORGANIZE = 25;
    static final int REQ_AUDIO = 23, REQ_PACK = 26, REQ_SKILLS_IN = 27, REQ_LOCATION = 28;
    /** Set while a picker opened from the chat is open: its result is answered in the chat instead of a dialog. */
    private boolean attachFromChat;
    private volatile byte[] pendingDocBytes;
    /** The interface is on the screen now ("fecha tudo" closes only what is open). */
    static volatile boolean visible;

    private Core core;
    private FrameLayout content;
    private View back, center;
    private TextView heading;
    private HomeScreen home;
    /** Category left open in the Control Center, so coming back from a screen lands where the owner was. */
    int centerOpen = -1;
    private FrameLayout overlay;
    private PlanetView planet;
    private String current = "";
    private String pendingModelImport;
    private SpeechRecognizer recognizer;

    // Chat state survives screen switches.
    private View chatView;
    private LinearLayout chatList;
    private ScrollView chatScroll;
    private EditText chatInput;
    private TextView chatStage;
    private Button sendButton, stopButton;
    private boolean busy;

    private final Map<String, String> downloadStatus = new LinkedHashMap<>();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        core = Core.get(this);
        Ui.apply(Ui.choose(this, core.prefs.getString("theme", "escuro")));
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        getWindow().getDecorView().setBackgroundColor(Ui.BG);
        if (!Ui.theme.dark && Build.VERSION.SDK_INT >= 26)
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        overlay = new FrameLayout(this);
        // targetSdk 35 draws edge to edge on Android 15+: pad for the system bars and for the keyboard explicitly, so the
        // message field and its buttons are never under the keyboard or the gesture bar (0.6.0, etapa 37).
        overlay.setOnApplyWindowInsetsListener((v, in) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = in.getInsets(android.view.WindowInsets.Type.ime());
                l = bars.left; t = bars.top; r = bars.right; b = Math.max(bars.bottom, ime.bottom);
            } else {
                l = in.getSystemWindowInsetLeft(); t = in.getSystemWindowInsetTop(); r = in.getSystemWindowInsetRight(); b = in.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, b);
            return in;
        });
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        overlay.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header: at home only the name and the way to the Control Center; inside, the way back and where you are.
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 4));
        back = Ui.plainIcon(this, R.drawable.ic_back, "Voltar", v -> goBack());
        header.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        heading = Ui.text(this, "", 14, Ui.TEXT, true);
        heading.setGravity(Gravity.CENTER);
        Ui.heading(heading);
        header.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        center = Ui.plainIcon(this, R.drawable.ic_system, "Central de controle", v -> { centerOpen = -1; show(Navigation.CENTER); });
        header.addView(center, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        root.addView(header);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(overlay);

        if (core.prefs.getBoolean("planet", true)) {
            planet = new PlanetView(this, core.device::snapshot);
            planet.profile(tech.elonext.ai.design.PlanetQuality.parse(core.prefs.getString("planetQuality", "SMART")));
            planet.setAlpha(0f);
            planet.setScaleX(0.96f); planet.setScaleY(0.96f);
            // Intro: under one second and never blocking; the chat is usable from the first frame.
            planet.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(tech.elonext.ai.design.Motion.INTRO)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        }

        String first = screenFor(getIntent());
        show(Navigation.HOME.equals(first) && !core.prefs.getBoolean("setup_done", false) ? Navigation.SETUP : first);
        if (saved == null) runRoutineFrom(getIntent());
        screenResultFrom(getIntent());
        if (saved == null) approvalFrom(getIntent());
        maybeShowTask();
        arrived();
        core.ioThread.execute(() -> { core.ai.memory.consolidate(); core.indexPending(); Reminders.schedule(this); });
    }

    /** Leaving the screen: vectors still missing are embedded later by Android, only while charging (IndexJob). */
    @Override protected void onStop() {
        super.onStop();
        OwnerLock.drop();
        if (core.engines.embeddingAvailable()) IndexJob.schedule(this);
    }

    /** Coming back to a locked screen asks again; until then nothing of it shows. */
    @Override protected void onStart() {
        super.onStart();
        Navigation.Item item = content == null || current == null ? null : Navigation.find(current);
        if (item == null || !item.sensitive || !OwnerLock.on(core.prefs) || OwnerLock.open() || confirming) return;
        content.setVisibility(View.INVISIBLE);
        guarded("Abrir " + item.title, () -> content.setVisibility(View.VISIBLE), () -> { content.setVisibility(View.VISIBLE); open(Navigation.HOME, false); });
    }

    @Override protected void onResume() {
        super.onResume(); visible = true;
        // T64: the core asks for location only when the owner saves a place or creates a place routine; the dialog needs this screen.
        PlaceWatcher.asker = () -> runOnUiThread(this::askLocation);
        if ("Assistente do Android".equals(current) || PermissionCenter.SCREEN.equals(current)) refresh(); if (planet != null) planet.resumeRendering(); }

    @Override protected void onPause() { visible = false; PlaceWatcher.asker = null; if (planet != null) planet.pauseRendering(); super.onPause(); }

    @Override protected void onDestroy() {
        // The voice stack lives in the process; the views given to it hold this Activity. Leaving them set leaked every
        // Activity recreated by a theme or planet change (0.6.0 audit).
        core.voice().setView(null);
        if (planet != null) planet.release();
        if (recognizer != null) recognizer.destroy();
        super.onDestroy();
    }

    /** Launcher shortcuts and the widget reopen the running activity (singleTask) on the screen they name. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.hasExtra("open") || intent.hasExtra("screen")) show(screenFor(intent));
        runRoutineFrom(intent);
        screenResultFrom(intent);
        approvalFrom(intent);
        arrived();
    }

    /** Left by another screen of this app, never by an intent: runs once when this one gets to the front. */
    static java.util.function.Consumer<MainActivity> onFront;

    private void arrived() {
        java.util.function.Consumer<MainActivity> then = onFront;
        onFront = null;
        if (then != null) then.accept(this);
    }

    /**
     * JARVIS (or the "quer se conectar" notification) asked to show its pending request. The extra only chooses which
     * request is shown: identity and state come from the registry, and nothing is granted without the owner's tap here.
     */
    private void approvalFrom(Intent intent) {
        String pkg = intent == null ? null : intent.getStringExtra("approve_client");
        if (pkg == null) return;
        intent.removeExtra("approve_client");
        for (ClientRegistry.Client c : core.clients.list())
            if (c.pkg.equals(pkg) && c.state == ClientRegistry.State.PENDING && ClientRegistry.recognized(c.pkg, c.cert)) { guarded("Ver o pedido de conexão", () -> approve(c, true)); return; }
    }

    /** The owner tapped the "Tela lida" notification (T42): the result, kept only in memory, is shown once. */
    private void screenResultFrom(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("screen_result", false)) return;
        intent.removeExtra("screen_result");
        String r = ScreenCapture.lastResult;
        ScreenCapture.lastResult = null;
        if (r != null) Ui.info(this, "Tela lida", r);
    }

    /** The owner tapped a routine notification (T26): that tap is the confirmation, and the app is in front now. */
    private void runRoutineFrom(Intent intent) {
        long id = intent == null ? -1 : intent.getLongExtra(RoutineRunner.EXTRA, -1);
        if (id < 0) return;
        intent.removeExtra(RoutineRunner.EXTRA);   // not again after rotation or recreation
        if (!RoutineRunner.key(core).equals(intent.getStringExtra(RoutineRunner.KEY))) return;   // sent by another app, not by our notification
        core.ioThread.execute(() -> {
            tech.elonext.ai.core.Response r = core.ai.runRoutine(id);
            runOnUiThread(() -> Ui.dialog(this).setTitle("Rotina").setMessage(r.text).setPositiveButton("OK", null).show());
        });
    }

    static String screenFor(Intent intent) {
        String s = intent == null ? null : intent.getStringExtra("screen"), open = intent == null ? null : intent.getStringExtra("open");
        if (open != null) return Navigation.resolve(open);   // asked by voice or by text (DeviceCommands SCREEN)
        if ("lembretes".equals(s)) return "Lembretes";
        if ("voz".equals(s)) return "Voz";
        if ("integracoes".equals(s)) return "Integrações";
        return "conversa".equals(s) ? Navigation.CHAT : Navigation.HOME;
    }

    void show(String name) {
        final String screen = Navigation.resolve(name);
        Navigation.Item item = Navigation.find(screen);
        boolean same = screen.equals(current);
        if (item != null && item.sensitive && !same) {
            guarded("Abrir " + item.title, () -> open(screen, false), () -> { if (current.isEmpty()) open(Navigation.HOME, false); });   // refused on the way in: never an empty screen
            return;
        }
        open(screen, same);
    }

    private void open(String screen, boolean same) {
        current = screen;
        boolean atHome = Navigation.HOME.equals(screen);
        Navigation.Item item = Navigation.find(screen);
        // A locked screen does not stay readable in the list of recent apps.
        getWindow().setFlags(item != null && item.sensitive && OwnerLock.on(core.prefs) ? WindowManager.LayoutParams.FLAG_SECURE : 0, WindowManager.LayoutParams.FLAG_SECURE);
        back.setVisibility(atHome ? View.INVISIBLE : View.VISIBLE);
        center.setVisibility(atHome ? View.VISIBLE : View.INVISIBLE);
        heading.setText(atHome ? "ELONEXT" : Navigation.SETUP.equals(screen) ? screen : item == null ? screen : item.title);
        heading.setLetterSpacing(atHome ? 0.3f : 0f);
        heading.setTextColor(atHome ? Ui.MUTED : Ui.TEXT);
        heading.setTextSize(atHome ? 12.5f : 17);
        int cat = Navigation.categoryOf(screen);
        if (cat >= 0) centerOpen = cat;
        View v = build(screen);
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        content.removeAllViews();
        content.addView(v);
        if (!same) {
            hideKeyboard();
            // 240 ms fade and a short rise; Android scales or skips it when animations are reduced.
            v.setAlpha(0f); v.setTranslationY(Ui.dp(this, 8));
            v.animate().alpha(1f).translationY(0).setDuration(tech.elonext.ai.design.Motion.NAV)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    private View build(String screen) {
        switch (screen) {
            case Navigation.HOME: return home();
            case Navigation.CENTER: { View[] root = new View[1]; new ControlCenter(this).fill(page(root), centerOpen); return root[0]; }
            case Navigation.SETUP: return new SetupFlow(this).view();
            case "Voz": return voice();
            case "Assistente do Android": return assistant();
            case "Personalidade": return personality();
            case "Ferramentas": return tools();
            case "Modelos": return models();
            case "Agentes": return agents();
            case "Execuções": return executions();
            case "Desempenho": return performance();
            case "Diagnóstico": return diagnostics();
            case "Pacotes": return packs();
            case "Biblioteca": return library();
            case "Pesquisa online": return online();
            case "Memórias": return memories();
            case "Aprendizado": return learning();
            case "Minha voz": return ownVoice();
            case OwnerFaceScreen.SCREEN: return OwnerFaceScreen.build(this, core);
            case HomeDevicesScreen.SCREEN: return HomeDevicesScreen.build(this, core);
            case SkillsScreen.SCREEN: return SkillsScreen.build(this, core);
            case "Imagens": return images();
            case "Lembretes": return reminders();
            case "Rotinas": return routines();
            case "Privacidade": return privacy();
            case PermissionCenter.SCREEN: return PermissionCenter.build(this, core);
            case "Proteção": return protection();
            case "Integrações": return integrations();
            case "Aparência": return appearance();
            case "Cópias": return backups();
            default: return chat();
        }
    }

    private void goBack() {
        String to = Navigation.backFrom(current);
        if (to == null) moveTaskToBack(true);   // the assistant goes on listening
        else show(to);
    }

    @Override public void onBackPressed() { goBack(); }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (f != null && im != null) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ Início

    private boolean voiceFailed;

    private View home() {
        if (home == null) home = new HomeScreen(this);
        home.mount(planet);
        voiceFailed = false;
        core.voice().setView(homeVoice);
        syncHome();
        return home.view;
    }

    /** Everything the home shows comes from the voice state machine; the planet and the button follow the same state. */
    private void syncHome() {
        if (home == null || !Navigation.HOME.equals(current)) return;
        tech.elonext.ai.design.AssistantState st = voiceFailed ? tech.elonext.ai.design.AssistantState.ERRO
            : tech.elonext.ai.design.AssistantState.of(core.voice().state().name(), core.voice().sessionOpen(), core.voice().stage());
        home.show(st);
        core.ioThread.execute(() -> {   // measured off the main thread
            String m = tech.elonext.ai.design.AssistantState.mode(core.ai.budget().effective, core.online());
            runOnUiThread(() -> { if (home != null) home.mode(m); });
        });
        if (planet != null && planet.state() != st.planet && planet.state() != tech.elonext.ai.design.PlanetMotion.State.BAIXANDO_MODELO) planet.state(st.planet);
    }

    private final VoiceStack.View homeVoice = new VoiceStack.View() {
        @Override public void onState(String st) {
            voiceFailed = false;
            runOnUiThread(MainActivity.this::syncHome);
        }
        @Override public void onLevel(double db, boolean speech) { if (planet != null) planet.mic(db, speech); }
        @Override public void onSpeakLevel(float rms) { if (planet != null) planet.speech(rms); }
        @Override public void onStage(String s) { runOnUiThread(MainActivity.this::syncHome); }
        @Override public void onPartialAnswer(String t) { if (planet != null) planet.event(); }
        @Override public void onError(String m) { voiceFailed = true; runOnUiThread(MainActivity.this::syncHome); toast(m); }
    };

    /** The single button of the home. */
    void homeAction(tech.elonext.ai.design.AssistantState.Action action) {
        switch (action) {
            case ACTIVATE: activate(); break;
            case INTERRUPT: core.voice().interrupt(); break;
            case END_SESSION: core.voice().endSession(); break;
            default: core.voice().pause();
        }
    }

    private Runnable afterMic;

    /** Continuous assistant: it goes on with the interface closed. Without the voice parts, the setup says what is missing. */
    void activate() {
        voiceFailed = false;
        withMic(() -> {
            if (!core.voice().recognitionInstalled()) show(Navigation.SETUP);
            else if (core.voice().pausedByOwner()) core.voice().resume();
            else VoiceService.start(this, false);
        });
    }

    boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    /** What is missing for own offline voice: detector, the best recognizer and the voice, each with what it depends on. */
    List<ModelSpec> voiceParts() {
        List<String> ids = new ArrayList<>();
        if (!core.voice().recognitionInstalled()) { ids.add(VoiceStack.VAD); ids.add(VoiceStack.ASR_ORDER.get(0)); }
        if (!core.voice().speechInstalled()) ids.add(VoiceStack.TTS_ORDER.get(0));
        return ids.isEmpty() ? Collections.emptyList() : ModelPacks.missing(ModelPacks.withDependencies(core.catalog, ids), this::isInstalled);
    }

    /** The set that fits this device now, minus what is installed (ModelPacks.recommended). */
    List<ModelSpec> recommendedParts() {
        DeviceSnapshot snap = core.device.snapshot();
        ResourceGovernor g = new ResourceGovernor();
        int smart = g.budget(snap, ResourceGovernor.Profile.SMART).maxModelRamMb, advanced = g.budget(snap, ResourceGovernor.Profile.ADVANCED).maxModelRamMb;
        String fit = ModelPacks.recommended(core.catalog, snap.totalRamMb, smart, advanced), best = fit == null ? "lite" : fit;
        return ModelPacks.missing(ModelPacks.resolve(core.catalog, best, snap.totalRamMb, ModelPacks.budgetFor(best, smart, advanced)).models, this::isInstalled);
    }

    void withMic(Runnable then) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { then.run(); return; }
        afterMic = then;
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_MIC);
    }

    /** Runs an action behind the owner's optional lock; without the lock it just runs. */
    private boolean confirming;
    /** Asked while the question is already on the screen: one answer is worth for all, a second prompt would cancel the first. */
    private final List<Runnable> granted = new ArrayList<>(), denied = new ArrayList<>();

    private void guarded(String why, Runnable then) { guarded(why, then, null); }

    /** Runs at once unless the owner turned the lock on ("Bloqueio da central"). Voice and daily use never pass here. */
    private void guarded(String why, Runnable then, Runnable refused) {
        if (!OwnerLock.on(core.prefs)) { then.run(); return; }
        granted.add(then);
        if (refused != null) denied.add(refused);
        if (confirming) return;
        confirming = true;
        OwnerLock.require(this, why, () -> answered(granted), msg -> { toast(msg); answered(denied); });
    }

    private void answered(List<Runnable> run) {
        List<Runnable> now = new ArrayList<>(run);
        confirming = false;
        granted.clear(); denied.clear();
        for (Runnable r : now) r.run();
    }

    void refresh() { runOnUiThread(() -> show(current)); }

    /** Scrollable page with padding. Returns the inner column. */
    private LinearLayout page(View[] outRoot) {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = Ui.column(this);
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 24));
        sv.addView(col);
        outRoot[0] = sv;
        return col;
    }

    /** Plugin switches refuse with a reason (requirements, dependents): show it instead of failing. */
    private void pluginAction(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException e) { toast(e.getMessage()); }
    }

    private TextView toastView;

    /** In-app toast: carbon panel above the navigation, 250 ms in and out, read aloud by TalkBack. */
    void toast(String s) {
        runOnUiThread(() -> {
            if (overlay == null || isFinishing()) return;
            if (toastView != null) overlay.removeView(toastView);
            TextView t = Ui.text(this, s, 14, Ui.TEXT, false);
            t.setBackground(Ui.round(this, Ui.SURFACE_2, 10, Ui.LINE));
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            t.setElevation(Ui.dp(this, 6));
            t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            lp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 80));
            overlay.addView(t, lp);
            toastView = t;
            t.setAlpha(0f); t.setTranslationY(Ui.dp(this, 12));
            t.animate().alpha(1f).translationY(0).setDuration(tech.elonext.ai.design.Motion.TOAST).start();
            t.postDelayed(() -> t.animate().alpha(0f).setDuration(tech.elonext.ai.design.Motion.TOAST)
                .withEndAction(() -> { overlay.removeView(t); if (toastView == t) toastView = null; }).start(), Math.max(3500, s.length() * 60L));
            t.setOnClickListener(v -> { overlay.removeView(t); if (toastView == t) toastView = null; });
        });
    }

    // ------------------------------------------------------------------ Conversa

    private View chat() {
        if (chatView != null) { if (!busy) loadConversation(0); return chatView; }   // turns by voice are in the store
        LinearLayout col = Ui.column(this);
        LinearLayout tools = Ui.row(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 2));
        chatTitle = Ui.text(this, "Conversa", 13, Ui.MUTED, true);
        chatTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chatTitle.setSingleLine(true);
        tools.addView(chatTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tools.addView(Ui.plainIcon(this, R.drawable.ic_history, "Conversas anteriores", v -> conversations()));
        View fresh = Ui.plainIcon(this, R.drawable.ic_add, "Nova conversa", v -> newConversation());
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMarginStart(Ui.dp(this, 8));
        tools.addView(fresh, flp);
        col.addView(tools);
        chatScroll = new ScrollView(this);
        chatList = Ui.column(this);
        chatList.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        chatScroll.addView(chatList);
        // A growing answer and a resized screen (keyboard, rotation) keep the end in view; reading further up is left alone.
        int near = Ui.dp(this, 48);
        chatList.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t > ob - ot && chatScroll.getScrollY() + chatScroll.getHeight() >= ob - ot - near) chatScroll.post(() -> chatScroll.scrollTo(0, chatList.getHeight()));
        });
        chatScroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t < ob - ot && chatScroll.getScrollY() + (ob - ot) >= chatList.getHeight() - near) chatScroll.post(() -> chatScroll.scrollTo(0, chatList.getHeight()));
        });
        col.addView(chatScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        if (core.engines.installed().isEmpty() && core.ai.conversations.latest() == 0)
            bubble(false, "Olá! Já respondo perguntas gerais, faço contas, guardo o que você pedir e executo comandos. Para uma conversa mais livre, instale um modelo em Central › Modelos.", null);

        chatStage = Ui.muted(this, "");
        chatStage.setPadding(Ui.dp(this, 8), 0, 0, Ui.dp(this, 4));
        chatCore = new CoreView(this);
        chatCore.setMinimumHeight(0);
        chatCore.effects(effects(false));
        LinearLayout stageRow = Ui.row(this);
        stageRow.setPadding(Ui.dp(this, 10), 0, 0, 0);
        stageRow.addView(chatCore, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        stageRow.addView(chatStage);
        stageRow.setVisibility(View.GONE);   // only while something is happening
        chatStage.addTextChangedListener(after(() -> stageRow.setVisibility(chatStage.length() == 0 ? View.GONE : View.VISIBLE)));
        col.addView(stageRow);
        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 10));
        chatInput = Ui.input(this, "Mensagem", true);
        chatInput.setMaxLines(5);
        bar.addView(chatInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View attach = Ui.iconButton(this, R.drawable.ic_attach, "Anexar imagem, vídeo ou documento", false, v -> attach());
        View mic = Ui.iconButton(this, R.drawable.ic_mic, "Falar", false, v -> listen());
        sendButton = Ui.button(this, "Enviar", true, v -> send());
        stopButton = Ui.danger(this, "Parar", v -> core.ai.cancel());
        // One action at a time: talk while the field is empty, send when there is text, stop while an answer is coming.
        chatButtons = () -> {
            boolean text = chatInput.getText().toString().trim().length() > 0;
            mic.setVisibility(busy || text ? View.GONE : View.VISIBLE);
            sendButton.setVisibility(!busy && text ? View.VISIBLE : View.GONE);
            stopButton.setVisibility(busy ? View.VISIBLE : View.GONE);
        };
        chatInput.addTextChangedListener(after(chatButtons));
        chatButtons.run();
        for (View b : new View[] {attach, mic, sendButton, stopButton}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 8));
            bar.addView(b, lp);
        }
        col.addView(bar);
        chatView = col;
        loadConversation(0);
        return col;
    }

    private TextView chatTitle;
    private Runnable chatButtons;

    private static android.text.TextWatcher after(Runnable r) {
        return new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { r.run(); }
        };
    }

    /**
     * Shows a stored conversation (0 = the open one, else the most recent). The chat is rebuilt from the database, so a
     * theme change, a planet toggle, a rotation or a restart no longer empties it (0.6.0, etapa 37).
     */
    private void loadConversation(long wanted) {
        core.ioThread.execute(() -> {
            tech.elonext.ai.core.Conversations cs = core.ai.conversations;
            long id;
            List<tech.elonext.ai.core.Conversations.Message> ms;
            String title = "Nova conversa";
            try {
                id = wanted != 0 ? wanted : cs.latest();
                if (id != 0 && id != cs.current()) core.ai.openConversation(id);   // the next turns continue it, with its context
                ms = id == 0 ? new ArrayList<>() : cs.messages(id, 80);
                for (tech.elonext.ai.core.Conversations.Summary sm : cs.list(200)) if (sm.id == id) title = sm.title;
            } catch (RuntimeException e) {
                toast("Histórico não carregado: " + e.getMessage());
                return;
            }
            final String t = title;
            runOnUiThread(() -> {
                if (chatList == null || isFinishing()) return;
                chatList.removeAllViews();
                chatTitle.setText(t);
                for (tech.elonext.ai.core.Conversations.Message m : ms) {
                    TextView[] meta = m.user() ? null : new TextView[1];
                    bubble(m.user(), m.text, meta);
                    if (meta != null) {
                        boolean cited = m.sources != null && !m.sources.isEmpty();
                        meta[0].setText(cited ? "Fontes: " + m.sources : "");
                        meta[0].setVisibility(cited ? View.VISIBLE : View.GONE);
                    }
                }
            });
        });
    }

    private void newConversation() {
        if (busy) { toast("Espere a resposta terminar ou toque em Parar."); return; }
        core.ioThread.execute(() -> {
            core.ai.newConversation();
            loadConversation(core.ai.conversations.current());
        });
    }

    /** Conversation list: search, open, rename, export and delete (one at a time, after a confirmation). */
    private void conversations() {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        EditText q = Ui.input(this, "Buscar nas conversas", false);
        box.addView(q);
        LinearLayout list = Ui.column(this);
        ScrollView sc = new ScrollView(this);
        sc.addView(list);
        box.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 360)));
        android.app.AlertDialog d = Ui.dialog(this).setTitle("Conversas").setView(box).setNegativeButton("Fechar", null).create();
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> core.ioThread.execute(() -> {
            String term = q.getText().toString().trim();
            List<tech.elonext.ai.core.Conversations.Summary> found;
            try { found = term.isEmpty() ? core.ai.conversations.list(200) : core.ai.conversations.search(term, 200); }
            catch (RuntimeException e) { toast("Busca falhou: " + e.getMessage()); return; }
            long open = core.ai.conversations.current();
            runOnUiThread(() -> {
                list.removeAllViews();
                if (found.isEmpty()) list.addView(Ui.muted(this, term.isEmpty() ? "Nenhuma conversa salva ainda." : "Nada encontrado para \"" + term + "\"."));
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT);
                for (tech.elonext.ai.core.Conversations.Summary sm : found) {
                    String sub = f.format(new java.util.Date(sm.updated)) + " · " + sm.messages + " mensagens" + (sm.kept ? " · guardada" : "") + (sm.id == open ? " · aberta" : "");
                    View row = Ui.listRow(this, R.drawable.ic_chat, sm.title, sub, v -> { d.dismiss(); if (busy) toast("Espere a resposta terminar."); else loadConversation(sm.id); });
                    row.setOnLongClickListener(v -> { conversationActions(sm, fill[0]); return true; });
                    list.addView(row);
                }
            });
        });
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { q.removeCallbacks(fill[0]); q.postDelayed(fill[0], 250); }
        });
        list.addView(Ui.muted(this, "Toque para abrir · toque longo para renomear, exportar ou apagar."));
        d.show();
        fill[0].run();
    }

    private void conversationActions(tech.elonext.ai.core.Conversations.Summary sm, Runnable refresh) {
        Ui.dialog(this).setTitle(sm.title).setItems(new String[] {"Renomear e guardar", "Exportar (Markdown)", "Apagar esta conversa"}, (d, which) -> {
            if (which == 0) {
                EditText name = Ui.input(this, "Nome", false);
                name.setText(sm.title);
                Ui.dialog(this).setTitle("Renomear").setView(name).setPositiveButton("Salvar", (d2, w) -> core.ioThread.execute(() -> {
                    try { core.ai.conversations.rename(sm.id, name.getText().toString()); toast("Renomeada. Conversas com nome não expiram em 30 dias."); }
                    catch (RuntimeException e) { toast(e.getMessage()); }
                    refresh.run();
                    if (sm.id == core.ai.conversations.current()) loadConversation(sm.id);
                })).setNegativeButton("Cancelar", null).show();
            } else if (which == 1) {
                core.ioThread.execute(() -> {
                    try {
                        String md = core.ai.conversations.export(sm.id);
                        runOnUiThread(() -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/markdown")
                            .putExtra(Intent.EXTRA_SUBJECT, sm.title).putExtra(Intent.EXTRA_TEXT, md), "Exportar conversa")));
                    } catch (RuntimeException e) { toast("Exportação falhou: " + e.getMessage()); }
                });
            } else {
                Ui.confirm(this, "Apagar conversa", "Apaga \"" + sm.title + "\" e suas " + sm.messages + " mensagens. As memórias aprendidas continuam. Não dá para desfazer.", "Apagar", () ->
                    core.ioThread.execute(() -> {
                        boolean wasOpen = sm.id == core.ai.conversations.current();
                        int n = core.ai.conversations.delete(sm.id);
                        toast(n + " mensagens apagadas.");
                        refresh.run();
                        if (wasOpen) { core.ai.newConversation(); loadConversation(core.ai.conversations.current()); }
                    }));
            }
        }).show();
    }

    /** Attach from the chat: images and videos go to the visual assistant, documents to the library; the answer comes back here. */
    private void attach() {
        if (busy) { toast("Espere a resposta terminar."); return; }
        attachFromChat = true;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"image/*", "video/*", "application/pdf", "text/*",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.oasis.opendocument.text", "application/epub+zip", "application/rtf", "text/csv"}), REQ_ATTACH);
    }

    /** A result of an attachment picked in the chat goes to the chat; elsewhere, to a dialog as before. */
    private void deliver(String title, String text) {
        runOnUiThread(() -> {
            if (attachFromChat && chatList != null) {
                attachFromChat = false;
                bubble(false, title + "\n\n" + text, null);
            } else Ui.info(this, title, text);
        });
    }

    private TextView bubble(boolean user, String text, TextView[] metaOut) {
        LinearLayout wrap = Ui.column(this);
        wrap.setGravity(user ? Gravity.END : Gravity.START);
        TextView t = Ui.body(this, text);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        t.setBackground(Ui.round(this, user ? tech.elonext.ai.design.Palette.mix(Ui.SURFACE, Ui.ACCENT, Ui.theme.dark ? 0.22f : 0.12f) : Ui.SURFACE, 14, user ? 0 : Ui.LINE));
        t.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82));
        wrap.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        t.setTextIsSelectable(false);
        t.setOnLongClickListener(v -> { messageActions(t); return true; });
        longPressLabel(t);
        if (metaOut != null) {
            TextView meta = Ui.muted(this, "");
            meta.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), 0, 0);
            wrap.addView(meta);
            metaOut[0] = meta;
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 8);
        chatList.addView(wrap, lp);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        return t;
    }

    /** TalkBack names the long-press action of a message. */
    private static void longPressLabel(TextView t) {
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, host.getTag() == null ? "copiar ou compartilhar" : "copiar, compartilhar ou avaliar"));
            }
        });
    }

    /** Long press on a message: copy, share and, on an answer to the owner (tagged with its response id, T49), rate it. */
    /** A file made for the owner opens or is shared from the line under the answer. */
    private void fileOf(TextView line, Response r) {
        if (r.action == null || !"document".equals(r.action.get("type")) || r.action.get("reference") == null) return;
        String ref = String.valueOf(r.action.get("reference")), mime = String.valueOf(r.action.get("mime"));
        Intent open = DocumentFolder.open(ref, mime), share = DocumentFolder.share(ref, mime);
        if (open == null) return;
        line.setText("Abrir ou compartilhar o arquivo"); line.setTextColor(Ui.ACCENT); line.setMinHeight(Ui.dp(this, 48)); line.setGravity(Gravity.CENTER_VERTICAL);
        line.setVisibility(View.VISIBLE);
        line.setOnClickListener(v -> Ui.dialog(this).setTitle(String.valueOf(r.action.get("name"))).setItems(new String[] {"Abrir", "Compartilhar"}, (d, i) -> startActivity(i == 0 ? open : share)).show());
    }

    private void messageActions(TextView t) {
        String text = t.getText().toString(), responseId = (String) t.getTag(), info = details.get(t);
        if (text.isEmpty() || "…".equals(text)) return;
        List<String> items = new ArrayList<>(java.util.Arrays.asList("Copiar", "Compartilhar"));
        if (responseId != null) { items.add("Foi útil"); items.add("Não foi útil"); }
        if (info != null) items.add("Detalhes");
        Ui.dialog(this).setItems(items.toArray(new String[0]), (d, which) -> {
            if ("Detalhes".equals(items.get(which))) { Ui.info(this, "Detalhes da resposta", info); return; }
            if (which >= 2) {
                boolean useful = which == 2;
                core.aiThread.execute(() -> toast(!core.ai.rate(responseId, useful) ? "Essa resposta já é antiga demais para avaliar."
                    : useful ? "Marcada como útil. O retorno fica só no aparelho." : "Marcada como não útil. Ela entra em Aprendizado como dúvida para revisar; nada é aprendido sozinho."));
            } else if (which == 0) {
                android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cb.setPrimaryClip(android.content.ClipData.newPlainText("ELONEXT", text));
                if (Build.VERSION.SDK_INT < 33) toast("Copiado.");   // Android 13+ shows its own confirmation
            } else startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartilhar"));
        }).show();
    }

    private void send() {
        String text = chatInput.getText().toString().trim();
        if (text.isEmpty() || busy) return;
        chatInput.setText("");
        ask(text);
    }

    /** The same as writing in the field and touching Enviar. */
    void typed(String text) { chatInput.setText(text); quiet = true; send(); quiet = false; }

    /** A request from a test on a phone in use: the answer is written and never spoken. */
    private boolean quiet;

    private void ask(String text) {
        busy = true;
        final boolean silent = quiet;
        chatButtons.run();
        bubble(true, text, null);
        TextView[] meta = new TextView[1];
        TextView answer = bubble(false, "…", meta);
        StringBuilder streamed = new StringBuilder();
        chatCore.effects(effects(true));   // a generation is running: lighter visuals
        coreTo(CoreView.State.THINKING);
        if (planet != null) planet.generating(true);
        core.aiThread.execute(() -> {
            Response r = core.ai.handle(Request.text(text), new Intelligence.Sink() {
                @Override public void stage(String s) { runOnUiThread(() -> {
                    chatStage.setText(s + "…"); chatCore.event();
                    if (planet != null) { tech.elonext.ai.design.PlanetMotion.State st = tech.elonext.ai.design.PlanetMotion.State.ofStage(s); if (st != null) planet.state(st); planet.event(); }
                }); }
                // Real fraction of a plan's finished steps (Executando tarefa); queued after the stage that set the state.
                @Override public void progress(float p) { runOnUiThread(() -> { if (planet != null) { planet.progress(p); planet.event(); } }); }
                @Override public void piece(String t) {
                    boolean first;
                    synchronized (streamed) { first = streamed.length() == 0; streamed.append(t); }
                    if (first && planet != null) runOnUiThread(() -> planet.state(tech.elonext.ai.design.PlanetMotion.State.GERANDO));
                    runOnUiThread(() -> { synchronized (streamed) { answer.setText(streamed.toString()); } chatCore.event(); if (planet != null) planet.event(); chatScroll.fullScroll(View.FOCUS_DOWN); });
                }
            });
            Reminders.schedule(this);
            runOnUiThread(() -> {
                answer.setText(r.text);
                if (r.route != Response.Route.ERROR) answer.setTag(r.requestId);   // long press can rate it (T49)
                details.put(answer, details(r));
                meta[0].setText(sources(r));
                meta[0].setVisibility(r.sources.isEmpty() ? View.GONE : View.VISIBLE);
                fileOf(meta[0], r);
                chatStage.setText("");
                chatCore.effects(effects(false));
                if (planet != null) planet.generating(false);
                if (r.route == Response.Route.ERROR) {
                    coreTo(CoreView.State.ERROR);
                    chatStage.setText("Não consegui responder. Tente de novo.");
                } else {
                    chatCore.set(CoreView.State.IDLE);
                    // A question that waits for "confirmo" keeps the planet waiting; everything else is done.
                    boolean waits = r.route == Response.Route.CLARIFY && r.text.toLowerCase(Locale.ROOT).contains("confirm");
                    if (planet != null) planet.state(waits ? tech.elonext.ai.design.PlanetMotion.State.AGUARDANDO_CONFIRMACAO : tech.elonext.ai.design.PlanetMotion.State.CONCLUIDO);
                }
                busy = false;
                core.warm(false);
                chatButtons.run();
                if (!silent && core.prefs.getBoolean("speak", false)) speakText(r.text);
            });
        });
    }

    /** Technical data of an answer, shown only when asked for (long press, "Detalhes"). */
    private final Map<TextView, String> details = new java.util.WeakHashMap<>();

    private static String sources(Response r) { return r.sources.isEmpty() ? "" : (r.sources.size() == 1 ? "Fonte: " : "Fontes: ") + String.join("; ", r.sources); }

    private static String details(Response r) {
        StringBuilder m = new StringBuilder("Respondido por: ").append(routeName(r.route));
        if (r.model != null) m.append("\nModelo: ").append(r.model);
        m.append("\nTempo: ").append(r.latencyMs).append(" ms");
        if (r.understood != null) m.append("\nEntendi como: ").append(r.understood);
        if (!r.sources.isEmpty()) m.append("\n").append(sources(r));
        if (r.engineStats != null) m.append("\n").append(r.engineStats);
        return m.toString();
    }

    private static String routeName(Response.Route r) {
        switch (r) {
            case RULE: return "regra";
            case TOOL: return "ferramenta";
            case MEMORY: return "memória";
            case KNOWLEDGE: return "biblioteca";
            case PLAN: return "plano";
            case GENERATIVE: return "modelo local";
            case DELEGATE: return "ação delegada";
            case CLARIFY: return "esclarecimento";
            case REFUSE: return "recusado";
            default: return "erro";
        }
    }

    // Voice input: the system speech recognizer, asked to prefer on-device recognition.
    /** Etapa 51: one take, a clear reason when it fails, success only with a saved profile. */
    private void enrollVoice() {
        core.ioThread.execute(() -> {
            try {
                core.voice().enrollSpeaker(new VoiceStack.EnrollStep() {
                    @Override public void onStep(String i) { runOnUiThread(() -> { if (voiceState != null) voiceState.setText(i); }); }
                    @Override public void onDone(SpeakerGate.Enrollment e, VoiceEnrollment.Quality q) { runOnUiThread(() -> {
                        Ui.info(MainActivity.this, "Voz cadastrada", String.format(Locale.ROOT,
                            "Pronto: seu perfil de voz foi salvo neste aparelho (%d trechos de uma gravação, menor concordância %.2f).\n\nGravação: %s.\n\nO reconhecimento de voz não é senha: ações sensíveis continuam pedindo confirmação.",
                            e.gate.enrollmentSamples(), e.minSelfScore, q));
                        refresh();
                    }); }
                    @Override public void onProblem(String problem, VoiceEnrollment.Quality q) { runOnUiThread(() ->
                        Ui.info(MainActivity.this, "Gravar de novo", problem + (q == null ? "" : "\n\nMedido: " + q + "."))); }
                });
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            catch (RuntimeException e) { runOnUiThread(() -> Ui.info(MainActivity.this, "Cadastro de voz", "O cadastro não foi concluído: " + e.getMessage())); }
        });
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (core.voice().recognitionInstalled()) { ownPushToTalk(); return; }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("Este aparelho não oferece reconhecimento de voz do sistema."); return; }
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { chatStage.setText("ouvindo…"); }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float v) { }
            @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { chatStage.setText("reconhecendo…"); }
            @Override public void onError(int e) { chatStage.setText(""); if (e != SpeechRecognizer.ERROR_NO_MATCH) toast("Reconhecimento de voz falhou (código " + e + ")."); }
            @Override public void onPartialResults(Bundle b) {
                List<String> p = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (p != null && !p.isEmpty()) chatInput.setText(p.get(0));
            }
            @Override public void onEvent(int t, Bundle b) { }
            @Override public void onResults(Bundle b) {
                chatStage.setText("");
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty() && !busy) { chatInput.setText(""); ask(r.get(0)); }
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        recognizer.startListening(i);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_MIC) {
            Runnable then = afterMic;
            afterMic = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) { if (then != null) then.run(); else if (Navigation.CHAT.equals(current)) listen(); }
            else toast("Sem o microfone eu não consigo ouvir. Você pode escrever na conversa ou liberar nas permissões do aplicativo.");
        }
        // 0.7.0: granting the microphone from "Cadastrar minha voz" goes on with the enrollment (it used to start listening).
        if (code == REQ_ENROLL && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) enrollVoice();
        if (code == REQ_NOTIF) refresh();
        if (code == REQ_LOCATION) {
            if (PlaceWatcher.granted(this)) core.ioThread.execute(() -> {
                int n = core.ai.placePermissionGranted();
                RoutineRunner.schedule(this, core);
                toast("Localização liberada." + (n > 0 ? " " + n + (n == 1 ? " rotina por lugar ativada." : " rotinas por lugar ativadas.") : " Repita a frase para salvar o lugar."));
            });
            else {
                boolean approx = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                core.ai.audit.record("routine", "app", "localização recusada" + (approx ? " (só aproximada)" : "") + ": rotinas por lugar pausadas");
                toast(approx ? "Só a localização aproximada foi liberada: ela erra por quilômetros e um lugar tem 150 m. As rotinas por lugar ficam pausadas até você liberar a precisa."
                    : "Sem a localização, as rotinas por lugar ficam pausadas: não sei quando você chega ou sai. O resto do ELONEXT continua igual.");
            }
            refresh();
        }
    }

    /** Android's location dialog (coarse and fine together, as Android 12+ requires); never background location. */
    private void askLocation() {
        if (PlaceWatcher.granted(this)) return;
        requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
    }

    /** The own neural voice when installed, a Portuguese voice of the phone otherwise (VoiceStack chooses). */
    private void speakText(String text) { core.ioThread.execute(() -> core.voice().speak(text)); }

    /** One turn with the own offline recognizer; the answer is shown in the chat and spoken with the own voice. */
    private void ownPushToTalk() {
        if (busy) return;
        TextView[] answer = new TextView[1];
        TextView[] meta = new TextView[1];
        core.voice().setView(new VoiceStack.View() {
            @Override public void onState(String st) { runOnUiThread(() -> { chatStage.setText(st + "…"); if (chatCore != null) chatCore.set(coreState(st)); if (planet != null) planet.state(voicePlanet(st)); }); }
            @Override public void onLevel(double db, boolean speech) { if (planet != null) planet.mic(db, speech); }
            @Override public void onSpeakLevel(float rms) { if (planet != null) planet.speech(rms); }
            @Override public void onUser(String t) { runOnUiThread(() -> { bubble(true, t, null); answer[0] = bubble(false, "…", meta); }); }
            @Override public void onPartialAnswer(String t) { runOnUiThread(() -> { if (answer[0] != null) answer[0].setText(t); chatScroll.fullScroll(View.FOCUS_DOWN); }); }
            @Override public void onAnswer(Response r) { runOnUiThread(() -> {
                if (answer[0] != null) { answer[0].setText(r.text); if (r.route != Response.Route.ERROR) answer[0].setTag(r.requestId); }
                if (meta[0] != null) { details.put(answer[0], details(r)); meta[0].setText(sources(r)); meta[0].setVisibility(r.sources.isEmpty() ? View.GONE : View.VISIBLE); fileOf(meta[0], r); }
                chatStage.setText("");
            }); }
            @Override public void onError(String m) { runOnUiThread(() -> coreTo(CoreView.State.ERROR)); toast(m); }
        });
        core.ioThread.execute(() -> {
            try { core.voice().start(false); }
            catch (RuntimeException e) { toast("Voz própria indisponível: " + e.getMessage()); }
        });
    }

    // ------------------------------------------------------------------ Voz

    private TextView voiceState;
    private WaveView voiceWave;

    private View voice() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        VoiceStack vs = core.voice();
        voiceState = Ui.label(this, vs.listening() ? "escutando" : "microfone desligado");
        voiceCore = new CoreView(this);
        voiceCore.effects(effects(false));
        voiceCore.set(vs.listening() ? CoreView.State.LISTENING : CoreView.State.IDLE);
        voiceWave = new WaveView(this);
        Ui.add(col, Ui.card(this, voiceState, voiceWave));
        vs.setView(new VoiceStack.View() {
            @Override public void onState(String st) { runOnUiThread(() -> { if (voiceState != null) voiceState.setText(st); if (voiceCore != null) voiceCore.set(coreState(st)); if (planet != null) planet.state(voicePlanet(st)); }); }
            @Override public void onSpeakLevel(float rms) { if (planet != null) planet.speech(rms); }
            @Override public void onLevel(double db, boolean speech) {
                if (planet != null) planet.mic(db, speech);
                long now = System.currentTimeMillis();
                if (now - lastLevelUi < 120) return;
                lastLevelUi = now;
                runOnUiThread(() -> { if (voiceCore != null) voiceCore.level(db, speech); if (voiceWave != null) voiceWave.level(db, speech); });
            }
            @Override public void onUser(String t) { runOnUiThread(() -> { if (voiceState != null) voiceState.setText("você: " + t); }); }
            @Override public void onHearing(String stable, String tentative) {
                runOnUiThread(() -> { if (voiceState != null) voiceState.setText("ouvindo: " + stable + (tentative.isEmpty() ? "" : (stable.isEmpty() ? "" : " ") + tentative + "…")); });
            }
            @Override public void onPartialAnswer(String t) { runOnUiThread(() -> { if (voiceCore != null) voiceCore.event(); }); }
            @Override public void onAnswer(Response r) { runOnUiThread(() -> { if (voiceState != null) voiceState.setText("resposta: " + Text.clip(r.text, 160)); }); }
            @Override public void onError(String m) { runOnUiThread(() -> { if (voiceCore != null) voiceCore.set(CoreView.State.ERROR); if (planet != null) planet.state(tech.elonext.ai.design.PlanetMotion.State.ERRO); }); toast(m); }
        });
        List<ModelSpec> parts = voiceParts();
        if (!parts.isEmpty()) Ui.add(col, Ui.card(this, Ui.body(this, "Faltam partes para ouvir e falar sem internet."),
            Ui.actions(this, Ui.button(this, "Baixar a voz (" + Ui.size(ModelPacks.bytes(parts)) + ")", true, v -> installAll(parts, "Voz")))));
        boolean running = vs.handsFree(), paused = vs.pausedByOwner();
        Ui.add(col, Ui.actions(this,
            paused ? Ui.button(this, "Continuar", true, v -> { core.voice().resume(); content.postDelayed(this::refresh, 400); })
                : running ? Ui.button(this, "Pausar", true, v -> { core.voice().pause(); content.postDelayed(this::refresh, 400); }) : null,
            Ui.button(this, running ? "Desligar assistente" : "Ativar assistente", !running, v -> {
                if (core.voice().handsFree()) { startService(new Intent(this, VoiceService.class).setAction(VoiceService.STOP)); content.postDelayed(this::refresh, 400); return; }
                withMic(() -> {
                    if (!core.voice().recognitionInstalled()) { toast("Baixe a voz primeiro."); return; }
                    VoiceService.start(this, false);
                    voiceState.setText("iniciando…");
                });
            })));
        Ui.add(col, Ui.fold(this, "Microfone", this::microphone));
        col.addView(Ui.label(this, "Respostas faladas"));
        Switch aloud = Ui.target(new Switch(this));
        aloud.setText("Falar as respostas quando eu usar a voz"); aloud.setTextColor(Ui.TEXT);
        aloud.setChecked(core.prefs.getBoolean("voice_speak", true));
        aloud.setOnCheckedChangeListener((b, on) -> core.prefs.edit().putBoolean("voice_speak", on).apply());
        Ui.add(col, aloud);
        Switch speak = Ui.target(new Switch(this));
        speak.setText("Falar também na conversa escrita"); speak.setTextColor(Ui.TEXT);
        speak.setChecked(core.prefs.getBoolean("speak", false));
        speak.setOnCheckedChangeListener((b, on) -> core.prefs.edit().putBoolean("speak", on).apply());
        Ui.add(col, speak);
        Ui.add(col, Ui.fold(this, "Palavra de ativação e tipo de voz", this::voiceSettings));
        Ui.add(col, Ui.fold(this, "Pronúncia", this::pronunciation));
        Ui.add(col, Ui.fold(this, "O que ouvi por último", this::voiceTurns));
        return root[0];
    }

    private void microphone(LinearLayout col) {
        VoiceStack vs = core.voice();
        Ui.add(col, Ui.actions(this, Ui.button(this, "Calibrar microfone", false, v -> {
                if (!hasMic()) { withMic(() -> toast("Microfone liberado. Toque em Calibrar de novo.")); return; }
                core.ioThread.execute(() -> {
                    try {
                        core.voice().calibrate(new VoiceStack.CalibrationStep() {
                            @Override public void onStep(String i) { runOnUiThread(() -> voiceState.setText(i)); }
                            @Override public void onDone(Calibration c) { runOnUiThread(() -> Ui.info(MainActivity.this, "Calibração",
                                String.format(Locale.ROOT, "Ruído %.0f dBFS · voz %.0f dBFS · separação %.0f dB\nGanho inicial %.0f dB · limiar do detector %.2f%s",
                                    c.noiseDb, c.speechDb, c.snrDb, c.initialGainDb, c.startThreshold, c.warnings.isEmpty() ? "" : "\n\n" + String.join("\n", c.warnings)))); }
                        });
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    catch (RuntimeException e) { toast("Calibração falhou: " + e.getMessage()); }
                });
            })));
        Calibration cal = vs.calibration();
        col.addView(Ui.muted(this, cal == null ? "Sem calibração: o ganho começa em 0 dB e se ajusta à sua voz." :
            String.format(Locale.ROOT, "Calibração: ruído %.0f dBFS, voz %.0f dBFS, ganho inicial %.0f dB.", cal.noiseDb, cal.speechDb, cal.initialGainDb)));

        CheckBox partials = Ui.target(new CheckBox(this));
        partials.setText("Mostrar o que estou ouvindo enquanto você fala (gasta mais bateria)");
        partials.setTextColor(Ui.TEXT);
        partials.setChecked(vs.partialsOn());
        partials.setOnCheckedChangeListener((b, on) -> core.voice().setPartials(on));
        Ui.add(col, partials);
    }

    private void voiceSettings(LinearLayout col) {
        VoiceStack vs = core.voice();
        EditText wake = Ui.input(this, "Palavras de ativação, separadas por vírgula", false); wake.setText(vs.wakeNames());
        Ui.add(col, wake);
        CheckBox aec = Ui.target(new CheckBox(this)); aec.setText("Permitir interromper a fala (usa o cancelamento de eco do aparelho)"); aec.setTextColor(Ui.TEXT);
        aec.setChecked(vs.echoCancel());
        if (!android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
            aec.setEnabled(false); aec.setText("Interromper falando não funciona neste celular: ele não oferece cancelamento de eco. Toque em Parar.");
        }
        Ui.add(col, aec);
        CheckBox ack = Ui.target(new CheckBox(this)); ack.setText("Confirmação curta quando a resposta demora (\"um instante\"), com moderação"); ack.setTextColor(Ui.TEXT);
        ack.setChecked(core.prefs.getBoolean("voice_backchannel", true));
        Ui.add(col, ack);
        final String fast = VoiceStack.TTS_ORDER.get(0), natural = "kokoro-82m-int8-v1.0";
        RadioGroup speaker = choice(new String[] {"Cadu (masculina), começa a falar mais rápido", "Dora (feminina), mais natural e mais lenta", "Alex (masculina), mais natural e mais lenta", "Santa (masculina), mais natural e mais lenta"},
            natural.equals(core.prefs.getString("voice_tts", null)) ? 1 + Math.max(0, core.prefs.getInt("voice_speaker", 42) - 42) : 0);
        col.addView(Ui.muted(this, "Voz (cada uma quando instalada)")); Ui.add(col, speaker);
        RadioGroup speed = choice(new String[] {"Lenta", "Normal", "Rápida"}, core.prefs.getFloat("voice_speed", 1f) < 0.95f ? 0 : core.prefs.getFloat("voice_speed", 1f) > 1.05f ? 2 : 1);
        col.addView(Ui.muted(this, "Velocidade")); Ui.add(col, speed);
        Ui.add(col, Ui.actions(this, Ui.button(this, "Salvar ajustes da voz", true, v -> {
            String w = wake.getText().toString().trim();
            (w.isEmpty() ? core.prefs.edit().remove("voice_wake") : core.prefs.edit().putString("voice_wake", w)).putBoolean("voice_aec", aec.isChecked()).putBoolean("voice_backchannel", ack.isChecked())
                .putString("voice_tts", checkedIndex(speaker) == 0 ? fast : natural).putInt("voice_speaker", checkedIndex(speaker) == 0 ? core.prefs.getInt("voice_speaker", 42) : 41 + checkedIndex(speaker)).putFloat("voice_speed", new float[] {0.85f, 1f, 1.2f}[checkedIndex(speed)]).apply();
            toast("Ajustes salvos; valem na próxima escuta.");
        })));

    }

    private void pronunciation(LinearLayout col) {
        VoiceStack vs = core.voice();
        EditText word = Ui.input(this, "Palavra escrita (ex.: Thor)", false), spoken = Ui.input(this, "Como falar (ex.: Tór); vazio apaga", false);
        Ui.add(col, word); Ui.add(col, spoken);
        Ui.add(col, Ui.actions(this,
            Ui.button(this, "Ensinar", true, v -> {
                try { core.voice().teachPronunciation(word.getText().toString(), spoken.getText().toString()); refresh(); }
                catch (IllegalArgumentException e) { toast(e.getMessage()); }
            }),
            Ui.button(this, "Ouvir", false, v -> { String t = word.getText().toString().trim(); if (!t.isEmpty()) speakText(t); })));
        Map<String, String> pron = vs.pronunciation.ownerEntries();
        if (!pron.isEmpty()) col.addView(Ui.muted(this, "Ensinadas: " + pron));
    }

    private void voiceTurns(LinearLayout col) {
        VoiceStack vs = core.voice();
        StringBuilder d = new StringBuilder("Falhas por etapa: ").append(failures(vs.diagnostics.summary())).append('\n');
        List<VoiceDiagnostics.Turn> turns = vs.diagnostics.recent();
        for (int i = turns.size() - 1; i >= Math.max(0, turns.size() - 8); i--) {
            VoiceDiagnostics.Turn t = turns.get(i);
            d.append(String.format(Locale.ROOT, "\n• %s — voz %.0f dBFS, ruído %.0f, ganho %.0f dB, %d ms, reconhecido em %d ms: \"%s\"%s",
                t.failedAt == VoiceDiagnostics.Stage.OK ? "ok" : stage(t.failedAt.name()), t.speechDb, t.noiseDb, t.gainDb, t.speechMs, t.recognizeMs,
                Text.clip(t.text, 80), t.reason.isEmpty() ? "" : " (" + t.reason + ")"));
            if (!t.understood.isEmpty()) d.append("\n   entendido como: \"").append(Text.clip(t.understood, 100)).append('"');
            if (!Double.isNaN(t.speakerScore)) d.append(String.format(Locale.ROOT, "\n   semelhança com a sua voz: %.2f", t.speakerScore));
            if (t.heldMs > 0) d.append("\n   esperou mais ").append(t.heldMs).append(" ms: a frase parecia inacabada");
            if (t.backchannel) d.append("\n   disse uma confirmação curta enquanto a resposta era preparada");
        }
        Ui.add(col, Ui.card(this, Ui.body(this, d.toString())));

    }

    private View ownVoice() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        VoiceStack vs = core.voice();
        voiceState = Ui.muted(this, "");
        col.addView(voiceState);
        if (!vs.speakerInstalled()) {
            Ui.add(col, Ui.card(this, Ui.body(this, "Para o ELONEXT reconhecer a sua voz e ignorar as outras, instale o reconhecimento de voz pessoal em Central › Modelos.")));
        } else {
            SpeakerGate gate = vs.speakerGate();
            Ui.add(col, Ui.card(this, Ui.body(this, (gate == null ? "Voz não cadastrada. O cadastro é uma gravação só: fique em silêncio um instante e fale naturalmente por cerca de 10 segundos." : "Voz cadastrada (" + gate.enrollmentSamples() + " trechos" + (gate.adaptedSamples() > 0 ? ", " + gate.adaptedSamples() + " melhorias autorizadas" : "") + "). O perfil fica protegido no Keystore do aparelho.")
                + "\nCom o filtro ligado, na escuta contínua uma fala de outra pessoa é descartada antes de ser transcrita. Falas com menos de 1,5 s de voz não são julgadas, e o botão de falar nunca é filtrado."
                + "\nIsto não é senha: ações sensíveis continuam pedindo confirmação na tela.")));
            CheckBox filter = Ui.target(new CheckBox(this)); filter.setText("Ignorar outras vozes na escuta contínua"); filter.setTextColor(Ui.TEXT);
            filter.setChecked(vs.speakerFilterOn() && gate != null);
            filter.setEnabled(gate != null);
            filter.setOnCheckedChangeListener((b, on) -> core.voice().setSpeakerFilter(on));
            Ui.add(col, filter);
            CheckBox adapt = Ui.target(new CheckBox(this)); adapt.setText("Melhorar meu perfil com as falas do botão (só quando a voz já é claramente a minha)"); adapt.setTextColor(Ui.TEXT);
            adapt.setChecked(vs.speakerAdaptOn()); adapt.setEnabled(gate != null);
            adapt.setOnCheckedChangeListener((b, on) -> core.voice().setSpeakerAdapt(on));
            Ui.add(col, adapt);
            List<View> buttons = new ArrayList<>();
            buttons.add(Ui.button(this, gate == null ? "Cadastrar minha voz" : "Cadastrar de novo", gate == null, v -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_ENROLL); return; }
                enrollVoice();
            }));
            if (gate != null) buttons.add(Ui.button(this, "Apagar cadastro", false, v -> { core.voice().clearSpeaker(); toast("Cadastro de voz apagado."); refresh(); }));
            Ui.add(col, Ui.actions(this, buttons.toArray(new View[0])));
        }

        return root[0];
    }

    private long lastLevelUi;

    private static int checkedIndex(RadioGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) if (((RadioButton) g.getChildAt(i)).isChecked()) return i;
        return 0;
    }

    // ------------------------------------------------------------------ Memórias

    private View memories() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        Ui.add(col, Ui.listRow(this, 0, "Exportar ou importar", null, v -> show("Cópias")));
        EditText q = Ui.input(this, "Buscar nas memórias", false);
        LinearLayout results = Ui.column(this);
        Ui.add(col, q);
        Ui.add(col, Ui.button(this, "Buscar", true, v -> {
            String s = q.getText().toString().trim();
            results.removeAllViews();
            if (s.isEmpty()) return;
            core.aiThread.execute(() -> {
                List<MemoryStore.Hit> hits = core.ai.memory.search(s, 10, 0.4);
                runOnUiThread(() -> {
                    if (hits.isEmpty()) results.addView(Ui.muted(this, "Nenhuma memória relevante (a busca prefere não responder a responder errado)."));
                    for (MemoryStore.Hit h : hits) Ui.add(results, memoryCard(h.memory, "via " + h.via));
                });
            });
        }));
        Ui.add(col, results);
        // Category filter (homologação 2026-12-21): identity, preferences, facts, episodes, procedures, knowledge.
        java.util.Map<tech.elonext.ai.memory.MemoryTaxonomy.Category, Integer> counts = core.ai.memory.categoryCounts();
        List<View> chips = new ArrayList<>();
        if (core.ai.memory.size() == 0) { col.addView(Ui.muted(this, "Nada guardado ainda. Diga \"lembre que\" e o que quer guardar.")); return root[0]; }
        chips.add(Ui.button(this, "Todas (" + core.ai.memory.size() + ")", memoryFilter == null, v -> { memoryFilter = null; refresh(); }));
        for (tech.elonext.ai.memory.MemoryTaxonomy.Category c : tech.elonext.ai.memory.MemoryTaxonomy.Category.values()) {
            Integer n = counts.get(c);
            if (n == null) continue;
            chips.add(Ui.button(this, c.label + " (" + n + ")", c == memoryFilter, v -> { memoryFilter = c; refresh(); }));
        }
        for (int i = 0; i < chips.size(); i += 3) Ui.add(col, Ui.actions(this, chips.subList(i, Math.min(chips.size(), i + 3)).toArray(new View[0])));
        col.addView(Ui.label(this, memoryFilter == null ? "Recentes" : memoryFilter.label));
        for (Memory m : memoryFilter == null ? core.ai.memory.list(null, 200) : core.ai.memory.listCategory(memoryFilter, 200)) Ui.add(col, memoryCard(m, null));
        return root[0];
    }

    private View backups() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        col.addView(Ui.body(this, "A cópia leva memórias, vocabulário, procedimentos, rotinas, lembretes e conhecimento. Você escolhe onde salvar e pode proteger com uma frase."));
        Ui.add(col, Ui.actions(this,
            Ui.button(this, "Exportar", false, v -> askPassphrase(true, pass -> {
                exportPassphrase = pass;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(pass == null ? "application/json" : "application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, pass == null ? "elonext-copia.json" : "elonext-copia.elxbox"), REQ_EXPORT);
            })),
            Ui.button(this, "Importar", false, v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT_MEM)),
            Ui.button(this, "Restaurar cópia local", false, v -> core.ioThread.execute(() -> {
                tech.elonext.ai.memory.Snapshots.Restored r = core.snapshots.latest();
                if (r == null) { toast("Ainda não há cópia local."); return; }
                if (r.data == null) { toast("Nenhuma cópia local pôde ser aberta (" + r.skipped + " danificadas)."); return; }
                String when = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(r.takenAt));
                runOnUiThread(() -> Ui.dialog(this).setTitle("Restaurar cópia")
                    .setMessage("Restaurar a cópia de " + when + "? Volta o que falta: memórias, vocabulário, procedimentos, rotinas, lembretes e conhecimento. O que você tem hoje fica como está." + (r.skipped > 0 ? " (" + r.skipped + " cópias mais novas estavam danificadas.)" : ""))
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Restaurar", (d, w) -> core.ioThread.execute(() -> importMemories(r.data))).show());
            }))));
        return root[0];
    }

    private View routines() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        placeRoutines(col);
        workspace(col);
        return root[0];
    }

    private volatile tech.elonext.ai.memory.MemoryTaxonomy.Category memoryFilter;

    /** T64 (objetivo 47): rotinas por lugar, recolhidas; o interruptor, a permissão, os lugares e o limite do Android. */
    private void placeRoutines(LinearLayout col) {
        boolean granted = PlaceWatcher.granted(this), on = PlaceWatcher.enabled(core);
        TextView head = Ui.label(this, "Rotinas por lugar  ›");
        head.setMinHeight(Ui.dp(this, 48));
        LinearLayout body = Ui.column(this);
        LinearLayout box = Ui.card(this, body);
        box.setVisibility(View.GONE);
        head.setContentDescription("Rotinas por lugar, fechada");
        head.setOnClickListener(v -> {
            boolean open = box.getVisibility() != View.VISIBLE;
            box.setVisibility(open ? View.VISIBLE : View.GONE);
            head.setText(open ? "Rotinas por lugar  ⌄" : "Rotinas por lugar  ›");
            head.setContentDescription("Rotinas por lugar, " + (open ? "aberta" : "fechada"));
        });
        col.addView(head);
        Switch sw = Ui.target(new Switch(this));
        sw.setText("Avaliar rotinas por lugar"); sw.setTextColor(Ui.TEXT);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((b, v) -> {
            core.prefs.edit().putBoolean(PlaceWatcher.PREF, v).apply();
            core.ai.audit.record("routine", "app", "rotinas por lugar " + (v ? "ligadas" : "desligadas") + " pela interface");
            core.ioThread.execute(() -> PlaceWatcher.sync(this, core));
        });
        body.addView(sw);
        StringBuilder names = new StringBuilder();
        for (tech.elonext.ai.agent.PlaceTrigger.Place p : core.ai.routines.places()) names.append(names.length() == 0 ? "" : ", ").append(p.name);
        body.addView(Ui.muted(this, (granted ? "Localização precisa liberada." : "Localização não liberada: as rotinas por lugar ficam pausadas. Ela é pedida quando você salva um lugar ou cria a primeira rotina por lugar.")
            + "\nLugares salvos: " + (names.length() == 0 ? "nenhum. Na conversa, no lugar: \"aqui é minha casa\" ou \"salva este lugar como trabalho\" (raio de 150 m)." : names + ". \"esquece o lugar …\" apaga um.")
            + "\nA localização é lida pela rede, a cada poucos minutos, só enquanto a escuta do ELONEXT (notificação fixa) está ligada. Esse serviço é do tipo microfone e o ELONEXT não pede localização em segundo plano, então o Android só entrega a posição com uma tela do ELONEXT aberta; com a tela desligada a rotina não dispara."
            + "\nAs coordenadas ficam só neste aparelho, não entram nas cópias e somem em \"Apagar todos os meus dados\"." + (PlaceWatcher.watching() ? "\nOuvindo a localização agora." : "")));
        if (!granted) body.addView(Ui.button(this, "Liberar localização", false, v -> askLocation()));
        Ui.add(col, box);
    }

    /** T31 (objetivos 7 e 8): projetos, tarefas, relações e procedimentos já guardados, cada um com o seu jeito de mudar. */
    private void workspace(LinearLayout col) {
        tech.elonext.ai.core.WorkspaceOverview o = tech.elonext.ai.core.WorkspaceOverview.of(core.ai, 20);
        col.addView(Ui.label(this, "Projetos, tarefas, relações e rotinas"));
        if (o.isEmpty() && core.ai.routines.count() == 0) {
            col.addView(Ui.muted(this, "Nada ainda. Na conversa: \"estou trabalhando no projeto …\", \"me lembre de …\", \"lembre que minha irmã se chama …\", \"quando eu disser modo foco, silencia o som e abre o Spotify\" ou \"todo dia às 7h abre o Spotify\"."));
            return;
        }
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        if (!o.projects.isEmpty()) Ui.add(col, Ui.card(this, Ui.muted(this, "Projetos"), Ui.body(this, "• " + String.join("\n• ", o.projects))));
        if (!o.tasks.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (tech.elonext.ai.agent.Reminders.Item t : o.tasks)
                b.append(b.length() == 0 ? "" : "\n").append("• ").append(t.title).append(t.due == null ? "" : " — " + df.format(new java.util.Date(t.due)));
            Ui.add(col, Ui.card(this, Ui.muted(this, "Tarefas e lembretes pendentes"), Ui.body(this, b.toString())));
        }
        if (!o.relations.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (tech.elonext.ai.memory.KnowledgeGraph.Edge e : o.relations)
                b.append(b.length() == 0 ? "" : "\n").append("• ").append("proprietário".equals(e.subject) ? "" : e.subject + " · ").append(e.predicate.replace('_', ' ')).append(": ").append(e.object);
            Ui.add(col, Ui.card(this, Ui.muted(this, "Relações"), Ui.body(this, b.toString())));
        }
        for (tech.elonext.ai.agent.Procedures.Procedure p : o.procedures) {
            String steps = tech.elonext.ai.agent.Procedures.describe(p);
            LinearLayout c = Ui.card(this, Ui.muted(this, "Procedimento" + (p.uses == 0 ? "" : " · usado " + p.uses + (p.uses == 1 ? " vez" : " vezes"))), Ui.body(this, p.name), Ui.muted(this, steps));
            c.setOnClickListener(v -> Ui.dialog(this).setTitle("Procedimento \"" + p.name + "\"")
                .setMessage(steps + "\n\nDiga \"" + p.name + "\" na conversa para rodar. Cada passo é um comando do aparelho; ligar e mandar mensagem nunca entram.")
                .setNegativeButton("Fechar", null)
                .setPositiveButton("Esquecer", (d, w) -> Ui.confirm(this, "Esquecer procedimento", "\"" + p.name + "\" deixa de rodar. Os comandos continuam disponíveis um a um.", "Esquecer", () -> {
                    if (core.ai.procedures.forget(p.name)) core.ai.audit.record("procedure", "app", "esquecido pela interface: " + p.name);
                    refresh();
                })).show());
            Ui.add(col, c);
        }
        List<tech.elonext.ai.agent.Routines.Routine> rs = core.ai.routines.list();
        for (int i = 0; i < rs.size(); i++) {
            tech.elonext.ai.agent.Routines.Routine r = rs.get(i);
            int n = i + 1;
            LinearLayout c = Ui.card(this, Ui.muted(this, "Rotina " + n + (r.active ? "" : " · pausada") + (r.uses == 0 ? "" : " · rodou " + r.uses + (r.uses == 1 ? " vez" : " vezes"))),
                Ui.body(this, r.trigger.describe()), Ui.muted(this, r.describe()));
            c.setOnClickListener(v -> Ui.dialog(this).setTitle("Rotina " + n)
                .setMessage(r.describe() + routineLog(r) + "\n\nVolume e mídia rodam sozinhos; abrir um aplicativo espera o seu toque na notificação. Ligar e mandar mensagem nunca entram.")
                .setNegativeButton(r.active ? "Pausar" : "Ativar", (d, w) -> {
                    if (core.ai.routines.setActive(r.id, !r.active)) { core.ai.audit.record("routine", "app", (r.active ? "pausada" : "ativada") + " pela interface: " + r.describe()); RoutineRunner.schedule(this, core); }
                    refresh();
                })
                .setNeutralButton("Fechar", null)
                .setPositiveButton("Apagar", (d, w) -> Ui.confirm(this, "Apagar rotina", "A rotina " + n + " deixa de disparar.", "Apagar", () -> {
                    if (core.ai.routines.forget(r.id)) { core.ai.audit.record("routine", "app", "apagada pela interface: " + r.describe()); RoutineRunner.schedule(this, core); }
                    refresh();
                })).show());
            Ui.add(col, c);
        }
    }

    /** When it last ran and what happened, or why it has not run yet. */
    private String routineLog(tech.elonext.ai.agent.Routines.Routine r) {
        List<tech.elonext.ai.agent.Routines.Run> runs = core.ai.routines.history(r.id, 3);
        if (runs.isEmpty()) return "\n\nAinda não rodou. " + core.ai.routines.whyNot(r);
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        StringBuilder b = new StringBuilder("\n");
        for (tech.elonext.ai.agent.Routines.Run x : runs) b.append("\n").append(df.format(new java.util.Date(x.at))).append(": ").append(x.outcome());
        return b.toString();
    }

    private View memoryCard(Memory m, String extra) {
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        String evidence = (m.confirmations == Math.rint(m.confirmations) ? String.valueOf((long) m.confirmations) : String.valueOf(m.confirmations))
            + (m.confirmations <= 1 ? " afirmação" : " afirmações") + (m.contradictions > 0 ? ", " + m.contradictions + " mudança" + (m.contradictions > 1 ? "s" : "") : "");
        String meta = m.category.label + (m.categoryLocked ? " (escolhida por você)" : "") + " · confiança " + Math.round(m.confidence * 100) + "% (" + evidence + ") · v" + m.version
            + " · origem: " + m.source + " · " + df.format(new java.util.Date(m.created)) + (m.updated != m.created ? ", atualizada " + df.format(new java.util.Date(m.updated)) : "")
            + (m.sensitivity > 0 ? " · sensível" : "");
        LinearLayout c = Ui.card(this, Ui.body(this, m.text), Ui.muted(this, m.category.label + (extra == null ? "" : " · " + extra)));
        c.setOnClickListener(v -> {
            List<String> h = core.ai.memory.history(m.id);
            Ui.dialog(this).setTitle("Memória #" + m.id)
                .setMessage(m.text + "\n\n" + meta + "\n\nHistórico:\n" + (h.isEmpty() ? "sem versões anteriores" : String.join("\n", h)))
                .setNegativeButton("Fechar", null)
                .setNeutralButton("Editar ou categoria", (d, w) -> editMemory(m))
                .setPositiveButton("Esquecer", (d, w) -> Ui.confirm(this, "Esquecer memória", "O texto, o índice e o histórico desta memória serão apagados.", "Esquecer", () -> {
                    core.ai.memory.forget(m.id);
                    core.ai.audit.record("memory", "app", "memória #" + m.id + " esquecida pela interface");
                    refresh();
                })).show();
        });
        return c;
    }

    /** Edit the wording (new version, old one in the history) or fix the category by hand. Nothing is deleted. */
    private void editMemory(Memory m) {
        EditText text = Ui.input(this, "Texto da memória", false);
        text.setText(m.text);
        final tech.elonext.ai.memory.MemoryTaxonomy.Category[] cats = tech.elonext.ai.memory.MemoryTaxonomy.Category.values();
        String[] labels = new String[cats.length];
        int checked = 0;
        for (int i = 0; i < cats.length; i++) { labels[i] = cats[i].label; if (cats[i] == m.category) checked = i; }
        final int[] pick = {checked};
        LinearLayout box = Ui.column(this);
        box.addView(text);
        Ui.dialog(this).setTitle("Editar memória #" + m.id).setView(box)
            .setSingleChoiceItems(labels, checked, (d, which) -> pick[0] = which)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar", (d, w) -> core.ioThread.execute(() -> {
                boolean edited = core.ai.memory.edit(m.id, text.getText().toString());
                boolean recat = cats[pick[0]] != m.category && core.ai.memory.setCategory(m.id, cats[pick[0]]);
                if (edited || recat) core.ai.audit.record("memory", "app", "memória #" + m.id + (edited ? " editada" : "") + (recat ? " recategorizada" : "") + " pela interface");
                runOnUiThread(this::refresh);
            })).show();
    }

    // ------------------------------------------------------------------ Biblioteca


    /** Knowledge Pack Manager (§09): each pack with license, date, size; install (verified, resumable), pause, remove. */
    private View library() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        boolean ocr = core.vision().ocrModel() != null;
        Ui.add(col, Ui.actions(this, Ui.button(this, "Importar documento", true, v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_DOC);
        })));
        Ui.add(col, Ui.fold(this, "O que posso importar", d -> d.addView(Ui.muted(this, "Importe textos, Markdown, HTML, JSON, CSV, planilhas XLSX, código, DOCX, EPUB, PDF e imagens. Arquivos com conteúdo diferente da extensão são recusados; frases que parecem instruções para um assistente são tratadas só como dados. Tudo fica no aparelho. "
            + "PDF usa o texto próprio de cada página e o OCR só nas páginas digitalizadas; imagens são lidas pelo OCR. "
            + (ocr ? "OCR offline instalado." : "OCR offline não instalado (tela Modelos): PDFs com texto próprio funcionam, digitalizações e imagens não.")))));
        // T43: organize a folder the owner picks; a plan first, nothing moves before "Organizar", and it can be undone.
        Ui.add(col, Ui.fold(this, "Organizar uma pasta", d -> {
            d.addView(Ui.muted(this, "Escolha uma pasta e o ELONEXT sugere pastas por projeto ou tipo e nomes mais claros. Nada é movido antes da sua confirmação, nada é apagado e dá para desfazer."));
            Button undoOrganize = Ui.button(this, "Desfazer organização", false, v -> Ui.confirm(this, "Desfazer organização",
                "Os arquivos da última organização voltam para a pasta escolhida com os nomes antigos. As pastas criadas ficam, vazias.", "Desfazer", () ->
                    core.ioThread.execute(() -> {
                        try { int n = FolderOrganize.undo(this); toast(n + " arquivos voltaram para o lugar."); core.ai.audit.record("organize", "app", "organização desfeita: " + n + " arquivos"); }
                        catch (Exception e) { toast("Não desfiz: " + e.getMessage()); }
                        refresh();
                    })));
            undoOrganize.setEnabled(FolderOrganize.canUndo(this));
            Ui.add(d, Ui.actions(this, Ui.button(this, "Organizar pasta", false, v ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_ORGANIZE)), undoOrganize));
        }));
        EditText q = Ui.input(this, "Pesquisar na biblioteca", false);
        LinearLayout results = Ui.column(this);
        Ui.add(col, q);
        Ui.add(col, Ui.button(this, "Pesquisar", false, v -> {
            String s = q.getText().toString().trim();
            results.removeAllViews();
            if (s.isEmpty()) return;
            core.aiThread.execute(() -> {
                // The search covers the own library and the installed knowledge packs (homologação 2026-12-21: packs were
                // never consulted here), and says why when nothing is found.
                List<KnowledgeBase.Evidence> ev = new ArrayList<>(core.ai.knowledge.search(s, 5));
                if (ev.size() < 5 && !core.ai.packs.isEmpty()) ev.addAll(core.ai.packs.search(s, 5 - ev.size()));
                List<String> why = ev.isEmpty() ? core.ai.packs.explain(s) : java.util.Collections.<String>emptyList();
                runOnUiThread(() -> {
                    if (ev.isEmpty()) results.addView(Ui.muted(this, "Nada encontrado com evidência suficiente na biblioteca nem nos pacotes.\n" + String.join("\n", why)));
                    for (KnowledgeBase.Evidence e : ev) Ui.add(results, Ui.card(this, Ui.label(this, e.citation()), Ui.body(this, tech.elonext.ai.util.Text.clip(e.text, 600)), Ui.muted(this, "via " + e.via)));
                });
            });
        }));
        Ui.add(col, Ui.button(this, "Perguntar à biblioteca", false, v -> {
            String s = q.getText().toString().trim();
            results.removeAllViews();
            if (s.isEmpty()) { toast("Escreva a pergunta no campo acima."); return; }
            core.aiThread.execute(() -> {
                KnowledgeBase.Answer a = core.ai.knowledge.answer(s, 3);
                String how = core.ai.knowledge.lastSearch;
                runOnUiThread(() -> Ui.add(results, Ui.card(this, Ui.label(this, a.abstained() ? "Sem resposta nos documentos" : "Trechos que respondem"),
                    Ui.body(this, a.text()), Ui.muted(this, "Frases dos próprios documentos, com a fonte de cada uma. Nada é inventado. Busca: " + how))));
            });
        }));
        Ui.add(col, results);
        col.addView(Ui.label(this, core.ai.knowledge.count() + " documentos"));
        List<String> docs = core.ai.knowledge.documents();
        for (String d : docs) {
            String[] f = d.split("\t");
            long id = Long.parseLong(f[0]);
            Ui.add(col, Ui.card(this, Ui.label(this, f[1]), Ui.muted(this, f[2] + " · " + f[3]),
                Ui.actions(this, Ui.button(this, "Relatório", false, v -> core.aiThread.execute(() -> {
                    tech.elonext.ai.knowledge.DocumentParser.Parsed p = core.ai.knowledge.parsed(id);
                    String r = p == null ? "Documento não encontrado." : tech.elonext.ai.knowledge.DocumentIntelligence.report(p);
                    runOnUiThread(() -> Ui.info(this, "Relatório", r));
                })), Ui.button(this, "Salvar relatório", false, v -> saveReport(id, f[1])), Ui.button(this, "Comparar", false, v -> compareWith(id, f[1], docs)), Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover documento", "Remove o documento, seus trechos e vetores do aparelho.", "Remover", () -> {
                    core.ai.knowledge.remove(id); refresh();
                })))));
        }
        return root[0];
    }

    // ------------------------------------------------------------------ Visão

    private View images() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        boolean ocr = core.vision().ocrModel() != null;
        boolean sees = core.vision().understandingAvailable();
        col.addView(Ui.muted(this, sees
            ? "Visão local instalada: descreve imagens, responde perguntas sobre elas, resume documentos, telas e gráficos, e descreve vídeos por quadros. Só usa a imagem ou o vídeo que você escolher."
            : "Para entender imagens e vídeos, instale um modelo de visão (Visão Qwen3.5) na tela Modelos."));
        Ui.add(col, Ui.button(this, "Olhar com a câmera", true, v -> startActivity(VisionActivity.intent(this, VisionAnswer.missing(core, "look") == null ? "look" : "read", "back", null))));
        Ui.add(col, Ui.actions(this, Ui.button(this, "Ler texto de imagem", false, v -> {
            if (!ocr) { Ui.info(this, "OCR offline", "Instale \"OCR offline PP-OCR\" na tela Modelos para ler imagens."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_READ_IMAGE);
        }), Ui.button(this, "Entender imagem", false, v -> {
            if (!sees) { Ui.info(this, "Visão local", "Instale \"Visão Qwen3.5\" (projetor de imagem) na tela Modelos."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_UNDERSTAND);
        }), Ui.button(this, "Entender a tela", false, v -> {
            if (!sees && core.vision().ocrModel() == null) { Ui.info(this, "Visão local", "Instale \"Visão Qwen3.5\" ou o OCR offline na tela Modelos."); return; }
            Ui.info(this, "Ler a tela uma vez", "O Android vai perguntar o que compartilhar. Escolha um app (ou a tela inteira e abra o app em 1 segundo). O ELONEXT tira uma imagem, para a captura na hora e analisa no aparelho; a imagem não é guardada.");
            android.media.projection.MediaProjectionManager pm = getSystemService(android.media.projection.MediaProjectionManager.class);
            startActivityForResult(pm.createScreenCaptureIntent(), REQ_SCREEN);
        }), Ui.button(this, "Transcrever áudio", false, v -> {
            if (!core.voice().recognitionInstalled()) { Ui.info(this, "Transcrição local", "Instale o detector de voz e um reconhecedor (Whisper ou Parakeet) na tela Modelos."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), REQ_AUDIO);
        }), Ui.button(this, "Ler vídeo", false, v -> {
            if (!sees && core.vision().ocrModel() == null && !core.voice().recognitionInstalled()) { Ui.info(this, "Ler vídeo", "Instale na tela Modelos ao menos um destes: a visão, o OCR offline ou o reconhecedor de voz."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), REQ_VIDEO);
        })));
        core.pictures.list(this, col, "Imagens");
        return root[0];
    }

    // ------------------------------------------------------------------ Pacotes de conhecimento

    private View packs() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        new PacksScreen(this, core).fill(col);
        return root[0];
    }

    /** Writes the document report (summary, facts, citations) as PDF, DOCX, Markdown or text to a file the owner picks. */
    private void saveReport(long id, String title) {
        final tech.elonext.ai.knowledge.DocumentWriter.Format[] formats = {
            tech.elonext.ai.knowledge.DocumentWriter.Format.PDF, tech.elonext.ai.knowledge.DocumentWriter.Format.DOCX,
            tech.elonext.ai.knowledge.DocumentWriter.Format.MARKDOWN, tech.elonext.ai.knowledge.DocumentWriter.Format.TEXT };
        Ui.dialog(this).setTitle("Salvar relatório como")
            .setItems(new String[] {"PDF", "Word (DOCX)", "Markdown", "Texto"}, (d, which) -> core.aiThread.execute(() -> {
                tech.elonext.ai.knowledge.DocumentParser.Parsed p = core.ai.knowledge.parsed(id);
                if (p == null) { toast("Documento não encontrado."); return; }
                tech.elonext.ai.knowledge.DocumentWriter.Format fmt = formats[which];
                tech.elonext.ai.knowledge.DocumentWriter.Doc doc = new tech.elonext.ai.knowledge.DocumentWriter.Doc("Relatório: " + title)
                    .section("", tech.elonext.ai.knowledge.DocumentIntelligence.report(p)).source(title);
                pendingDocBytes = tech.elonext.ai.knowledge.DocumentWriter.write(doc, fmt);
                runOnUiThread(() -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(tech.elonext.ai.knowledge.DocumentWriter.mime(fmt))
                    .putExtra(Intent.EXTRA_TITLE, "relatorio-" + title.replaceAll("[^A-Za-z0-9._-]+", "_") + "." + tech.elonext.ai.knowledge.DocumentWriter.extension(fmt)), REQ_SAVE_DOC));
            })).setNegativeButton("Cancelar", null).show();
    }

    /** A text the owner wants outside the app, in the place they pick. */
    void saveText(String text, String name) {
        pendingDocBytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, name), REQ_SAVE_DOC);
    }

    /** Compares a document with another one of the library: edits, additions, removals and contradictions, each cited. */
    private void compareWith(long id, String title, List<String> docs) {
        List<String> names = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (String d : docs) {
            String[] f = d.split("\t");
            if (Long.parseLong(f[0]) != id) { ids.add(Long.parseLong(f[0])); names.add(f[1]); }
        }
        if (ids.isEmpty()) { toast("Importe outro documento para comparar."); return; }
        Ui.dialog(this).setTitle("Comparar \"" + title + "\" com")
            .setItems(names.toArray(new String[0]), (dlg, which) -> core.aiThread.execute(() -> {
                tech.elonext.ai.knowledge.DocumentParser.Parsed a = core.ai.knowledge.parsed(id), b = core.ai.knowledge.parsed(ids.get(which));
                StringBuilder r = new StringBuilder();
                try {
                    List<tech.elonext.ai.knowledge.DocumentIntelligence.Change> ch = tech.elonext.ai.knowledge.DocumentIntelligence.compare(a, b);
                    r.append(ch.size()).append(" diferenças entre \"").append(a.title).append("\" e \"").append(b.title).append("\":\n\n");
                    for (int i = 0; i < Math.min(40, ch.size()); i++) r.append(ch.get(i)).append("\n");
                    if (ch.size() > 40) r.append("… mais ").append(ch.size() - 40).append("\n");
                } catch (IllegalArgumentException e) { r.append(e.getMessage()).append("\n"); }
                List<tech.elonext.ai.knowledge.DocumentIntelligence.Contradiction> c = tech.elonext.ai.knowledge.DocumentIntelligence.contradictions(java.util.Arrays.asList(a, b));
                if (!c.isEmpty()) {
                    r.append("\nPossíveis contradições:\n");
                    for (int i = 0; i < Math.min(10, c.size()); i++) r.append("• ").append(c.get(i)).append("\n");
                }
                runOnUiThread(() -> Ui.info(this, "Comparação", r.toString()));
            })).setNegativeButton("Cancelar", null).show();
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        }
        return uri.getLastPathSegment();
    }

    private void importDocuments(List<Uri> uris) {
        runOnUiThread(() -> { if (planet != null && !busy) planet.state(tech.elonext.ai.design.PlanetMotion.State.INDEXANDO); });
        core.ioThread.execute(() -> {
            StringBuilder report = new StringBuilder();
            for (Uri u : uris) {
                String name = displayName(u);
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    byte[] data = Core.readAll(in, 64 << 20);
                    if (Vision.paged(DocumentParser.mimeOf(name))) {
                        toast("Lendo " + name + " página a página…");
                        report.append(core.vision().importPaged(name, data, this::isFinishing, (done, total) -> { if (total > 3 && done % 10 == 0) toast(name + ": página " + done + " de " + total); })).append('\n');
                        continue;
                    }
                    KnowledgeBase.Imported r = core.ai.knowledge.importDocument(name, data, "arquivo local", null, null);
                    report.append(r.duplicate ? "já existia: " : r.version > 1 ? "nova versão " + r.version + ": " : "importado: ").append(r.title).append(" (").append(r.chunks).append(" trechos")
                        .append(r.version > 1 ? ", " + r.reused + " sem mudança" : "").append(")\n");
                } catch (Exception e) {
                    report.append("falhou: ").append(name).append(" — ").append(e.getMessage()).append('\n');
                }
            }
            int n = core.indexPending();
            runOnUiThread(() -> {
                if (planet != null && planet.state() == tech.elonext.ai.design.PlanetMotion.State.INDEXANDO)
                    planet.state(report.indexOf("falhou") >= 0 ? tech.elonext.ai.design.PlanetMotion.State.ERRO : tech.elonext.ai.design.PlanetMotion.State.CONCLUIDO);
                Ui.info(this, "Importação", report + (n > 0 ? "\n" + n + " vetores calculados." : ""));
                refresh();
            });
        });
    }

    // ------------------------------------------------------------------ Modelos

    private View models() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        DeviceSnapshot snap = core.device.snapshot();
        ResourceGovernor g = new ResourceGovernor();
        int smart = g.budget(snap, ResourceGovernor.Profile.SMART).maxModelRamMb, advanced = g.budget(snap, ResourceGovernor.Profile.ADVANCED).maxModelRamMb;
        String fit = ModelPacks.recommended(core.catalog, snap.totalRamMb, smart, advanced), recommended = fit == null ? "lite" : fit;   // nothing fits this minute: the lightest set
        // One choice first: the set that fits this phone. Everything else is a fold away.
        Ui.add(col, packCard(recommended, snap.totalRamMb, ModelPacks.budgetFor(recommended, smart, advanced), true));
        Switch wifi = Ui.target(new Switch(this));
        wifi.setText("Baixar só no Wi-Fi"); wifi.setTextColor(Ui.TEXT); wifi.setTextSize(16);
        wifi.setChecked(core.prefs.getBoolean("models_wifi_only", true));
        wifi.setOnCheckedChangeListener((v, yes) -> core.prefs.edit().putBoolean("models_wifi_only", yes).apply());
        Ui.add(col, wifi);
        List<ModelSpec> rest = new ArrayList<>();
        for (ModelSpec s : core.catalog) if (isInstalled(s.id) || downloadStatus.containsKey(s.id) || core.installer.state(s.id) == ModelInstaller.State.PAUSED) Ui.add(col, modelCard(s)); else rest.add(s);
        Ui.add(col, Ui.fold(this, "Outros conjuntos", b -> { for (String p : ModelPacks.PACKS) if (!p.equals(recommended)) Ui.add(b, packCard(p, snap.totalRamMb, ModelPacks.budgetFor(p, smart, advanced), false)); }));
        if (!rest.isEmpty()) Ui.add(col, Ui.fold(this, "Modelos avulsos", b -> { for (ModelSpec s : rest) Ui.add(b, modelCard(s)); }));
        resting(col);
        Ui.add(col, Ui.fold(this, "Armazenamento", this::modelStorage));
        return root[0];
    }

    /** Lite: what is heavy and already on the phone. Kept, out of use, and the owner decides: put back to use or free the space. */
    void resting(LinearLayout col) {
        List<ModelSpec> models = core.restingModels();
        List<tech.elonext.ai.knowledge.packs.KnowledgePackSpec> packs = core.restingPacks();
        if (models.isEmpty() && packs.isEmpty()) return;
        long bytes = ModelPacks.bytes(models);
        for (tech.elonext.ai.knowledge.packs.KnowledgePackSpec p : packs) bytes += core.packs.bytesOnDisk(p);
        final long total = bytes;
        Ui.add(col, Ui.fold(this, "Guardado neste celular", b -> {
            b.addView(Ui.muted(this, (core.heavyToo() ? "Em uso porque você escolheu assim. Responde mais, com mais memória, calor e espera. " : "O ELONEXT Lite não usa estes arquivos. Nada foi apagado. ") + "Ocupam " + Ui.size(total) + "."));
            Ui.add(b, Ui.actions(this, Ui.button(this, core.heavyToo() ? "Parar de usar" : "Usar também", false, v -> { core.setHeavyToo(!core.heavyToo()); refresh(); })));
            for (ModelSpec s : models) Ui.add(b, Ui.card(this, Ui.body(this, s.name), Ui.muted(this, Ui.size(s.sizeBytes)), Ui.actions(this, Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover " + s.name,
                "Apaga este modelo do celular. Suas memórias não mudam. Para ter de volta será preciso baixar de novo.", "Remover", () -> restingRemove(() -> { core.engines.unloadAll(); core.installer.remove(s); }))))));
            for (tech.elonext.ai.knowledge.packs.KnowledgePackSpec p : packs) Ui.add(b, Ui.card(this, Ui.body(this, p.title), Ui.muted(this, Ui.size(core.packs.bytesOnDisk(p))), Ui.actions(this, Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover " + p.title,
                "Apaga este pacote do celular. Suas memórias e documentos não mudam. Para ter de volta será preciso baixar de novo.", "Remover", () -> restingRemove(() -> core.packs.remove(p.id, core.fullPackCatalog)))))));
        }));
    }

    private void restingRemove(Removal job) {
        core.ioThread.execute(() -> { try { job.run(); } catch (Exception e) { toast("Falhou: " + e.getMessage()); } refresh(); });
    }

    private interface Removal { void run() throws Exception; }

    private void modelStorage(LinearLayout col) {
        String loaded = core.engines.loaded();
        col.addView(Ui.muted(this, "Em uso por modelos: " + Ui.size(core.installer.usedBytes()) + " de " + Ui.size(ModelPacks.modelBudgetBytes()) + ". Na memória agora: " + (loaded == null ? "nenhum" : loaded) + "."));
        if (loaded != null) Ui.add(col, Ui.actions(this, Ui.button(this, "Descarregar da memória", false, v -> { core.engines.unloadAll(); refresh(); })));
        col.addView(Ui.muted(this, "Agora: " + core.installer.dir() + " (livre: " + Ui.size(core.installer.dir().getUsableSpace()) + "). Mudar de pasta copia cada modelo, confere a cópia por SHA-256 e só então apaga o original; se algo falhar, nada muda. Versões anteriores guardadas para voltar atrás não são levadas."));
        java.util.List<android.view.View> folderButtons = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, File> e : Core.modelFolders(this).entrySet()) {
            File target = e.getValue();
            boolean here = target.getAbsolutePath().equals(core.installer.dir().getAbsolutePath());
            folderButtons.add(Ui.button(this, e.getKey() + (here ? " ✓" : "") + " · " + Ui.size(target.getParentFile() == null ? 0 : target.getParentFile().getUsableSpace()) + " livres", false, v -> {
                if (here) return;
                toast("Movendo os modelos e conferindo cada cópia…");
                core.engines.unloadAll();
                core.ioThread.execute(() -> {
                    try {
                        ModelInstaller.Move m = core.installer.moveTo(target, core.fullCatalog);
                        core.prefs.edit().putString("models_dir", target.getAbsolutePath()).apply();
                        core.ai.audit.record("models", "app", "pasta mudada para " + target + ": " + m.moved.size() + " modelos, " + Ui.size(m.bytes));
                        toast(m.moved.size() + " modelos movidos (" + Ui.size(m.bytes) + ")" + (m.previousDropped > 0 ? "; " + m.previousDropped + " versões anteriores não foram levadas." : "."));
                    } catch (Exception ex) { toast("Não movi: " + ex.getMessage()); }
                    refresh();
                });
            }));
        }
        folderButtons.add(Ui.button(this, "Procurar modelos já baixados nesta pasta", false, v -> core.ioThread.execute(() -> {
            try {
                java.util.List<String> found = core.installer.recover(core.fullCatalog);
                toast(found.isEmpty() ? "Nenhum modelo novo na pasta (os arquivos precisam ter o nome e o SHA-256 do catálogo)." : "Recuperados e conferidos: " + String.join(", ", found));
            } catch (Exception ex) { toast("Falhou: " + ex.getMessage()); }
            refresh();
        })));
        Ui.add(col, Ui.actions(this, folderButtons.toArray(new android.view.View[0])));
    }

    private boolean isInstalled(String id) { return core.installer.state(id) == ModelInstaller.State.INSTALLED; }

    private String modelName(String id) {
        ModelSpec s = core.engines.spec(id);
        return s == null ? id : s.name;
    }

    private static String names(List<ModelSpec> models) {
        List<String> n = new ArrayList<>();
        for (ModelSpec s : models) n.add(s.name);
        return String.join(", ", n);
    }

    private static String roleName(String role) {
        switch (role == null ? "" : role) {
            case "fast": case "main": case "advanced": return "linguagem";
            case "embedding": return "busca semântica";
            case "asr": return "reconhecimento de voz";
            case "tts": return "voz neural";
            case "vad": return "detector de voz";
            case "phonemes": return "fonemas para as vozes";
            case "speaker": return "verificação de locutor";
            case "sounds": return "sons do ambiente";
            case "objects": return "objetos pela câmera";
            case "classify": return "classificação de imagens";
            case "hands": return "gestos da mão";
            case "body": return "presença e postura";
            case "denoise": return "supressão de ruído na fala";
            case "ocr": return "leitura de texto (OCR)";
            case "reranker": return "reordenação de trechos (RAG)";
            case "vision": return "visão (descrição de imagens)";
            case "face": return "reconhecimento do dono (rosto)";
            default: return role;
        }
    }

    /** One pack: what it installs, storage, the RAM plan on this device and what is still missing. */
    private View packCard(String name, int deviceRamMb, int budgetMb, boolean recommended) {
        ModelPacks.Pack k = ModelPacks.resolve(core.catalog, name, deviceRamMb, budgetMb);
        List<ModelSpec> missing = ModelPacks.missing(k.models, this::isInstalled);
        String title = "Conjunto " + (name.equals("lite") ? "leve" : name.equals("standard") ? "equilibrado" : name.equals("pro") ? "avançado" : "completo");
        LinearLayout c = Ui.card(this);
        c.addView(Ui.label(this, title));
        c.addView(Ui.muted(this, (missing.isEmpty() ? "Instalado" : missing.size() == k.models.size() ? "Não instalado" : "Faltam " + missing.size() + " de " + k.models.size() + " partes") + ", " + Ui.size(k.bytes)
            + (recommended ? ". O mais indicado para este celular" : "")));
        StringBuilder b = new StringBuilder();
        b.append(names(k.models));
        b.append("\nModelo de linguagem em uso: ").append(k.activeLlm.isEmpty() ? "nenhum cabe na memória livre agora" : modelName(k.activeLlm));
        if (!k.conditional.isEmpty()) b.append("\nSó com mais memória livre: ").append(String.join("; ", k.conditional));
        b.append("\nRAM: ").append(k.plan.feasible ? "pico de ~" + k.plan.peakMb() + " MB num turno de voz (limite agora " + budgetMb + " MB)" : "não cabe agora: " + k.plan.reason);
        if (!k.plan.reloadedEachTurn.isEmpty()) b.append("; recarregados a cada turno: ").append(String.join(", ", k.plan.reloadedEachTurn));
        if (!k.excluded.isEmpty()) b.append("\nFora neste aparelho: ").append(String.join(", ", k.excluded));
        if (!missing.isEmpty()) c.addView(Ui.actions(this, Ui.button(this, "Instalar (" + Ui.size(ModelPacks.bytes(missing)) + ")", recommended,
            v -> Ui.confirm(this, title, "Baixa e verifica " + missing.size() + " modelo(s), um de cada vez: " + names(missing) + ".", "Instalar", () -> installAll(missing, title)))));
        c.addView(Ui.fold(this, "Detalhes", d -> d.addView(Ui.muted(this, b.toString()))));
        return c;
    }

    private View modelCard(ModelSpec s) {
        ModelInstaller.State st = core.installer.state(s.id);
        String status = downloadStatus.get(s.id);
        LinearLayout c = Ui.card(this);
        c.addView(Ui.label(this, s.name + (s.experimental ? " (experimental)" : "")));
        c.addView(Ui.muted(this, capital(stateName(st)) + ", " + Ui.size(s.sizeBytes) + (st == ModelInstaller.State.PAUSED ? " (" + Ui.size(core.installer.partialBytes(s)) + " baixados)" : "")));
        ProgressBar bar = Ui.progress(this);
        TextView line = Ui.muted(this, status == null ? "" : status);
        if (status != null) { c.addView(bar); c.addView(line); }
        List<View> buttons = new ArrayList<>(), more = new ArrayList<>();
        if (st == ModelInstaller.State.DOWNLOADING) buttons.add(Ui.button(this, "Pausar", false, v -> core.installer.pause(s.id)));
        else if (st != ModelInstaller.State.INSTALLED) {
            buttons.add(Ui.button(this, st == ModelInstaller.State.PAUSED ? "Continuar" : "Instalar", true, v -> install(s)));
            // A multi-file model is verified file by file only through the download; a single file can be imported.
            if (!s.isBundle()) more.add(Ui.button(this, "Importar arquivo", false, v -> { pendingModelImport = s.id; startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_MODEL); }));
        } else {
            // The manifest lists a different version than the one verified on the device: offer it; the current
            // version stays usable and is kept for "Reverter" (ModelInstaller.updateAvailable).
            if (core.installer.updateAvailable(s)) {
                c.addView(Ui.muted(this, "Atualização disponível no catálogo. A versão atual continua em uso até a nova ser conferida."));
                buttons.add(Ui.button(this, "Atualizar", true, v -> installAll(Collections.singletonList(s), s.name)));
            }
            if (Engines.isLanguageModel(s)) more.add(Ui.button(this, "Medir", false, v -> benchmark(s)));
            more.add(Ui.button(this, "Verificar", false, v -> verify(s)));
            more.add(Ui.button(this, "Reverter", false, v -> core.ioThread.execute(() -> {
                try { toast(core.installer.rollback(s) ? "Versão anterior restaurada." : "Não há versão anterior guardada."); } catch (Exception e) { toast("Falhou: " + e.getMessage()); }
                refresh();
            })));
            List<ModelSpec> needing = ModelPacks.dependents(core.catalog, s.id, this::isInstalled);
            String breaks = needing.isEmpty() ? "" : " Deixam de funcionar sem ele: " + names(needing) + ".";
            more.add(Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover modelo", "Apaga " + Ui.size(s.sizeBytes) + " do aparelho. Pode ser instalado de novo depois." + breaks, "Remover", () -> core.ioThread.execute(() -> {
                core.engines.unloadAll();
                try { core.installer.remove(s); } catch (Exception e) { toast("Falhou: " + e.getMessage()); }
                refresh();
            }))));
        }
        if (!buttons.isEmpty()) c.addView(Ui.actions(this, buttons.toArray(new View[0])));
        c.addView(Ui.fold(this, "Detalhes", d -> {
            d.addView(Ui.muted(this, roleName(s.role) + " · " + Ui.size(s.sizeBytes) + " · RAM ~" + s.ramMb + " MB" + (s.quantization.isEmpty() ? "" : " · " + s.quantization) + " · " + s.license + " · " + stateName(st)
            + (st == ModelInstaller.State.PAUSED ? " (" + Ui.size(core.installer.partialBytes(s)) + " baixados)" : "")));
            if (!s.notes.isEmpty()) d.addView(Ui.muted(this, s.notes));
            benchmarkLine(d, s);
            d.addView(Ui.actions(this, more.toArray(new View[0])));
        }));
        if (status != null) {
            String[] p = status.split(" ");
            try { bar.setProgress((int) (Double.parseDouble(p[0].replace("%", "").replace(',', '.')) * 10)); } catch (NumberFormatException ignored) { bar.setIndeterminate(true); }
        }
        return c;
    }

    private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private void benchmarkLine(LinearLayout c, ModelSpec s) {
        tech.elonext.ai.storage.Db.Row r = core.db.first("SELECT benchmark FROM model_registry WHERE id = ?", s.id);
        if (r != null && r.str("benchmark") != null) {
            Map<String, Object> b = Json.object(r.str("benchmark"));
            c.addView(Ui.muted(this, "Medido neste aparelho: " + Json.str(b, "summary", "")));
        }
    }

    private static String stateName(ModelInstaller.State s) {
        switch (s) {
            case INSTALLED: return "instalado";
            case DOWNLOADING: return "baixando";
            case PAUSED: return "pausado";
            case VERIFYING: return "verificando";
            case FAILED: return "falhou";
            default: return "disponível";
        }
    }

    /** Installs a model with the dependencies it is missing (the voices need the phoneme data first). */
    private void install(ModelSpec s) {
        List<ModelSpec> chain = ModelPacks.missing(ModelPacks.withDependencies(core.catalog, Collections.singletonList(s.id)), this::isInstalled);
        if (chain.size() <= 1) { installAll(chain.isEmpty() ? Collections.singletonList(s) : chain, s.name); return; }
        List<ModelSpec> deps = new ArrayList<>(chain.subList(0, chain.size() - 1));
        Ui.confirm(this, "Dependências", s.name + " precisa também de: " + names(deps) + ". Instalar tudo (" + Ui.size(ModelPacks.bytes(chain)) + ")?", "Instalar", () -> installAll(chain, s.name));
    }

    /** Downloads and verifies the models one after another; stops at the first pause or failure. */
    void installAll(List<ModelSpec> chain, String label) {
        long need = 0;
        for (ModelSpec s : chain) need += s.sizeBytes - core.installer.partialBytes(s);
        if (getFilesDir().getUsableSpace() < need + (256L << 20)) { Ui.info(this, "Sem espaço", "São necessários " + Ui.size(need + (256L << 20)) + " livres."); return; }
        if (!ModelPacks.fitsBudget(core.installer.usedBytes(), need)) {
            Ui.info(this, "Limite de modelos", label + " passaria do limite de " + Ui.size(ModelPacks.modelBudgetBytes()) + " reservado para modelos (em uso: " + Ui.size(core.installer.usedBytes()) + "). Remova algum modelo antes.");
            return;
        }
        final long total = need;
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        Runnable go = () -> {
            for (ModelSpec s : chain) downloadStatus.put(s.id, "na fila");
            refresh();
            core.ioThread.execute(() -> {
                int done = 0;
                for (ModelSpec s : chain) {
                    downloadStatus.put(s.id, "0% iniciando");
                    refresh();
                    final long[] last = {0};
                    try {
                        core.installer.download(s, (id, got, size) -> {
                            long now = System.currentTimeMillis();
                            if (now - last[0] < 500) return;
                            last[0] = now;
                            // Left the Wi-Fi halfway: stops here and keeps what was downloaded.
                            if (cm != null && core.prefs.getBoolean("models_wifi_only", true) && cm.isActiveNetworkMetered()) core.installer.pause(id);
                            downloadStatus.put(id, String.format(Locale.ROOT, "%.1f%% %s de %s", size > 0 ? got * 100.0 / size : 0, Ui.size(got), Ui.size(size)));
                            task(size > 0 ? (float) got / size : -1f);
                            if ("Modelos".equals(current)) refresh();
                        });
                        downloadStatus.remove(s.id);
                        done++;
                    } catch (InterruptedIOException e) {
                        for (ModelSpec r : chain) downloadStatus.remove(r.id);
                        taskEnd(true);
                        toast("Download pausado; pode continuar depois.");
                        refresh();
                        return;
                    } catch (Exception e) {
                        for (ModelSpec r : chain) downloadStatus.remove(r.id);
                        taskEnd(false);
                        toast(s.name + ": download falhou: " + e.getMessage() + (done > 0 ? " (" + done + " já instalado(s))" : ""));
                        refresh();
                        return;
                    }
                }
                core.indexPending();
                taskEnd(true);
                toast(chain.size() == 1 ? label + " instalado e verificado (SHA-256)." : label + ": " + done + " modelos instalados e verificados (SHA-256).");
                refresh();
            });
        };
        if (cm != null && cm.isActiveNetworkMetered() && core.prefs.getBoolean("models_wifi_only", true))
            Ui.info(this, "Esperando o Wi-Fi", "\"Baixar só no Wi-Fi\" está ligado e esta rede cobra por uso. Conecte ao Wi-Fi ou desligue a opção em Modelos. Faltam " + Ui.size(total) + ".");
        else if (cm != null && cm.isActiveNetworkMetered())
            Ui.confirm(this, "Rede móvel", "Você está numa rede com cobrança por uso. Baixar " + Ui.size(total) + " mesmo assim?", "Baixar", go);
        else go.run();
    }

    private void verify(ModelSpec s) {
        toast("Conferindo SHA-256 de " + s.name + "…");
        core.ioThread.execute(() -> {
            try {
                List<String> problems = core.installer.verifyInstalled(s);
                toast(problems.isEmpty() ? "Íntegro: SHA-256 confere" + (s.isBundle() ? " nos " + s.files.size() + " arquivos." : ".")
                    : "ATENÇÃO: " + String.join("; ", problems) + ". Remova e instale de novo.");
            } catch (Exception e) { toast("Falhou: " + e.getMessage()); }
        });
    }

    /** Real on-device measurement: load time, prefill and generation speed, resident memory. */
    private void benchmark(ModelSpec s) {
        toast("Medindo " + s.name + "… (carrega o modelo)");
        core.aiThread.execute(() -> {
            try {
                long t0 = System.currentTimeMillis();
                core.engines.unloadAll();
                LlmEngine e = core.engines.acquire(s.id, core.ai.budget());
                long load = System.currentTimeMillis() - t0;
                PromptBuilder pb = new PromptBuilder(PromptBuilder.Template.CHATML);
                pb.system("Responda em português do Brasil.");
                pb.turn("user", "Explique em três frases o que é fotossíntese.");
                LlmEngine.Stats st = e.generate(pb.open(false), pb.marks(), 128, "", t -> { });
                String summary = String.format(Locale.ROOT, "carga %d ms · prefill %d ms · %.1f tok/s · RSS %d MB · %s", load, st.prefillMs, st.tokensPerSecond(), st.rssKb >> 10, EngineBinary.describe(this));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("summary", summary); m.put("loadMs", load); m.put("prefillMs", st.prefillMs); m.put("tokPerSec", st.tokensPerSecond());
                m.put("rssMb", st.rssKb >> 10); m.put("device", Build.MANUFACTURER + " " + Build.MODEL); m.put("at", System.currentTimeMillis());
                core.installer.recordBenchmark(s.id, Json.write(m));
                toast(summary);
            } catch (Exception ex) { toast("Medição falhou: " + ex.getMessage()); }
            refresh();
        });
    }

    // ------------------------------------------------------------------ Lembretes

    private View reminders() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        col.addView(Ui.muted(this, "Crie pela conversa: \"me lembra de ligar para a Ana amanhã às 9\". O aviso usa um alarme do Android que pode atrasar alguns minutos em economia de energia."));
        if (!Reminders.canNotify(this))
            Ui.add(col, Ui.card(this, Ui.body(this, "Sem permissão de notificação, os lembretes vencem sem aviso."), Ui.actions(this, Ui.button(this, "Permitir notificações", true, v -> {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }))));
        List<Item> items = core.ai.reminders.pending();
        if (items.isEmpty()) col.addView(Ui.muted(this, "Nenhum lembrete pendente."));
        for (Item i : items) {
            String due = i.due == null ? "sem horário" : java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(i.due));
            Ui.add(col, Ui.card(this, Ui.label(this, i.title), Ui.muted(this, due), Ui.actions(this,
                Ui.button(this, "Concluir", false, v -> { core.ai.reminders.complete(i.id); Reminders.schedule(this); refresh(); }),
                Ui.danger(this, "Cancelar", v -> { core.ai.reminders.cancel(i.id); Reminders.schedule(this); refresh(); }))));
        }
        return root[0];
    }

    // ------------------------------------------------------------------ Aprendizado

    /** Etapa 50: the owner's vocabulary, with what is still unknown, and correction or removal of each meaning. */
    private void learnedVocabulary(LinearLayout col) {
        col.addView(Ui.label(this, "Vocabulário aprendido"));
        col.addView(Ui.muted(this, "Abreviações, gírias, apelidos e erros de digitação que aprendi com você. Ensine com \"dnv = de novo\", corrija com \"vdd não é verdade\" ou \"*palavra\" logo depois de um erro. O que eu deduzo sozinho só vale depois de 3 evidências. Sua mensagem original nunca é alterada."));
        List<tech.elonext.ai.learning.Lexicon.Entry> act = core.ai.lexicon.active();
        if (act.isEmpty()) col.addView(Ui.muted(this, "Nada aprendido ainda além do vocabulário embutido."));
        for (tech.elonext.ai.learning.Lexicon.Entry e : act) {
            String line = e.form + " = " + e.meaning + (e.cues.isEmpty() ? "" : " (quando fala de " + String.join(", ", e.cues) + ")")
                + " · " + ("dono:explicito".equals(e.source) ? "você ensinou" : "deduzido de " + e.evidence + " evidências");
            View wrong = Ui.button(this, "Está errado", false, v -> core.ioThread.execute(() -> { core.ai.lexicon.reject(e.form, e.meaning); runOnUiThread(this::refresh); }));
            Ui.add(col, Ui.card(this, Ui.body(this, line), Ui.actions(this, wrong)));
        }
        for (tech.elonext.ai.learning.Lexicon.Entry e : core.ai.lexicon.suggestions()) {
            String from = e.source.substring("cliente:".length());
            View yes = Ui.button(this, "Confirmar", true, v -> core.ioThread.execute(() -> { core.ai.lexicon.confirm(e.form, e.meaning, java.util.Collections.<String>emptyList(), e.kind); runOnUiThread(this::refresh); }));
            View no = Ui.button(this, "Recusar", false, v -> core.ioThread.execute(() -> { core.ai.lexicon.reject(e.form, e.meaning); runOnUiThread(this::refresh); }));
            Ui.add(col, Ui.card(this, Ui.body(this, e.form + " = " + e.meaning + " · sugerido por " + from), Ui.actions(this, yes, no)));
        }
        List<tech.elonext.ai.learning.Lexicon.Entry> unk = core.ai.lexicon.unknown();
        if (!unk.isEmpty()) {
            col.addView(Ui.label(this, "Ainda não entendo"));
            for (tech.elonext.ai.learning.Lexicon.Entry e : unk.subList(0, Math.min(10, unk.size()))) {
                EditText meaning = Ui.input(this, "O que \"" + e.form + "\" quer dizer?", false);
                View save = Ui.button(this, "Ensinar", true, v -> {
                    String m = meaning.getText().toString().trim();
                    if (m.isEmpty()) return;
                    core.ioThread.execute(() -> { core.ai.lexicon.confirm(e.form, m, java.util.Collections.<String>emptyList(), tech.elonext.ai.learning.Lexicon.ABBREVIATION); runOnUiThread(this::refresh); });
                });
                Ui.add(col, Ui.card(this, Ui.body(this, e.form + " · visto " + e.evidence + "×"), meaning, Ui.actions(this, save)));
            }
        }
    }

    /** Etapa 52: general knowledge acquired from cited sources (separate from your memories). */
    private void acquiredKnowledge(LinearLayout col) {
        col.addView(Ui.label(this, "Conhecimento adquirido"));
        col.addView(Ui.muted(this, "Trechos de enciclopédias (offline ou, se você ligou, online) que já responderam perguntas suas, com a fonte e as datas. Nunca texto escrito pelo modelo. Ficam separados das suas memórias pessoais."));
        List<tech.elonext.ai.knowledge.AcquiredKnowledge.Entry> all = core.ai.acquired.list(30);
        if (all.isEmpty()) col.addView(Ui.muted(this, "Nada guardado ainda."));
        for (tech.elonext.ai.knowledge.AcquiredKnowledge.Entry e : all) {
            View forget = Ui.button(this, "Esquecer", false, v -> core.ioThread.execute(() -> { core.ai.acquired.forget(e.id); runOnUiThread(this::refresh); }));
            Ui.add(col, Ui.card(this, Ui.label(this, e.concept), Ui.body(this, e.summary), Ui.muted(this, e.citation() + " · usado " + e.hits + "×"), Ui.actions(this, forget)));
        }
    }

    /** T52: hábitos notados nos comandos do aparelho; só sugestões, que o dono aceita (vira procedimento) ou dispensa. */
    private void habits(LinearLayout col) {
        List<tech.elonext.ai.learning.HabitDetector.Habit> hs = core.ai.habits();
        if (hs.isEmpty()) return;
        col.addView(Ui.label(this, "Hábitos notados"));
        col.addView(Ui.muted(this, "Vêm dos comandos do aparelho que você deu em pelo menos " + tech.elonext.ai.learning.HabitDetector.MIN_DAYS + " dias nas últimas 4 semanas. Nada roda sozinho."));
        for (tech.elonext.ai.learning.HabitDetector.Habit h : hs) {
            View dismiss = Ui.danger(this, "Não é hábito", v -> { core.ai.dismissHabit(h.id); refresh(); });
            if (h.kind == tech.elonext.ai.learning.HabitDetector.Kind.SEQUENCE) {
                View create = Ui.button(this, "Criar procedimento", true, v -> {
                    EditText name = Ui.input(this, "Nome, por exemplo: modo manhã", false);
                    Ui.dialog(this).setTitle("Novo procedimento").setView(name)
                        .setMessage("Passos: " + String.join(", depois ", h.steps) + ". Depois é só dizer o nome.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Criar", (d, w) -> {
                            tech.elonext.ai.agent.Procedures.Taught t = core.ai.procedureFromHabit(h, name.getText().toString());
                            toast(t.refusal != null ? t.refusal : "Procedimento \"" + t.procedure.name + "\" criado.");
                            refresh();
                        }).show();
                });
                Ui.add(col, Ui.card(this, Ui.body(this, h.text), Ui.actions(this, create, dismiss)));
            } else {
                Ui.add(col, Ui.card(this, Ui.body(this, h.text), Ui.muted(this, "Ainda não rodo comandos por horário; isto é só uma observação."), Ui.actions(this, dismiss)));
            }
        }
    }

    /** What learning holds now and how it is doing (T49): active and undone items, waiting corrections, canary, verdicts. */
    private void learningDiagnostics(LinearLayout col) {
        tech.elonext.ai.learning.LearningEngine.Summary s = core.ai.learning.summary();
        tech.elonext.ai.core.LocalEvidence e = core.ai.evidence(30);
        StringBuilder b = new StringBuilder();
        b.append("Ativos: ").append(s.activeTotal());
        for (Map.Entry<String, Integer> k : s.active.entrySet()) b.append(" · ").append(kindName(k.getKey())).append(' ').append(k.getValue());
        b.append("\nDesfeitos: ").append(s.rolledBack).append(" · aguardando confirmação: ").append(s.pending)
            .append(" · recusadas: ").append(s.rejected).append(" · dúvidas: ").append(s.doubts);
        if (s.canarySize > 0) b.append("\nFrases de verificação: ").append(s.canaryCorrect).append(" de ").append(s.canarySize)
            .append(" certas (eram ").append(s.canaryBaseline).append(" ao abrir o app)");
        b.append("\nRespostas avaliadas em 30 dias: ").append(e.total.useful).append(" útil · ").append(e.total.notUseful).append(" não útil");
        if (s.paused) b.append("\nAprendizado pausado.");
        View undoToday = Ui.danger(this, "Desfazer o aprendido hoje", v -> Ui.dialog(this).setTitle("Desfazer o aprendido hoje?")
            .setMessage("Tudo o que aprendi desde a meia-noite volta ao estado anterior. Os itens continuam no histórico como desfeitos.")
            .setPositiveButton("Desfazer", (d, w) -> {
                long midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                int n = core.ai.learning.rollbackSince(midnight);
                toast(n == 0 ? "Nada aprendido hoje." : n + (n == 1 ? " item desfeito." : " itens desfeitos."));
                refresh();
            }).setNegativeButton("Cancelar", null).show());
        Ui.add(col, Ui.card(this, Ui.label(this, "Diagnóstico do aprendizado"), Ui.body(this, b.toString()), Ui.actions(this, undoToday)));
    }

    private static String kindName(String kind) {
        switch (kind) {
            case "vocabulary": return "vocabulário";
            case "intent_example": return "exemplos de intenção";
            case "procedure": return "procedimentos";
            case "habit_dismissed": return "hábitos dispensados";
            case "correction": return "correções";
            default: return kind;
        }
    }

    private View learning() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        col.addView(Ui.muted(this, "Só aprendo o que você ensina explicitamente (\"quando eu disser X, quero dizer Y\", ou \"não, isso era um lembrete\" logo após um pedido) e padrões de uso para sugestões. Correções que contradizem o que eu sabia pedem confirmação; as que me fariam errar frases de verificação são recusadas. Nada aprendido executa ações sozinho; tudo pode ser desfeito."));
        Switch pause = Ui.target(new Switch(this));
        pause.setText("Pausar aprendizado"); pause.setTextColor(Ui.TEXT);
        pause.setChecked(core.ai.learning.paused());
        pause.setOnCheckedChangeListener((CompoundButton b, boolean on) -> { core.ai.learning.setPaused(on); core.prefs.edit().putBoolean("learning_paused", on).apply(); });
        Ui.add(col, pause);
        learningDiagnostics(col);
        learnedVocabulary(col);
        acquiredKnowledge(col);
        int hour = java.time.LocalTime.now().getHour();
        List<String> sugg = core.ai.learning.routineSuggestions(hour, 3);
        if (!sugg.isEmpty()) Ui.add(col, Ui.card(this, Ui.label(this, "Costuma pedir neste horário"), Ui.body(this, String.join(", ", sugg))));
        habits(col);
        List<String> cands = core.ai.learning.candidates(50);
        if (!cands.isEmpty()) col.addView(Ui.label(this, "Aguardando, recusadas e dúvidas"));
        for (String s : cands) {
            String[] f = s.split("\t", -1);
            long id = Long.parseLong(f[0]);
            String status = f[1], intent = f[2], text = f[3], reason = f[4];
            String what = "pending".equals(status) ? "aguarda confirmação" : "rejected".equals(status) ? "recusada" : "dúvida (feedback negativo)";
            View confirm = Ui.button(this, "Confirmar", false, v -> {
                tech.elonext.ai.learning.LearningEngine.Result r = core.ai.learning.learnIntent(text, intent, "usuário:app");
                if (r.accepted) core.ai.learning.dismissCandidate(id);
                toast(r.message); refresh();
            });
            View dismiss = Ui.danger(this, "Descartar", v -> { core.ai.learning.dismissCandidate(id); refresh(); });
            Ui.add(col, Ui.card(this, Ui.body(this, text), Ui.muted(this, intent + " · " + what + " · " + reason),
                "pending".equals(status) ? Ui.actions(this, confirm, dismiss) : Ui.actions(this, dismiss)));
        }
        List<String> items = core.ai.learning.list(200);
        if (items.isEmpty()) col.addView(Ui.muted(this, "Nada aprendido ainda."));
        for (String s : items) {
            String[] f = s.split("\t");
            long id = Long.parseLong(f[0]);
            boolean active = f.length > 3 && "active".equals(f[3]);
            Ui.add(col, Ui.card(this, Ui.body(this, f[2]), Ui.muted(this, f[1] + " · " + (active ? "ativo" : "desfeito")), Ui.actions(this,
                Ui.button(this, "Desfazer", false, v -> { core.ai.learning.rollback(id); refresh(); }),
                Ui.danger(this, "Apagar", v -> { core.ai.learning.delete(id); refresh(); }))));
        }
        return root[0];
    }

    // ------------------------------------------------------------------ Integrações

    private View integrations() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        String own;
        try { own = ElonextClient.certSha256(getPackageManager(), getPackageName()); } catch (PackageManager.NameNotFoundException e) { own = ""; }
        TextView cert = Ui.body(this, own == null || own.isEmpty() ? "não foi possível ler agora" : own);
        cert.setTypeface(Typeface.MONOSPACE);
        Ui.add(col, Ui.card(this, Ui.label(this, "Certificado deste app (SHA-256)"), cert, Ui.muted(this, "Apps clientes conferem este valor antes de se conectar (SDK: ElonextClient).")));
        List<ClientRegistry.Client> list = core.clients.list();
        if (list.isEmpty()) col.addView(Ui.muted(this, "Nenhum aplicativo pediu acesso ainda."));
        for (ClientRegistry.Client c : list) {
            boolean jarvis = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE.equals(c.pkg);
            LinearLayout card = Ui.card(this, Ui.label(this, jarvis ? "JARVIS" : c.pkg), Ui.body(this, clientState(c.state)),
                Ui.muted(this, (c.state == ClientRegistry.State.APPROVED ? "pode: " + capabilities(c.granted) : "pede: " + capabilities(c.requested))
                    + "\n" + c.pkg + " · assinatura " + c.cert.substring(0, 16) + "…"));
            boolean known = ClientRegistry.recognized(c.pkg, c.cert);
            if (!known) card.addView(Ui.body(this, "Assinatura diferente da oficial do JARVIS. Não pode ser aprovado."));
            else if (jarvis) card.addView(Ui.muted(this, "Certificado oficial do JARVIS conferido."));
            List<View> b = new ArrayList<>();
            if (known) b.add(Ui.button(this, c.state == ClientRegistry.State.APPROVED ? "Alterar" : "Aprovar", true, v -> approve(c)));
            if (c.state == ClientRegistry.State.APPROVED) b.add(Ui.danger(this, "Revogar", v -> { core.clients.revoke(c.pkg, c.cert); refresh(); }));
            else if (c.state == ClientRegistry.State.PENDING) b.add(Ui.button(this, "Negar", false, v -> { core.clients.deny(c.pkg, c.cert); refresh(); }));
            b.add(Ui.danger(this, "Remover", v -> { core.clients.forget(c.pkg, c.cert); refresh(); }));
            card.addView(Ui.actions(this, b.toArray(new View[0])));
            Ui.add(col, card);
        }
        // Plugins (§16): declarative manifests only; nothing in a plugin is executable code.
        col.addView(Ui.title(this, "Plugins"));
        col.addView(Ui.muted(this, "Um plugin é um arquivo de texto (JSON) com frases ligadas às ferramentas que o ELONEXT já tem. Não contém código. Fica desativado até você ativar, e volta a desativado se uma atualização pedir permissões novas."));
        Ui.add(col, Ui.button(this, "Instalar plugin de arquivo", false, v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_PLUGIN)));
        for (tech.elonext.ai.agent.Plugins.Plugin p : core.ai.plugins.list()) {
            // Lifecycle changes are audited inside Plugins; the screen only shows the real state and its reason.
            tech.elonext.ai.agent.Plugins.State st = p.state;
            boolean on = st == tech.elonext.ai.agent.Plugins.State.ENABLED;
            boolean locked = st == tech.elonext.ai.agent.Plugins.State.REVOKED || st == tech.elonext.ai.agent.Plugins.State.QUARANTINED;
            String shown = on ? "ativo" : st == tech.elonext.ai.agent.Plugins.State.SUSPENDED ? "suspenso"
                : st == tech.elonext.ai.agent.Plugins.State.REVOKED ? "revogado" : st == tech.elonext.ai.agent.Plugins.State.QUARANTINED ? "em quarentena" : "desativado";
            LinearLayout card = Ui.card(this, Ui.label(this, p.name + " " + p.version + " · " + shown),
                Ui.muted(this, p.id + "\n" + p.description + (p.reason == null ? "" : "\nmotivo: " + p.reason)
                    + "\nusa: " + tools(p.permissions) + " · API " + p.api + "\nfrases: " + String.join(" · ", p.phrases())
                    + "\nSHA-256 " + p.sha256.substring(0, 16) + "…"
                    + (p.signer == null ? " · sem assinatura" : " · assinado por " + p.signer.substring(0, 16) + "…")
                    + (p.requires.isEmpty() ? "" : "\nprecisa de: " + p.requires)
                    + (on && core.ai.plugins.blocked(p) != null ? "\nbloqueado: " + core.ai.plugins.blocked(p) : "")
                    + "\nexecuções: " + p.runs + " · falhas: " + p.failTotal + (p.lastResult.isEmpty() ? "" : "\núltimo resultado: " + p.lastResult)));
            List<View> b = new ArrayList<>();
            if (!locked) {
                b.add(Ui.button(this, on ? "Desativar" : "Ativar", !on, v -> { pluginAction(() -> core.ai.plugins.setEnabled(p.id, !on)); refresh(); }));
                b.add(Ui.danger(this, "Revogar", v -> { core.ai.plugins.revoke(p.id, null); refresh(); }));
            }
            b.add(Ui.danger(this, "Remover", v -> { pluginAction(() -> core.ai.plugins.remove(p.id)); refresh(); }));
            card.addView(Ui.actions(this, b.toArray(new View[0])));
            Ui.add(col, card);
        }
        // Catalog shipped with the app: validated like a file install; installing never enables.
        col.addView(Ui.label(this, "Catálogo incluído no app"));
        List<tech.elonext.ai.agent.Plugins.CatalogEntry> offered = core.ai.plugins.catalog(core.pluginPackages());
        if (offered.isEmpty()) col.addView(Ui.muted(this, "Nenhum plugin válido no catálogo deste app."));
        for (tech.elonext.ai.agent.Plugins.CatalogEntry e : offered) {
            tech.elonext.ai.agent.Plugins.Plugin p = e.offered;
            String state = e.updatable() ? "instalado " + e.installedVersion + " · atualização " + p.version : e.installed() ? "instalado" : "não instalado";
            LinearLayout card = Ui.card(this, Ui.label(this, p.name + " " + p.version + " · " + state),
                Ui.muted(this, p.description + "\nusa: " + tools(p.permissions) + (p.signer == null ? "\nsem assinatura do autor" : "\nassinado por " + p.signer.substring(0, 16) + "…")));
            if (!e.installed() || e.updatable())
                card.addView(Ui.actions(this, Ui.button(this, e.updatable() ? "Atualizar" : "Instalar", false, v -> {
                    pluginAction(() -> {
                        tech.elonext.ai.agent.Plugins.Plugin q = core.ai.plugins.install(e.text);
                        toast(q.name + " " + q.version + " instalado" + (q.state == tech.elonext.ai.agent.Plugins.State.ENABLED ? " e ativo." : ", desativado: ative acima."));
                    });
                    refresh();
                })));
            Ui.add(col, card);
        }
        return root[0];
    }

    /** Same order as Request.ALL (checked when the question opens). */
    private static final String[] CAPABILITY_LABELS = {"conversar e usar ferramentas exatas", "ler memórias", "gravar e apagar memórias", "consultar enciclopédias offline (Wikipédia)", "ler e criar lembretes", "ensinar vocabulário", "receber ações para executar no aparelho", "enviar imagens para a visão (nada é guardado)", "ler seus documentos importados (Biblioteca)", "ler o vocabulário que aprendi com você e como você prefere ser chamado", "receber o assunto que você compartilhar comigo (some em 10 minutos)"};

    private static String capabilities(Set<String> ids) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        for (String id : Request.ALL) {
            if (ids.contains(id) && i < CAPABILITY_LABELS.length) b.append(b.length() == 0 ? "" : "; ").append(CAPABILITY_LABELS[i]);
            i++;
        }
        return b.length() == 0 ? "nada" : b.toString();
    }

    private static String clientState(ClientRegistry.State s) {
        switch (s) {
            case APPROVED: return "conectado: você autorizou";
            case PENDING: return "esperando a sua autorização";
            case DENIED: return "negado por você";
            default: return "acesso revogado";
        }
    }

    private void approve(ClientRegistry.Client c) { approve(c, false); }

    /** goBack: the request came from the client app, so the owner returns to it after approving. */
    private void approve(ClientRegistry.Client c, boolean goBack) {
        String[] caps = Request.ALL.toArray(new String[0]);
        String[] labels = CAPABILITY_LABELS;
        if (labels.length != caps.length) throw new IllegalStateException("rótulos das capacidades desatualizados");
        boolean[] checked = new boolean[caps.length];
        for (int i = 0; i < caps.length; i++) checked[i] = c.state == ClientRegistry.State.APPROVED ? c.granted.contains(caps[i]) : c.requested.contains(caps[i]) && !Request.MEMORY_WRITE.equals(caps[i]) && !Request.DOCUMENTS_READ.equals(caps[i]) && !Request.CONTEXT_READ.equals(caps[i]);   // private data: only when the owner ticks it
        String name = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE.equals(c.pkg) ? "JARVIS (certificado oficial conferido)" : c.pkg;
        android.app.AlertDialog shown = Ui.dialog(this).setTitle("Permitir a " + name)
            .setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
            .setPositiveButton("Aprovar", (d, w) -> {
                Set<String> g = new LinkedHashSet<>();
                for (int i = 0; i < caps.length; i++) if (checked[i]) g.add(caps[i]);
                boolean ok = core.clients.approve(c.pkg, c.cert, g);
                BridgeService.clearRequest(this);
                toast(ok ? "Conectado. " + name + " já pode usar o que você marcou." : "Não aprovado: o registro mudou. Peça a conexão de novo.");
                refresh();
                if (ok && goBack) moveTaskToBack(true);
            }).setNegativeButton("Cancelar", null).show();
        // Another app drawing over this question must not be able to take the approving tap.
        android.view.Window w = shown.getWindow();
        if (w != null) w.getDecorView().setFilterTouchesWhenObscured(true);
    }

    // ------------------------------------------------------------------ Diagnóstico

    private void healthCard(LinearLayout to, tech.elonext.ai.diagnostics.SelfDiagnosis.Report rep) {
        LinearLayout card = Ui.card(this, Ui.label(this, "Como estou agora"), Ui.body(this, rep.text));
        if (core.databaseRecovered) card.addView(Ui.muted(this, "O banco estava danificado e foi trocado. O arquivo antigo continua guardado neste celular."));
        Ui.add(to, card);
        Ui.add(to, Ui.fold(this, "Detalhes de cada parte", c -> {
            StringBuilder d = new StringBuilder();
            for (tech.elonext.ai.diagnostics.SelfDiagnosis.Item i : rep.items) {
                d.append(d.length() == 0 ? "" : "\n").append(i.part).append(": ");
                switch (i.level) {
                    case OK: d.append("certo"); break;
                    case UNKNOWN: d.append("não verificado"); break;
                    default: d.append(i.problem).append(i.solution == null ? "" : " " + i.solution);
                }
                if (i.technical != null) d.append(" (").append(i.technical).append(')');
            }
            Ui.add(c, Ui.card(this, Ui.body(this, d.toString())));
        }));
    }

    private View diagnostics() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        if (core.safeMode) Ui.add(col, Ui.card(this, Ui.body(this, "Modo seguro: o app falhou " + core.crashes.recent().size()
                + " vezes em 10 minutos. Pacotes de conhecimento, indexação e cópias não iniciaram sozinhos. Conversa, ferramentas e modelos continuam disponíveis."),
            Ui.button(this, "Sair do modo seguro", true, v -> { core.leaveSafeMode(); refresh(); })));
        LinearLayout health = Ui.column(this);
        Ui.add(col, health);
        core.ioThread.execute(() -> {   // measured now, off the main thread; the technical part stays folded
            tech.elonext.ai.diagnostics.SelfDiagnosis.Report rep = core.ai.diagnose(false);
            runOnUiThread(() -> { if (rep != null && !isDestroyed()) healthCard(health, rep); });
        });
        StringBuilder b = new StringBuilder();
        b.append("Versão ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        b.append("Aparelho: ").append(core.device.snapshot()).append('\n');
        b.append(core.device.runtime == null ? "Runtime do aparelho: usando só as leituras do app" : core.device.runtime.describe()).append('\n');
        b.append("Voz: ").append(core.voice().status().replace("\n", " · ")).append('\n');
        b.append("Orçamento: ").append(core.ai.budget()).append('\n');
        b.append("Segundo plano: ").append(core.background.state());
        if (!core.background.pausedBy().isEmpty()) b.append(" por ").append(core.background.pausedBy());
        if (core.device.games.allowed()) b.append(" · app em primeiro plano: ").append(core.device.games.foreground() == null ? "desconhecido" : core.device.games.foreground());
        b.append('\n');
        List<tech.elonext.ai.governor.BackgroundEngine.Change> hist = core.background.history();
        for (int i = Math.max(0, hist.size() - 8); i < hist.size(); i++) b.append("  ").append(hist.get(i)).append('\n');
        b.append("Motor: ").append(EngineBinary.describe(this)).append(" · ").append(core.engines.accelWhy).append('\n');
        b.append("Modelo carregado: ").append(core.engines.loaded() == null ? "nenhum" : core.engines.loaded()).append(" · embeddings: ").append(core.engines.embedderLoaded() == null ? "descarregado" : core.engines.embedderLoaded()).append('\n');
        b.append("Memórias ").append(core.ai.memory.size()).append(" · documentos ").append(core.ai.knowledge.count())
            .append(" · lembretes pendentes ").append(core.ai.reminders.pending().size()).append('\n');
        File dbf = getDatabasePath("elonext.db");
        b.append("Banco: ").append(Ui.size(dbf.length())).append(" · modelos: ").append(Ui.size(dirSize(new File(getFilesDir(), "models")))).append('\n');
        tech.elonext.ai.governor.DeviceSnapshot snap = core.device.snapshot();
        tech.elonext.ai.governor.ModelRouting.Pick route = core.ai.lastRouting;
        if (route != null) b.append("Último modelo escolhido: ").append(route.model.id).append(" · pedido ").append(route.demand).append(" · ").append(route.reason).append('\n');
        b.append("Planeta: ").append(planet == null ? "desligado em Central › Aparência" : planet.describePlan()).append('\n');
        b.append("Efeitos visuais: ").append(effects(false)).append(" (").append(tech.elonext.ai.governor.VisualPolicy.why(snap, reduceMotion(), false)).append(")\n");
        b.append("Segurança: ").append(Security.atRest(this)).append(" · auditoria: ").append(core.ai.audit.verify()).append('\n');
        b.append("Proteções (Guardian):\n");
        for (Map.Entry<String, String> e : core.ai.guardian.report().entrySet()) b.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        b.append("Memória do app (tendência): ").append(core.ai.memoryTrend.verdict()).append(core.ai.overload.overloaded() ? " · sobrecarga agora" : "").append('\n');
        for (tech.elonext.ai.agent.TaskJournal.Entry t : core.ai.interruptedTasks)
            b.append("Tarefa interrompida quando o app foi fechado (não foi refeita): ").append(t.describe()).append('\n');
        b.append("Eventos do sistema: ").append(core.ai.events.summary()).append('\n');
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT);
        for (tech.elonext.ai.core.EventBus.Event ev : core.ai.events.recent(6))
            b.append("  ").append(hm.format(new java.util.Date(ev.time))).append(' ').append(ev.topic).append(' ').append(ev.data).append('\n');
        Ui.add(col, Ui.card(this, Ui.body(this, b.toString().trim())));
        List<tech.elonext.ai.diagnostics.InstallReport.Item> inst = InstallCheck.run(this, core);
        StringBuilder ib = new StringBuilder();
        for (tech.elonext.ai.diagnostics.InstallReport.Item it : inst) ib.append(it).append('\n');
        tech.elonext.ai.diagnostics.InstallReport.Verdict iv = tech.elonext.ai.diagnostics.InstallReport.overall(inst);
        Ui.add(col, Ui.card(this, Ui.label(this, "Instalação e migração: " + (iv == tech.elonext.ai.diagnostics.InstallReport.Verdict.OK ? "tudo certo" : iv == tech.elonext.ai.diagnostics.InstallReport.Verdict.WARN ? "com avisos" : "com problema")),
            Ui.body(this, ib.toString().trim())));
        Ui.add(col, Ui.actions(this,
            Ui.button(this, "Atualizar", false, v -> refresh()),
            Ui.button(this, "Liberar RAM", false, v -> { core.engines.unloadAll(); refresh(); }),
            Ui.button(this, "Rearmar proteções", false, v -> { for (String k : new ArrayList<>(core.ai.guardian.report().keySet())) core.ai.guardian.reset(k); refresh(); })));
        Ui.add(col, Ui.actions(this, Ui.button(this, "Indexar vetores pendentes", false, v -> core.ioThread.execute(() -> toast(core.indexPending() + " itens indexados.")))));
        return root[0];
    }

    private View executions() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        Ui.add(col, Ui.card(this, Ui.muted(this, String.join("\n", core.ai.audit.recent(40)))));
        Ui.add(col, Ui.card(this, Ui.label(this, "Evidências locais (últimos 30 dias)"), Ui.body(this, evidenceText(core.ai.evidence(30))),
            Ui.muted(this, "Contado só no aparelho, a partir das últimas 2000 respostas; nada é enviado. Para avaliar, toque e segure uma resposta.")));
        return root[0];
    }

    /** Answers, the owner's verdicts and latency per route (T49); the text of questions and answers is not part of it. */
    private static String evidenceText(tech.elonext.ai.core.LocalEvidence e) {
        if (e.isEmpty()) return "Ainda não há respostas neste período.";
        StringBuilder b = new StringBuilder();
        for (tech.elonext.ai.core.LocalEvidence.Route r : e.routes) b.append(evidenceLine(routeLabel(r.route), r)).append('\n');
        return b.append(evidenceLine("total", e.total)).toString();
    }

    private static String evidenceLine(String name, tech.elonext.ai.core.LocalEvidence.Route r) {
        String rated = r.useful + r.notUseful == 0 ? "sem avaliação" : r.useful + " útil · " + r.notUseful + " não útil";
        return name + ": " + r.answers + (r.answers == 1 ? " resposta" : " respostas") + " · " + rated + " · mediana " + r.p50Ms + " ms · p95 " + r.p95Ms + " ms";
    }

    private static String routeLabel(String route) {
        try { return routeName(Response.Route.valueOf(route)); } catch (IllegalArgumentException e) { return route; }
    }

    /** Owner's Android setting: animations off (developer scale 0 or "remove animations" in accessibility). */
    private static boolean reduceMotion() { return !android.animation.ValueAnimator.areAnimatorsEnabled(); }

    /** Visual richness from the measured device state (§17); never more than the device can spare. */
    private tech.elonext.ai.governor.VisualPolicy.Effects effects(boolean generating) {
        return tech.elonext.ai.governor.VisualPolicy.choose(core.device.snapshot(), reduceMotion(), generating);
    }

    // ------------------------------------------------------------------ Ferramentas

    /** What ELONEXT can do deterministically (§17): built-in tools with their risk, plus phrases added by active plugins. */
    private View tools() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        col.addView(CommandsView.build(this, core));
        List<String> caps = core.ai.plugins.capabilities();
        col.addView(Ui.label(this, "Frases de plugins ativos"));
        Ui.add(col, Ui.card(this, Ui.muted(this, caps.isEmpty() ? "Nenhum plugin ativo." : String.join("\n", caps))));
        return root[0];
    }

    private static long dirSize(File d) {
        long n = 0;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) n += f.isDirectory() ? dirSize(f) : f.length();
        return n;
    }

    // ------------------------------------------------------------------ Assistente do Android, agentes, proteção

    private View assistant() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        boolean held = AssistantRole.held(this);
        if (!AssistantRole.available(this)) Ui.add(col, Ui.card(this, Ui.body(this, "Este celular não permite escolher outro assistente.")));
        else Ui.add(col, Ui.card(this, Ui.body(this, held ? "O ELONEXT é o assistente deste celular." : "Com o ELONEXT como assistente, você o chama segurando o botão do celular, e ele abre aplicativos mesmo fora da tela."),
            held ? null : Ui.muted(this, AssistantRole.HOW),
            Ui.actions(this, Ui.button(this, held ? "Mudar assistente" : "Escolher assistente", !held, v -> { if (!AssistantRole.request(this)) toast("Este aparelho não abriu a escolha de assistente."); }))));
        if (android.os.Build.VERSION.SDK_INT >= 33) Ui.add(col, Ui.card(this, Ui.body(this, "Um botão nos ajustes rápidos começa a ouvir sem abrir o aplicativo."),
            Ui.actions(this, Ui.button(this, "Adicionar botão", false, v -> ListenTile.requestAdd(this)))));
        return root[0];
    }

    private View agents() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        col.addView(Ui.body(this, "Você só pede. O coordenador escolhe quem trabalha em cada pedido, e um comando simples vai direto para a execução."));
        List<tech.elonext.ai.agent.Team.Run> runs = core.ai.team.recent(12);
        col.addView(Ui.label(this, "Últimos pedidos"));
        if (runs.isEmpty()) col.addView(Ui.muted(this, "Nenhum desde que o aplicativo abriu."));
        java.text.DateFormat hm = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT);
        for (tech.elonext.ai.agent.Team.Run r : runs) {
            col.addView(Ui.muted(this, hm.format(new java.util.Date(r.time)) + "  " + r.names()));
            for (tech.elonext.ai.agent.Team.Assignment a : r.steps)   // a plan: who did each step and how it ended
                col.addView(Ui.muted(this, "    " + a.role.name + ": " + a.step + (a.status == tech.elonext.neural.api.Outcome.Status.COMPLETED ? "" : " (não concluído" + (a.detail.isEmpty() ? "" : ": " + a.detail) + ")")));
        }
        for (tech.elonext.ai.agent.Team.Kind k : new tech.elonext.ai.agent.Team.Kind[] {tech.elonext.ai.agent.Team.Kind.SPECIALIST, tech.elonext.ai.agent.Team.Kind.SUBAGENT})
            Ui.add(col, Ui.fold(this, k == tech.elonext.ai.agent.Team.Kind.SPECIALIST ? "Especialistas" : "Subagentes", d -> {
                for (tech.elonext.ai.agent.Team.Role r : tech.elonext.ai.agent.Team.Role.values()) if (r.kind == k) {
                    d.addView(Ui.text(this, r.name, 15, Ui.TEXT, false));
                    TextView why = Ui.muted(this, r.purpose);
                    why.setPadding(0, 0, 0, Ui.dp(this, 10));
                    d.addView(why);
                }
            }));
        return root[0];
    }

    private View protection() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        boolean on = OwnerLock.on(core.prefs), can = OwnerLock.available(this);
        StringBuilder which = new StringBuilder();
        for (Navigation.Category c : Navigation.CATEGORIES) for (Navigation.Item i : c.items) if (i.sensitive) which.append(which.length() == 0 ? "" : ", ").append(i.title);
        CheckBox lock = Ui.target(new CheckBox(this));
        lock.setText("Pedir a digital, o rosto ou a senha do celular"); lock.setTextColor(Ui.TEXT); lock.setChecked(on); lock.setEnabled(on || can);
        lock.setOnClickListener(v -> {
            boolean want = lock.isChecked();
            lock.setChecked(!want);   // changes only after the owner is confirmed, both to turn on and to turn off
            OwnerLock.require(this, want ? "Ligar o bloqueio" : "Desligar o bloqueio",
                () -> { core.prefs.edit().putBoolean(OwnerLock.PREF, want).apply(); refresh(); }, this::toast);
        });
        Ui.add(col, Ui.card(this, lock, Ui.muted(this, can
            ? "Protege: " + which + ". A confirmação vale 5 minutos e termina quando você sai do aplicativo."
            : "Este celular está sem bloqueio de tela. Crie uma senha ou digital nos ajustes do Android para usar.")));
        col.addView(Ui.muted(this, "Conversar, dar comandos e desligar o microfone nunca pedem confirmação."));
        return root[0];
    }

    // ------------------------------------------------------------------ Aparência

    private View appearance() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        String themePref = core.prefs.getString("theme", "escuro");
        Ui.add(col, Ui.segmented(this, new String[] {"Escuro", "Claro", "Automático"},
            "claro".equals(themePref) ? "Claro" : "auto".equals(themePref) ? "Automático" : "Escuro",
            pick -> { core.prefs.edit().putString("theme", "Claro".equals(pick) ? "claro" : "Automático".equals(pick) ? "auto" : "escuro").apply(); recreate(); }));
        Switch planetOn = Ui.target(new Switch(this));
        planetOn.setText("Planeta neural 3D"); planetOn.setTextColor(Ui.TEXT); planetOn.setMinHeight(Ui.dp(this, 48));
        planetOn.setChecked(core.prefs.getBoolean("planet", true));
        planetOn.setOnCheckedChangeListener((b, on) -> { core.prefs.edit().putBoolean("planet", on).apply(); recreate(); });
        Ui.add(col, planetOn);
        if (planet != null) {
            tech.elonext.ai.design.PlanetQuality.Profile qp = tech.elonext.ai.design.PlanetQuality.parse(core.prefs.getString("planetQuality", "SMART"));
            col.addView(Ui.muted(this, "Qualidade do planeta"));
            Ui.add(col, Ui.segmented(this, new String[] {"Eco", "Smart", "Ultra", "Gamer"}, tech.elonext.ai.design.PlanetQuality.name(qp), pick -> {
                tech.elonext.ai.design.PlanetQuality.Profile np = tech.elonext.ai.design.PlanetQuality.parse(pick);
                core.prefs.edit().putString("planetQuality", np.name()).apply();
                planet.profile(np);
                refresh();
            }));
            Ui.add(col, Ui.fold(this, "O que muda em cada uma", d -> d.addView(Ui.muted(this, "Eco: quadro fixo a cada mudança de estado. Smart: até 30 quadros por segundo, 15 enquanto o modelo responde. "
                + "Ultra: até 60, 30 enquanto o modelo responde. Gamer: até 24, 12 enquanto o modelo responde, meia resolução. "
                + "Em qualquer perfil o planeta para fora da tela, com a tela desligada ou o app minimizado, e fica fixo com memória sob pressão, "
                + "aparelho quente, economia de bateria ou animações desligadas no Android.\nAgora: " + planet.describePlan()))));
        }
        return root[0];
    }

    // ------------------------------------------------------------------ Desempenho

    private View performance() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        RadioGroup prof = new RadioGroup(this);
        String[][] profiles = {{"AUTO", "Automático"}, {"ECONOMIC", "Econômico"}, {"SMART", "Inteligente"}, {"ADVANCED", "Avançado"}, {"WORK", "Trabalho"}, {"REST", "Descanso"}, {"GAMER", "Gamer"}, {"THERMAL", "Térmico"}};
        for (String[] p : profiles) {
            RadioButton rb = new RadioButton(this);
            rb.setText(p[1]); rb.setTextColor(Ui.TEXT); rb.setTag(p[0]); rb.setMinHeight(Ui.dp(this, 48));
            prof.addView(rb);
            if (core.ai.profile().name().equals(p[0])) rb.setChecked(true);
        }
        prof.setOnCheckedChangeListener((g, id) -> core.setProfile(ResourceGovernor.Profile.valueOf((String) g.findViewById(id).getTag())));
        Ui.add(col, prof);
        Ui.add(col, Ui.fold(this, "O que muda em cada perfil", d -> d.addView(Ui.muted(this, "Trabalho: contexto longo para documentos e sem efeitos. Descanso: só modelos leves e indexação só carregando. Também por voz (\"modo trabalho\", \"volta ao modo automático\") ou numa rotina (\"de segunda a sexta às 9h modo trabalho\"). O calor sempre tem prioridade.\nAgora: " + core.ai.budget()))));

        Ui.add(col, Ui.fold(this, "Jogos", this::gameSettings));
        Ui.add(col, Ui.fold(this, "Aceleração", this::gpuSettings));
        return root[0];
    }

    private void gameSettings(LinearLayout col) {
        GameWatcher games = core.device.games;
        col.addView(Ui.muted(this, games.allowed()
            ? "Acesso ao uso concedido. No perfil Automático, um jogo em primeiro plano (Free Fire, Free Fire MAX, jogos da categoria Jogos do Android ou os da lista abaixo) muda para Gamer: só o modelo leve, 2 threads, sem indexação e escuta leve."
            : "Para detectar o jogo, conceda \"Acesso ao uso\" ao ELONEXT ULTRA na tela do Android. Sem isso, escolha o perfil Gamer à mão. Só o nome do app em primeiro plano é lido."));
        Switch detect = Ui.target(new Switch(this));
        detect.setText("Detectar jogos em primeiro plano"); detect.setTextColor(Ui.TEXT);
        detect.setChecked(games.enabled());
        detect.setOnCheckedChangeListener((b, on) -> core.prefs.edit().putBoolean("game_detect", on).apply());
        Ui.add(col, detect);
        EditText added = Ui.input(this, "Outros jogos (nomes de pacote, separados por vírgula)", false);
        added.setText(core.prefs.getString("games_added", ""));
        EditText excluded = Ui.input(this, "Nunca tratar como jogo (pacotes)", false);
        excluded.setText(core.prefs.getString("games_excluded", ""));
        Ui.add(col, added); Ui.add(col, excluded);
        Ui.add(col, Ui.actions(this,
            Ui.button(this, "Abrir Acesso ao uso", false, v -> {
                try { startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
                catch (android.content.ActivityNotFoundException e) { toast("Este aparelho não abriu a tela de Acesso ao uso."); }
            }),
            Ui.button(this, "Salvar listas", false, v -> {
                core.prefs.edit().putString("games_added", added.getText().toString().trim()).putString("games_excluded", excluded.getText().toString().trim()).apply();
                games.loadLists();
                toast("Listas de jogos salvas.");
            })));

    }

    private void gpuSettings(LinearLayout col) {
        // T45: GPU offload is opt-in; the CPU stays the default and the fallback (governor/GpuOffload).
        Switch gpuOn = Ui.target(new Switch(this));
        boolean gpuBuild = EngineBinary.gpuPath(this) != null;
        gpuOn.setText("Usar a GPU no modelo (experimental)"); gpuOn.setTextColor(Ui.TEXT); gpuOn.setMinHeight(Ui.dp(this, 48));
        gpuOn.setChecked(EngineBinary.gpuOn(this));
        gpuOn.setEnabled(gpuBuild);
        gpuOn.setOnCheckedChangeListener((b, on) -> { EngineBinary.setGpuOn(this, on); if (on) EngineBinary.resetGpu(this); core.ioThread.execute(core.engines::unloadAll); });
        Ui.add(col, gpuOn);
        col.addView(Ui.muted(this, gpuBuild
            ? "Só usa a GPU com o aparelho frio e fora da economia de bateria. Se a GPU falhar ou não for pelo menos 15 % mais rápida que a CPU, o modelo volta para a CPU e fica lá; ligar de novo apaga esse registro."
            : "Esta versão não traz o motor para GPU; o modelo roda na CPU."));
        Switch npuOn = Ui.target(new Switch(this));
        npuOn.setText("Usar a NPU nos modelos de visão (experimental)"); npuOn.setTextColor(Ui.TEXT); npuOn.setMinHeight(Ui.dp(this, 48));
        npuOn.setChecked(EngineBinary.npuOn(this));
        npuOn.setEnabled(EngineBinary.npuAvailable());
        npuOn.setOnCheckedChangeListener((b, on) -> EngineBinary.setNpuOn(this, on));
        Ui.add(col, npuOn);
        col.addView(Ui.muted(this, "Pelo NNAPI do Android, nos modelos abertos depois de ligar. Se o aparelho não aceitar o modelo ou uma execução falhar, ele volta sozinho para a CPU. O ganho ainda não foi medido neste aparelho."));
    }

    // ------------------------------------------------------------------ Personalidade

    private View personality() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        Personality p = core.ai.personality();
        EditText name = Ui.input(this, "Nome do assistente", false); name.setText(p.assistantName);
        EditText treat = Ui.input(this, "Como me chamar (opcional)", false); treat.setText(p.ownerTreatment);
        Ui.add(col, name); Ui.add(col, treat);
        RadioGroup form = choice(new String[] {"Descontraído", "Natural", "Formal"}, p.formality);
        RadioGroup len = choice(new String[] {"Curto", "Médio", "Detalhado"}, p.length);
        RadioGroup hum = choice(new String[] {"Sem humor", "Discreto", "Leve"}, p.humor);
        col.addView(Ui.muted(this, "Tom")); Ui.add(col, form);
        col.addView(Ui.muted(this, "Tamanho das respostas")); Ui.add(col, len);
        col.addView(Ui.muted(this, "Humor")); Ui.add(col, hum);
        Ui.add(col, Ui.actions(this, Ui.button(this, "Salvar personalidade", true, v -> {
            Personality n = Personality.fromMap(p.toMap());
            n.assistantName = name.getText().toString().trim().isEmpty() ? "ELONEXT" : tech.elonext.ai.util.Text.clip(name.getText().toString().trim(), 40);
            n.ownerTreatment = tech.elonext.ai.util.Text.clip(treat.getText().toString().trim(), 40);
            n.formality = selected(form); n.length = selected(len); n.humor = selected(hum);
            core.ai.setPersonality(n);
            toast("Personalidade salva.");
        })));
        // T33: o que mudou pela conversa ("responda mais curto"), com volta ao estilo anterior.
        List<String> changes = core.ai.styleChanges();
        col.addView(Ui.muted(this, changes.isEmpty()
            ? "Você também pode ajustar falando: \"responda mais curto\", \"pode ser mais formal\", \"sem piadas\". Cada pedido muda um passo e pode ser desfeito."
            : "Ajustado pela conversa:\n• " + String.join("\n• ", changes)));
        if (!changes.isEmpty()) Ui.add(col, Ui.actions(this, Ui.button(this, "Desfazer o último ajuste", false, v -> {
            String done = core.ai.undoStyle();
            toast(done == null ? "Não há ajuste para desfazer." : done);
            refresh();
        })));

        return root[0];
    }

    // ------------------------------------------------------------------ Pesquisa online

    // Etapa 53: online lookup, off by default; only the question's words go out, never memories or documents.
    private View online() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        Switch web = Ui.target(new Switch(this));
        web.setText("Oferecer pesquisa na Wikipédia online quando nada offline responder"); web.setTextColor(Ui.TEXT);
        web.setChecked(core.ai.onlineSearch());
        web.setOnCheckedChangeListener((b, on) -> core.ioThread.execute(() -> core.ai.setOnlineSearch(on)));
        Ui.add(col, web);
        col.addView(Ui.muted(this, "Desligada por padrão. Mesmo ligada, cada pesquisa pergunta antes e mostra as palavras que vão sair; só segue com \"pode pesquisar\". Só com internet, só para você (nunca para outros apps), e só as palavras da pergunta saem do aparelho: memórias, documentos e conversas não. A página é conferida antes de ser usada, a resposta cita a fonte e a data, e o trecho fica guardado para responder depois sem internet."));

        return root[0];
    }

    // ------------------------------------------------------------------ Privacidade

    /** Sensors first and never behind a lock; erasing asks for the lock and a confirmation. */
    private View privacy() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        boolean on = core.voice().listening();
        Ui.add(col, Ui.card(this, Ui.label(this, on ? "Microfone ligado" : "Microfone desligado"),
            Ui.body(this, on ? "Estou esperando você chamar. O som é processado no aparelho e não é guardado." : "Nada está sendo ouvido."),
            on ? Ui.actions(this, Ui.button(this, "Desligar o microfone", true, v -> { homeAction(tech.elonext.ai.design.AssistantState.Action.PAUSE); content.postDelayed(this::refresh, 400); })) : null));
        Ui.add(col, Ui.card(this, Ui.label(this, "Permissões"), Ui.body(this, "Você pode rever o que o aplicativo acessa quando quiser."),
            Ui.actions(this, Ui.button(this, "Ver permissões", false, v -> show(PermissionCenter.SCREEN)))));
        col.addView(Ui.label(this, "Apagar"));
        Ui.add(col, Ui.actions(this,
            Ui.danger(this, "Apagar todo o histórico", v -> Ui.confirm(this, "Apagar todo o histórico de conversas",
                "Apaga todas as conversas salvas no aparelho. As memórias aprendidas, a biblioteca e os lembretes continuam. Não dá para desfazer.", "Apagar", () ->
                core.ioThread.execute(() -> { core.ai.clearConversation(); runOnUiThread(() -> { chatView = null; toast("Histórico de conversas apagado (memórias continuam)."); }); })))));

        Ui.add(col, Ui.danger(this, "Apagar todos os meus dados", v -> guarded("Apagar todos os seus dados", () -> Ui.confirm(this, "Apagar todos os meus dados",
            "Apaga conversas, memórias e o histórico delas, documentos da biblioteca, aprendizados, lembretes, os cadastros da sua voz e do seu rosto e as cópias locais cifradas. "
                + "Ficam: modelos instalados, apps conectados, ajustes e a auditoria, que registra este apagamento. Arquivos que você exportou para fora do app não são tocados. Não dá para desfazer.",
            "Apagar tudo", () -> core.aiThread.execute(() -> {
                int n = core.ai.eraseAllPersonalData("dono");
                PlaceWatcher.sync(this, core);   // T64: no place routine left, the location updates stop
                core.voice().clearSpeaker();
                new OwnerFaceStore(this).erase();
                int copies = 0;
                for (File f : core.snapshots.list()) if (f.delete()) copies++;
                final int removed = n, gone = copies;
                runOnUiThread(() -> { chatView = null; toast(removed + " registros e " + gone + " cópias apagados."); refresh(); });
            })))));
        return root[0];
    }

    /** The owner's words for the stage where a phrase was lost. */
    private static String stage(String name) {
        switch (name) {
            case "CAPTURE": return "microfone";
            case "DETECTION": return "detecção de fala";
            case "SPEAKER": return "voz de outra pessoa";
            case "RECOGNITION": return "reconhecimento";
            case "WAKE": return "palavra de ativação";
            case "INTERPRETATION": return "entendimento";
            case "EXECUTION": return "execução";
            default: return "concluídas";
        }
    }

    /** What a plugin may use, by the tool's own description instead of its id. */
    private String tools(List<String> ids) {
        StringBuilder b = new StringBuilder();
        for (String id : ids) {
            String name = id;
            for (tech.elonext.neural.api.ToolSpec t : core.ai.toolSpecs) if (t.id.equals(id)) name = t.description;
            b.append(b.length() == 0 ? "" : "; ").append(name);
        }
        return b.length() == 0 ? "nenhuma ferramenta" : b.toString();
    }

    private static String failures(java.util.Map<String, Long> summary) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<String, Long> e : summary.entrySet())
            if (e.getValue() > 0 && !"OK".equals(e.getKey())) b.append(b.length() == 0 ? "" : " · ").append(stage(e.getKey())).append(' ').append(e.getValue());
        return b.length() == 0 ? "nenhuma registrada" : b.toString();
    }

    private RadioGroup choice(String[] labels, int selected) {
        RadioGroup g = new Flow.Radios(this);
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(labels[i]); rb.setTextColor(Ui.TEXT); rb.setId(View.generateViewId()); rb.setTag(i); rb.setMinHeight(Ui.dp(this, 48));
            g.addView(rb);
            if (i == selected) rb.setChecked(true);
        }
        return g;
    }

    private static int selected(RadioGroup g) {
        View v = g.findViewById(g.getCheckedRadioButtonId());
        return v == null ? 1 : (Integer) v.getTag();
    }

    /** What to do with the picked image: describe it, read it as a document or a chart, or ask a question. */
    private void chooseVisualTask(Uri u) {
        String[] labels = {"Descrever a imagem", "Documento ou tela", "Gráfico ou tabela", "Fazer uma pergunta…"};
        tech.elonext.ai.vision.VisualAssistant.Task[] tasks = {tech.elonext.ai.vision.VisualAssistant.Task.DESCRIBE,
            tech.elonext.ai.vision.VisualAssistant.Task.DOCUMENT, tech.elonext.ai.vision.VisualAssistant.Task.CHART,
            tech.elonext.ai.vision.VisualAssistant.Task.QUESTION};
        Ui.dialog(this).setTitle("Entender imagem")
            .setItems(labels, (d, which) -> {
                if (tasks[which] != tech.elonext.ai.vision.VisualAssistant.Task.QUESTION) { understand(u, tasks[which], null); return; }
                EditText q = Ui.input(this, "Pergunta sobre a imagem", false);
                Ui.dialog(this).setTitle("Pergunta").setView(q)
                    .setPositiveButton("Perguntar", (d2, w2) -> {
                        String text = q.getText().toString().trim();
                        if (text.isEmpty()) toast("Escreva a pergunta.");
                        else understand(u, tech.elonext.ai.vision.VisualAssistant.Task.QUESTION, text);
                    }).setNegativeButton("Cancelar", (d2, w2) -> attachFromChat = false).show();
            }).setNegativeButton("Cancelar", (d, w) -> attachFromChat = false).setOnCancelListener(d -> attachFromChat = false).show();
    }

    private void understand(Uri u, tech.elonext.ai.vision.VisualAssistant.Task task, String question) {
        toast("Analisando a imagem no aparelho…");
        core.ioThread.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                tech.elonext.ai.vision.VisualAssistant.Result r = core.vision().understand(Core.readAll(in, 64 << 20), task, question, null);
                String text = (r.text.isEmpty() ? "Sem resposta." : r.text)
                    + (r.ocrText.isEmpty() ? "" : "\n\nTexto lido (OCR):\n" + r.ocrText) + "\n\n" + r.summary();
                deliver(question == null ? "Imagem" : question, text);
            } catch (Exception e) { toast("Imagem não analisada: " + e.getMessage()); }
        });
    }

    // ------------------------------------------------------------------ results of system pickers

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) { if (req == REQ_ATTACH) attachFromChat = false; if (req == REQ_SCREEN) toast("Captura da tela não autorizada; nada foi lido."); return; }
        if (req == REQ_SCREEN) {   // T42: consent given for this one capture
            startForegroundService(new Intent(this, ScreenCapture.class).putExtra("code", res).putExtra("data", data));
            moveTaskToBack(true);
            return;
        }
        if (req == REQ_ATTACH && data.getData() != null) {
            Uri u = data.getData();
            String type = getContentResolver().getType(u);
            String name = displayName(u);
            bubble(true, "📎 " + name, null);
            if (type != null && type.startsWith("image/")) {
                if (!core.vision().understandingAvailable() && core.vision().ocrModel() == null) { attachFromChat = false; bubble(false, "Para entender imagens, instale o modelo de visão ou o OCR offline em Central › Modelos. Nada foi enviado para fora do aparelho.", null); return; }
                chooseVisualTask(u);
            } else if (type != null && type.startsWith("video/")) {
                onActivityResult(REQ_VIDEO, res, data);
            } else if (type != null && type.startsWith("audio/")) {
                onActivityResult(REQ_AUDIO, res, data);
            } else {
                attachFromChat = false;
                List<Uri> one = new ArrayList<>();
                one.add(u);
                importDocuments(one);
                bubble(false, "Importando \"" + name + "\" para a Biblioteca. Quando terminar, pergunte sobre ele aqui: as respostas citam o documento.", null);
            }
            return;
        }
        if (req == REQ_PACK && data.getData() != null) { new PacksScreen(this, core).importFrom(data.getData()); return; }
        if (req == REQ_DOC) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            importDocuments(uris);
        } else if (req == REQ_MODEL && pendingModelImport != null && data.getData() != null) {
            ModelSpec s = core.engines.spec(pendingModelImport);
            Uri u = data.getData();
            toast("Importando e conferindo SHA-256…");
            core.ioThread.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    core.installer.importLocal(s, in);
                    toast(s.name + " importado e verificado.");
                } catch (Exception e) { toast("Importação recusada: " + e.getMessage()); }
                refresh();
            });
        } else if (req == REQ_READ_IMAGE && data.getData() != null) {
            Uri u = data.getData();
            toast("Lendo a imagem no aparelho…");
            core.ioThread.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    long t0 = System.nanoTime();
                    tech.elonext.ai.vision.OcrPage p = core.vision().readImage(Core.readAll(in, 64 << 20));
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    String text = p.text().isEmpty() ? "Nenhum texto encontrado." : p.text();
                    String meta = p.lines().size() + " linhas · confiança média " + Math.round(100 * p.meanConfidence()) + "% · " + ms + " ms"
                        + (p.uncertainLines().isEmpty() ? "" : " · " + p.uncertainLines().size() + " linhas incertas") + (p.rotation == 0 ? "" : " · página girada " + p.rotation + "° corrigida");
                    runOnUiThread(() -> Ui.info(this, "Texto da imagem", text + "\n\n" + meta));
                } catch (Exception e) { toast("Leitura falhou: " + e.getMessage()); }
            });
        } else if (req == REQ_UNDERSTAND && data.getData() != null) {
            chooseVisualTask(data.getData());
        } else if (req == REQ_ORGANIZE && data.getData() != null) {
            Uri tree = data.getData();
            try { getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
            catch (SecurityException e) { /* the undo then works only while the app keeps this grant */ }
            core.ioThread.execute(() -> {
                try {
                    FolderOrganize.Listing l = FolderOrganize.list(this, tree);
                    tech.elonext.ai.agent.FileOrganizer.Plan plan = tech.elonext.ai.agent.FileOrganizer.plan(l.files, l.folders);
                    StringBuilder preview = new StringBuilder(plan.summary()).append("\n");
                    for (int i = 0; i < Math.min(15, plan.steps.size()); i++) preview.append("\n• ").append(plan.steps.get(i));
                    if (plan.steps.size() > 15) preview.append("\n… e mais ").append(plan.steps.size() - 15);
                    runOnUiThread(() -> {
                        if (plan.steps.isEmpty()) { Ui.info(this, "Organizar pasta", plan.summary()); return; }
                        Ui.confirm(this, "Organizar pasta", preview.toString(), "Organizar", () -> core.ioThread.execute(() -> {
                            try {
                                FolderOrganize.Result r = FolderOrganize.apply(this, tree, l, plan);
                                core.ai.audit.record("organize", "app", "pasta organizada com confirmação: " + r.moved + " movidos, " + r.renamed + " renomeados, " + r.skipped + " mantidos");
                                deliver("Organizar pasta", r.text());
                            } catch (Exception e) { deliver("Organizar pasta", "Não organizei: " + e.getMessage()); }
                            refresh();
                        }));
                    });
                } catch (Exception e) { deliver("Organizar pasta", "Não consegui ler a pasta: " + e.getMessage()); }
            });
        } else if (req == REQ_AUDIO && data.getData() != null) {
            Uri u = data.getData();
            String name = displayName(u);
            toast("Transcrevendo no aparelho…");
            core.ioThread.execute(() -> {
                long t0 = System.nanoTime();
                try (tech.elonext.ai.voice.FileTranscriber.PcmSource src = AudioFileSource.open(this, u)) {
                    java.util.List<tech.elonext.ai.voice.FileTranscriber.Segment> segs = core.voice().transcribeFile(src,
                        (ms, n) -> { if (n % 10 == 0) toast("Transcrevendo: " + (ms / 1000) + " s lidos, " + n + " trechos"); }, () -> isFinishing());
                    String text = tech.elonext.ai.voice.FileTranscriber.toText(segs);
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    if (segs.isEmpty()) { deliver("Transcrição", "Não encontrei fala em \"" + name + "\"."); return; }
                    // Kept in the Library, so it can be searched and cited like any document.
                    core.ai.knowledge.importDocument("transcricao-" + name + ".md", ("# Transcrição de " + name + "\n\n" + text).getBytes(StandardCharsets.UTF_8),
                        "transcrição local", "transcrição", "própria");
                    core.ai.audit.record("voice", "app", "arquivo de áudio transcrito no aparelho: " + segs.size() + " trechos em " + ms + " ms");
                    deliver("Transcrição de " + name, text + "\n\n" + segs.size() + " trechos · " + (ms / 1000) + " s. Guardei na Biblioteca. Para traduzir, diga \"traduz para o inglês:\" e cole o trecho.");
                } catch (Exception e) { deliver("Transcrição", "Não transcrevi: " + e.getMessage()); }
            });
        } else if (req == REQ_VIDEO && data.getData() != null) {
            Uri u = data.getData();
            String name = displayName(u);
            toast("Lendo o vídeo no aparelho…");
            core.ioThread.execute(() -> {
                try {
                    List<String> missing = new ArrayList<>();
                    tech.elonext.ai.vision.VideoStory story = core.vision().readVideo(u, missing, this::toast, this::isFinishing);
                    String without = missing.isEmpty() ? "" : "\n\nFicou de fora: " + String.join("; ", missing) + ".";
                    if (story.isEmpty()) { deliver("Vídeo", "Não consegui ler esse vídeo." + without); return; }
                    // Kept in the Library as text, so later questions about the video are answered from it. The video itself is not copied.
                    core.ai.knowledge.importDocument(name + ".md", story.document(name).getBytes(StandardCharsets.UTF_8), "vídeo lido no aparelho", tech.elonext.ai.vision.VideoStory.TOPIC, "própria");
                    core.ai.audit.record("vision", "app", "vídeo escolhido pelo dono lido no aparelho e guardado como texto na Biblioteca");
                    deliver("Vídeo " + name, story.summary() + without + "\n\nPode perguntar sobre ele, por exemplo: \"o que falam no vídeo?\" ou \"o que aparece no vídeo aos 30 segundos?\".");
                } catch (Exception e) { deliver("Vídeo", "Não consegui ler o vídeo: " + e.getMessage()); }
            });
        } else if (req == REQ_EXPORT && data.getData() != null) {
            Uri u = data.getData();
            core.ioThread.execute(() -> {
                char[] pass = exportPassphrase;
                exportPassphrase = null;
                try (OutputStream out = getContentResolver().openOutputStream(u)) {
                    byte[] json = new tech.elonext.ai.memory.Backup(core.ai).exportJson().getBytes(StandardCharsets.UTF_8);
                    out.write(pass == null ? json : tech.elonext.ai.security.SealedBox.seal(json, pass));
                    core.ai.audit.record("memory", "app", "memórias exportadas para arquivo escolhido pelo proprietário" + (pass == null ? " (sem criptografia)" : " (AES-256-GCM com senha)"));
                    toast(pass == null ? "Cópia exportada. O arquivo não é criptografado: guarde-o em local seguro."
                        : "Cópia exportada e criptografada. Sem a senha o arquivo não pode ser aberto, nem por nós.");
                } catch (Exception e) { toast("Exportação falhou: " + e.getMessage()); }
                finally { if (pass != null) java.util.Arrays.fill(pass, '\0'); }
            });
        } else if (req == REQ_SAVE_DOC && data.getData() != null) {
            Uri u = data.getData();
            byte[] bytes = pendingDocBytes;
            pendingDocBytes = null;
            if (bytes == null) return;
            core.ioThread.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(u)) {
                    out.write(bytes);
                    core.ai.audit.record("document", "app", "relatório salvo em arquivo escolhido pelo proprietário (" + bytes.length + " bytes)");
                    toast("Arquivo salvo.");
                } catch (Exception e) { toast("Não salvei o arquivo: " + e.getMessage()); }
            });
        } else if (req == REQ_SKILLS_IN && data.getData() != null) {
            Uri u = data.getData();
            core.aiThread.execute(() -> {
                String said;
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    said = core.ai.importSkills(new String(Core.readAll(in, tech.elonext.ai.agent.Skills.MAX_FILE), java.nio.charset.StandardCharsets.UTF_8));
                } catch (Exception e) { said = "Não importei: " + e.getMessage(); }
                String text = said;
                runOnUiThread(() -> { if (isDestroyed()) return; Ui.info(this, "Importar", text); show(SkillsScreen.SCREEN); });
            });
        } else if (req == REQ_PLUGIN && data.getData() != null) {
            Uri u = data.getData();
            core.ioThread.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    tech.elonext.ai.agent.Plugins.Plugin p = core.ai.plugins.install(new String(Core.readAll(in, 256 << 10), StandardCharsets.UTF_8));
                    toast("Plugin " + p.name + " " + p.version + " instalado (" + (p.state == tech.elonext.ai.agent.Plugins.State.ENABLED ? "ativo" : "desativado: ative em Central › Integrações") + ").");
                } catch (IllegalArgumentException e) { toast("Plugin recusado: " + e.getMessage()); }
                catch (Exception e) { toast("Plugin não instalado: " + e.getMessage()); }
                refresh();
            });
        } else if (req == REQ_IMPORT_MEM && data.getData() != null) {
            Uri u = data.getData();
            core.ioThread.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    byte[] bytes = Core.readAll(in, 32 << 20);
                    if (!tech.elonext.ai.security.SealedBox.isSealed(bytes)) { importMemories(bytes); return; }
                    runOnUiThread(() -> askPassphrase(false, pass -> core.ioThread.execute(() -> {
                        try { importMemories(tech.elonext.ai.security.SealedBox.open(bytes, pass)); }
                        catch (tech.elonext.ai.security.SealedBox.BadPassphraseOrTampered e) { toast("Senha errada ou arquivo alterado: nada foi importado."); }
                        catch (Exception e) { toast("Importação falhou: " + e.getMessage()); }
                        finally { java.util.Arrays.fill(pass, '\0'); }
                    })));
                } catch (Exception e) { toast("Importação falhou: " + e.getMessage()); }
            });
        }
    }

    /** Passphrase held only between the dialog and the file picker's answer, then wiped. */
    private char[] exportPassphrase;

    private void importMemories(byte[] json) {
        try {
            tech.elonext.ai.memory.Backup.Result r = new tech.elonext.ai.memory.Backup(core.ai).restore(new String(json, StandardCharsets.UTF_8));
            core.ai.audit.record("memory", "app", "cópia restaurada: " + r.added + " itens novos, " + r.kept + " mantidos");
            Reminders.schedule(this);
            RoutineRunner.schedule(this, core);
            toast(r.added == 0 && r.kept == 0 ? "Tudo o que está na cópia já estava aqui." : r.added + " itens restaurados."
                + (r.kept == 0 ? "" : " " + r.kept + (r.kept == 1 ? " memória atual é diferente da cópia e foi mantida." : " memórias atuais são diferentes da cópia e foram mantidas.")));
        } catch (Exception e) { toast("Importação falhou: " + e.getMessage()); }
        refresh();
    }

    /**
     * Asks for a passphrase (twice when exporting). Exporting with both fields empty means an unencrypted file,
     * said plainly; a short or mismatched passphrase is refused. The callback gets null for "no encryption".
     */
    private void askPassphrase(boolean export, java.util.function.Consumer<char[]> then) {
        LinearLayout box = Ui.column(this);
        EditText a = Ui.input(this, "Senha (mínimo 8 caracteres)", false), b = Ui.input(this, "Repita a senha", false);
        for (EditText e : new EditText[] {a, b}) e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(Ui.muted(this, export ? "O arquivo será cifrado com AES-256-GCM. Sem a senha ninguém o abre, nem você: não há recuperação. Deixe vazio para exportar sem criptografia."
            : "Este arquivo está cifrado. Digite a senha usada na exportação."));
        box.addView(a);
        if (export) box.addView(b);
        Ui.dialog(this).setTitle(export ? "Proteger a exportação" : "Abrir arquivo cifrado").setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar", (d, w) -> {
                String p1 = a.getText().toString(), p2 = b.getText().toString();
                if (export && p1.isEmpty() && p2.isEmpty()) { then.accept(null); return; }
                if (export && !p1.equals(p2)) { toast("As senhas não conferem."); return; }
                if (p1.length() < 8) { toast("A senha precisa de pelo menos 8 caracteres."); return; }
                then.accept(p1.toCharArray());
            }).show();
    }

    private CoreView chatCore, voiceCore;
    private volatile float taskProgress = Float.NaN;   // NaN: no task running

    /** Same state on the fallback ring and on the planet. */
    private void coreTo(CoreView.State s) {
        if (chatCore != null) chatCore.set(s);
        if (planet != null) planet.state(planetState(s));
    }

    static tech.elonext.ai.design.PlanetMotion.State planetState(CoreView.State s) {
        switch (s) {
            case LISTENING: return tech.elonext.ai.design.PlanetMotion.State.OUVINDO;
            case THINKING: return tech.elonext.ai.design.PlanetMotion.State.PROCESSANDO;
            case SPEAKING: return tech.elonext.ai.design.PlanetMotion.State.FALANDO;
            case ERROR: return tech.elonext.ai.design.PlanetMotion.State.ERRO;
            default: return tech.elonext.ai.design.PlanetMotion.State.REPOUSO;
        }
    }

    /** Real progress of a model download: shown as BAIXANDO_MODELO when the planet is idle. */
    private void task(float fraction) {
        taskProgress = fraction;
        runOnUiThread(this::maybeShowTask);
    }

    private void taskEnd(boolean ok) {
        taskProgress = Float.NaN;
        runOnUiThread(() -> {
            if (planet == null || busy) return;
            if (planet.state() == tech.elonext.ai.design.PlanetMotion.State.BAIXANDO_MODELO)
                planet.state(ok ? tech.elonext.ai.design.PlanetMotion.State.CONCLUIDO : tech.elonext.ai.design.PlanetMotion.State.ERRO);
        });
    }

    private void maybeShowTask() {
        float p = taskProgress;
        if (planet == null || busy || Float.isNaN(p)) return;
        tech.elonext.ai.design.PlanetMotion.State st = planet.state();
        if (st == tech.elonext.ai.design.PlanetMotion.State.REPOUSO || st == tech.elonext.ai.design.PlanetMotion.State.CONCLUIDO)
            planet.state(tech.elonext.ai.design.PlanetMotion.State.BAIXANDO_MODELO);
        if (planet.state() == tech.elonext.ai.design.PlanetMotion.State.BAIXANDO_MODELO) planet.progress(p);
    }

    /** The planet state for a voice-stack state text: the named stage when known, else the core's coarse state. */
    static tech.elonext.ai.design.PlanetMotion.State voicePlanet(String st) {
        tech.elonext.ai.design.PlanetMotion.State s = tech.elonext.ai.design.PlanetMotion.State.ofStage(st);
        return s != null ? s : planetState(coreState(st));
    }

    /** Maps the voice pipeline's real state names to the core's states; unknown text leaves it idle. */
    static CoreView.State coreState(String st) {
        String t = st.toLowerCase(java.util.Locale.ROOT);
        if (t.contains("falando")) return CoreView.State.SPEAKING;
        if (t.contains("pensando")) return CoreView.State.THINKING;
        if (t.contains("erro") || t.contains("falhou")) return CoreView.State.ERROR;
        if (t.contains("ouvindo") || t.contains("escutando") || t.contains("conversa aberta")) return CoreView.State.LISTENING;
        return CoreView.State.IDLE;
    }
}
