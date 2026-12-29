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
import android.widget.ImageView;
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
    private LinearLayout headerEnd, tabs;
    private View back;
    private TextView heading;
    private HomeScreen home;
    VoiceScreen voiceMode;
    private AgendaScreen agenda;
    private FrameLayout overlay;
    private GhostCapsule capsule;
    /** Under the header: the question that waits for a yes, wherever the owner is. */
    private FrameLayout asking;
    private Response pending;
    private boolean gaming, online = true;
    /** Ajustes › Movimento reduzido: the app's own switch, besides the one of Android. */
    static final String CALM = "reduce_motion";
    /** The one character of the app: it moves between the home and the voice screen, never two at once. */
    RobotView robot;
    private final tech.elonext.ai.design.RobotDirector director = new tech.elonext.ai.design.RobotDirector();
    /** Screens behind the one shown, nearest first. */
    private final java.util.ArrayDeque<String> trail = new java.util.ArrayDeque<>();
    private final Map<String, Integer> scrolls = new java.util.HashMap<>();
    private String current = "";
    private String pendingModelImport;
    private SpeechRecognizer recognizer;
    private static final String PHONE_EARS = "phone_ears_allowed";

    // Chat state survives screen switches.
    private View chatView;
    private LinearLayout chatList;
    private ScrollView chatScroll;
    private Composer composer;
    private TextView chatStage;
    private String draft = "";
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
            boolean typing = Build.VERSION.SDK_INT >= 30 ? in.isVisible(android.view.WindowInsets.Type.ime()) : b > Ui.dp(this, 120);
            if (typing != keyboard) { keyboard = typing; v.post(() -> { showTabs(); sync(); }); }
            return in;
        });
        LinearLayout root = Ui.stack(this);
        root.setBackgroundColor(Ui.BG);
        overlay.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header: the name at home; inside, the way back, where you are and what this screen can do.
        LinearLayout header = Ui.ruled(Ui.row(this));
        int m = Ui.margin(this);
        header.setPadding(m, Ui.dp(this, 4), m - Ui.dp(this, 12), Ui.dp(this, 5));
        header.setMinimumHeight(Ui.dp(this, 60));
        back = Ui.plainIcon(this, R.drawable.ic_back, "Voltar", v -> goBack());
        ((ImageView) back).setImageTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        bp.setMarginStart(-Ui.dp(this, 16));
        header.addView(back, bp);
        heading = Ui.title(this, "");
        heading.setPadding(0, 0, 0, 0);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        headerEnd = Ui.row(this);
        capsule = new GhostCapsule(this, this::still);
        capsule.setOnClickListener(v -> capsuleTapped());
        header.addView(capsule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        header.addView(headerEnd);
        root.addView(header, Ui.full());
        asking = new FrameLayout(this);
        asking.setPadding(m, 0, m, 0);
        root.addView(asking, Ui.full());

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        tabs = Ui.tabBar(this);
        root.addView(tabs, Ui.full());
        setContentView(overlay);

        robot = new RobotView(this, this::still);
        core.voice().setView(ears);
        if (saved != null) {
            draft = saved.getString("draft", "");
            for (String t : saved.getStringArray("trail") == null ? new String[0] : saved.getStringArray("trail")) trail.addLast(t);
        }

        String kept = saved == null ? null : saved.getString("shown");
        String first = kept != null ? kept : screenFor(getIntent());
        show(Navigation.HOME.equals(first) && !core.prefs.getBoolean("setup_done", false) ? Navigation.SETUP : first);
        if (saved == null) runRoutineFrom(getIntent());
        screenResultFrom(getIntent());
        if (saved == null) approvalFrom(getIntent());
        arrived();
        core.ioThread.execute(() -> { core.ai.memory.consolidate(); core.indexPending(); Reminders.schedule(this); });
    }

    /** A new theme or font size builds everything again: the owner stays where they were, with what they had written. */
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("shown", current);
        out.putStringArray("trail", trail.toArray(new String[0]));
        out.putString("draft", composer == null ? draft : composer.field.getText().toString());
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
        core.nexus.opened();
        VoiceService.back(this);     // the listening the owner had left on, if Android ended it meanwhile
        // T64: the core asks for location only when the owner saves a place or creates a place routine; the dialog needs this screen.
        PlaceWatcher.asker = () -> runOnUiThread(this::askLocation);
        if (java.util.Arrays.asList("Assistente do Android", PermissionCenter.SCREEN, Navigation.AGENDA, Navigation.TASKS, Navigation.MUSIC).contains(current)) refresh();
        motionChanged();   // the power saver or the animation scale may have changed meanwhile
        face();
        twoOfUs();
    }

    /** An older ELONEXT beside this one keeps the microphone and cannot be asked to pause. Said once for each version of it. */
    private void twoOfUs() {
        long other = OtherEdition.version(this);
        if (!OtherEdition.disputes(this) || Navigation.SETUP.equals(current) || core.prefs.getLong("two_of_us", -1) == other) return;
        core.prefs.edit().putLong("two_of_us", other).apply();
        String name = OtherEdition.label();
        Ui.dialog(this).setTitle("Há dois ELONEXT neste celular")
            .setMessage("O Android entrega o microfone a um aplicativo de cada vez. Com os dois ouvindo, um deles pode não responder.\n\nDesligue a escuta do " + name + ", ou desinstale o que você não usa. Desinstalar apaga os dados daquele aplicativo.")
            .setPositiveButton("Abrir o " + name, (d, w) -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(OtherEdition.name(getPackageName()));
                if (i != null) startActivity(i);
            }).setNegativeButton("Agora não", null).show();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (home != null) home.fit();
        if (voiceMode != null) voiceMode.fit();
    }

    @Override protected void onPause() { visible = false; PlaceWatcher.asker = null; super.onPause(); }

    @Override protected void onDestroy() {
        // The voice stack lives in the process; the views given to it hold this Activity. Leaving them set leaked every
        // Activity recreated by a theme change (0.6.0 audit).
        core.voice().setView(null);
        if (recognizer != null) recognizer.destroy();
        if (robot != null) { robot.close(); capsule.close(); }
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
        if ("lembretes".equals(s)) return Navigation.TASKS;
        if ("voz".equals(s)) return Navigation.VOICE;
        if ("atualizacoes".equals(s)) return Updates.SCREEN;
        if ("integracoes".equals(s)) return "Integrações";
        return "conversa".equals(s) ? Navigation.CHAT : Navigation.HOME;
    }

    void show(String name) {
        String asked = Navigation.resolve(name);
        final String screen = AppEdition.shows(asked) ? asked : Navigation.backFrom(asked);
        Navigation.Item item = Navigation.find(screen);
        boolean same = screen.equals(current);
        if (item != null && item.sensitive && !same) {
            guarded("Abrir " + item.title, () -> open(screen, false), () -> { if (current.isEmpty()) open(Navigation.HOME, false); });   // refused on the way in: never an empty screen
            return;
        }
        open(screen, same);
    }

    private void open(String screen, boolean same) {
        View old = scroller(content.getChildAt(0));
        if (old != null) scrolls.put(current, old.getScrollY());
        boolean returning = screen.equals(trail.peek());
        if (!same) {
            if (Navigation.TABS.contains(screen)) trail.clear();
            else if (trail.contains(screen)) { while (!trail.pop().equals(screen)) { /* up to it */ } }
            else if (!current.isEmpty()) trail.push(current);   // the setup too: "back" returns to the step it was left at
            if (Navigation.VOICE.equals(current)) leaveVoice();
        }
        current = screen;
        boolean atHome = Navigation.HOME.equals(screen);
        Navigation.Item item = Navigation.find(screen);
        // A locked screen does not stay readable in the list of recent apps.
        getWindow().setFlags(item != null && item.sensitive && OwnerLock.on(core.prefs) ? WindowManager.LayoutParams.FLAG_SECURE : 0, WindowManager.LayoutParams.FLAG_SECURE);
        back.setVisibility(Navigation.TABS.contains(screen) || Navigation.SETUP.equals(screen) && trail.isEmpty() ? View.GONE : View.VISIBLE);
        heading.setText(atHome ? "" : Navigation.CHAT.equals(screen) ? "Conversa com " + core.assistantName() : item == null || Navigation.SETUP.equals(screen) && !core.prefs.getBoolean("setup_done", false) ? screen : item.title);
        heading.setContentDescription(atHome ? "ELONEXT" : null);
        heading.setCompoundDrawablesRelativeWithIntrinsicBounds(!atHome ? 0 : Ui.theme.dark ? R.drawable.wordmark : R.drawable.wordmark_light, 0, 0, 0);
        headerEnd.removeAllViews();
        View v = build(screen);
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        content.removeAllViews();
        content.addView(v);
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() == 1 && ((ScrollView) v).getChildAt(0) instanceof LinearLayout) Ui.breathe((LinearLayout) ((ScrollView) v).getChildAt(0));
        showTabs();
        asking();
        face();
        Integer y = same || returning ? scrolls.get(screen) : null;
        View now = scroller(v);
        if (y != null && now != null) now.post(() -> now.scrollTo(0, y));
        if (!same) {
            hideKeyboard();
            if (!still()) Ui.enter(v, tech.elonext.ai.design.Motion.NAV);
        }
    }

    private static View scroller(View v) {
        if (v instanceof ScrollView) return v;
        if (v instanceof LinearLayout) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (((ViewGroup) v).getChildAt(i) instanceof ScrollView) return ((ViewGroup) v).getChildAt(i);
        return null;
    }

    /** An action of the screen being built, at the end of the header. */
    private void headerAction(int icon, String name, View.OnClickListener l) {
        headerEnd.addView(Ui.plainIcon(this, icon, name, l), new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
    }

    private boolean keyboard;

    /** Four tabs, out of the way while writing and during the first setup. */
    private void showTabs() {
        tabs.setVisibility(keyboard || Navigation.SETUP.equals(current) ? View.GONE : View.VISIBLE);
        String from = trail.peekLast();
        // Permissions and models live in two tabs: the one it was opened from stays lit.
        boolean there = false;
        if (from != null) for (Navigation.Section s : Navigation.of(from)) for (Navigation.Item i : s.items) there |= i.screen.equals(current);
        Ui.selectTab(tabs, there && Navigation.TABS.contains(from) ? from : Navigation.tabOf(current));
    }

    private View build(String screen) {
        if (Navigation.isHub(screen) || Navigation.MODULES.equals(screen) || Navigation.SETTINGS.equals(screen)) return HubScreen.build(this, core, screen);
        switch (screen) {
            case Navigation.HOME: headerAction(R.drawable.ic_settings, Navigation.SETTINGS, v -> show(Navigation.SETTINGS)); return home();
            case Navigation.VOICE: return voiceMode();
            case Navigation.SETUP: return new SetupFlow(this).view();
            case Navigation.APPS: return AppsScreen.build(this, core);
            case Navigation.AGENDA:
                headerAction(R.drawable.ic_calendar, "Abrir o calendário do celular", v -> openCalendar());
                if (agenda == null) agenda = new AgendaScreen(this, core);
                return agenda.build();
            case Navigation.MUSIC: return MusicScreen.build(this);
            case Navigation.TASKS: headerAction(R.drawable.ic_add, "Criar", v -> TasksScreen.create(this, core)); return TasksScreen.build(this, core);
            case Navigation.ABOUT: return HubScreen.about(this);
            case Updates.SCREEN: return Updates.build(this, core);
            case Navigation.GHOST: return GhostScreen.build(this, core);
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
            case Navigation.MEMORY: headerAction(R.drawable.ic_download, "Exportar ou importar", v -> show("Cópias")); return memories();
            case "Aprendizado": return learning();
            case "Minha voz": return ownVoice();
            case OwnerFaceScreen.SCREEN: return OwnerFaceScreen.build(this, core);
            case HomeDevicesScreen.SCREEN: return HomeDevicesScreen.build(this, core);
            case SkillsScreen.SCREEN: return SkillsScreen.build(this, core);
            case "Imagens": return images();
            case "Rotinas": return routines();
            case "Privacidade": return privacy();
            case PermissionCenter.SCREEN: return PermissionCenter.build(this, core);
            case "Proteção": return protection();
            case "Integrações": return integrations();
            case "Aparência": return appearance();
            case "Cópias": return backups();
            default:
                headerAction(R.drawable.ic_history, "Conversas anteriores", v -> conversations());
                headerAction(R.drawable.ic_add, "Nova conversa", v -> newConversation());
                return chat();
        }
    }

    private void openCalendar() {
        try { startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (android.content.ActivityNotFoundException | SecurityException e) { toast("Nenhum aplicativo de calendário respondeu."); }
    }

    String assistantName() { return core.assistantName(); }

    void later(Runnable r, long ms) { content.postDelayed(() -> { if (!isDestroyed()) r.run(); }, ms); }

    private void goBack() {
        if (Navigation.MEMORY.equals(current) && memoryList) { memoryList = false; memoryFilter = null; refresh(); return; }
        String to = trail.isEmpty() ? Navigation.backFrom(current) : trail.peek();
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

    /** What went wrong last, in the owner's words, while it is on the screen. */
    private String problem;
    /** What is being heard and answered in the voice screen. */
    private String heard = "", reply = "";
    /** The phone's own recognizer is open: null, "ouvindo" or "reconhecendo". */
    private String phoneEars;

    private View home() {
        if (home == null) home = new HomeScreen(this);
        home.mount(robot, core.ai.personality().ownerTreatment);
        return home.view;
    }

    private View voiceMode() {
        if (voiceMode == null) voiceMode = new VoiceScreen(this);
        voiceMode.mount(robot);
        voiceMode.words(heard, reply);
        return voiceMode.view;
    }

    /** The one fact behind the character: writing, the phone's recognizer or the voice engine, whichever is at work. */
    private tech.elonext.ai.design.AssistantState now() {
        if (busy) return tech.elonext.ai.design.AssistantState.ofStage(stageName);
        if (phoneEars != null) return "ouvindo".equals(phoneEars) ? tech.elonext.ai.design.AssistantState.ESCUTANDO : tech.elonext.ai.design.AssistantState.INTERPRETANDO;
        VoiceStack v = core.voice();
        if (v.muted() && !v.speaking()) return tech.elonext.ai.design.AssistantState.PAUSADO;
        tech.elonext.ai.design.AssistantState st = tech.elonext.ai.design.AssistantState.of(v.state().name(), v.sessionOpen(), v.stage());
        // "Listening" only once audio is really coming in.
        return st == tech.elonext.ai.design.AssistantState.ESCUTANDO && !v.listening() ? tech.elonext.ai.design.AssistantState.INICIALIZANDO : st;
    }

    private final Runnable settle = this::face;

    /** Puts the real state on the character and on the words beside it. Safe to call as often as something changes. */
    private void face() {
        if (robot == null || isDestroyed()) return;
        long t = android.os.SystemClock.uptimeMillis();
        tech.elonext.ai.design.AssistantState st = now();
        boolean muted = !core.voice().spokenAnswers();
        director.muted(muted);
        director.live(st);
        tech.elonext.ai.design.RobotState s = director.shown(t);
        robot.show(s, director.serial(), muted);
        capsule(s, muted);
        long wait = director.pending(t);
        content.removeCallbacks(settle);
        if (wait > 0) content.postDelayed(settle, wait);
        if (Navigation.VOICE.equals(current) && voiceMode != null) voiceMode.status(s, muted, problem);
        if (!Navigation.HOME.equals(current) || home == null) return;
        if (s == tech.elonext.ai.design.RobotState.ERROR) { home.status(s, problem == null ? s.detail : problem); return; }
        if (s != tech.elonext.ai.design.RobotState.IDLE && s != tech.elonext.ai.design.RobotState.SILENT) { home.status(s, s.oneShot() ? s.detail : st.text); return; }
        String lead = st == tech.elonext.ai.design.AssistantState.AGUARDANDO ? "Pronto. É só chamar" : st == tech.elonext.ai.design.AssistantState.PAUSADO ? "Escuta em pausa" : "";
        if (home.idle()) home.status(s, join(lead, muted ? "som desligado" : ""));
        core.ioThread.execute(() -> {   // measured off the main thread
            String m = tech.elonext.ai.design.AssistantState.mode(core.ai.budget().effective, core.ai.onlineSearch() && core.online());
            runOnUiThread(() -> { if (home != null && robot.state() == s) home.status(s, join(lead, m, muted ? "som desligado" : "")); });
        });
    }

    /** The capsule says the same fact in two words. The network and the game are read off the main thread, and only at rest. */
    private void capsule(tech.elonext.ai.design.RobotState s, boolean muted) {
        capsule.setVisibility(core.prefs.getBoolean(GhostScreen.PREF, true) && !Navigation.VOICE.equals(current) && !Navigation.SETUP.equals(current) ? View.VISIBLE : View.GONE);
        capsule.show(tech.elonext.ai.design.GhostState.of(s, muted, gaming, online), director.serial(), !Navigation.HOME.equals(current));
        if (s != tech.elonext.ai.design.RobotState.IDLE && s != tech.elonext.ai.design.RobotState.SILENT) return;
        core.ioThread.execute(() -> {
            boolean play = core.ai.budget().effective == ResourceGovernor.Profile.GAMER, net = core.online();
            runOnUiThread(() -> { if (play != gaming || net != online) { gaming = play; online = net; if (!isDestroyed()) face(); } });
        });
    }

    /** What the capsule is saying now, for the screen that explains it. */
    tech.elonext.ai.design.GhostState ghost() {
        boolean muted = !core.voice().spokenAnswers();
        return tech.elonext.ai.design.GhostState.of(director.shown(android.os.SystemClock.uptimeMillis()), muted, gaming, online);
    }

    private void capsuleTapped() {
        if (pending != null || busy) { show(Navigation.CHAT); return; }
        if (now().robot == tech.elonext.ai.design.RobotState.IDLE) talk(true); else show(Navigation.VOICE);
    }

    /** The capsule grown for a question: what will be done, to whom, and the two answers. In the conversation it is already there. */
    private void asking() {
        boolean was = asking.getChildCount() > 0;
        asking.removeAllViews();
        if (pending == null || Navigation.CHAT.equals(current)) return;
        LinearLayout card = Ui.stack(this), head = Ui.row(this), words = Ui.stack(this);
        card.setBackground(GhostCapsule.shell(this, tech.elonext.ai.design.GhostState.CONFIRM, 22));
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        RobotFace bot = new RobotFace(this, this::still);
        bot.show(tech.elonext.ai.design.RobotState.ATTENTION, 1);
        head.setGravity(Gravity.TOP);
        head.addView(bot, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        words.setPadding(Ui.dp(this, 12), 0, 0, 0);
        words.addView(Ui.text(this, "Confirmar", 15, tech.elonext.ai.design.Palette.IVORY, true));
        words.addView(Ui.text(this, Text.clip(pending.text, 240), 14, tech.elonext.ai.design.Palette.ASH, false));
        head.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(head);
        Button yes = Ui.primary(this, "Confirmar", v -> answerPending("confirmo")), no = Ui.secondary(this, "Cancelar", v -> answerPending("cancela"));
        yes.setBackground(Ui.pressable(this, tech.elonext.ai.design.Palette.ORANGE, 0)); yes.setTextColor(tech.elonext.ai.design.Palette.ON_ORANGE);
        no.setBackground(Ui.pressable(this, 0xFF222D27, 0xFF445149)); no.setTextColor(tech.elonext.ai.design.Palette.IVORY);
        card.addView(Ui.actions(this, yes, no));
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        asking.addView(card, lp);
        if (!was && !still()) Ui.enter(card, tech.elonext.ai.design.Motion.PANEL);
    }

    private void answerPending(String word) {
        if (busy) return;
        if (chatView == null) chat();
        ask(word);
    }

    static boolean waits(Response r) { return r != null && r.route == Response.Route.CLARIFY && r.text.contains("\"confirmo\""); }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) if (!p.isEmpty()) b.append(b.length() == 0 ? "" : " · ").append(p);
        return b.length() == 0 ? "Disponível" : b.toString();
    }

    /** A request ended: the character says how, once, and rests on it for a while. */
    private void ended(Response r) {
        tech.elonext.ai.design.RobotState o = tech.elonext.ai.design.RobotState.outcome(r);
        pending = waits(r) ? r : null;
        ended(o, o == tech.elonext.ai.design.RobotState.ERROR ? Text.clip(r.text, 120) : null);
        asking();
    }

    private void ended(tech.elonext.ai.design.RobotState o, String why) {
        problem = why;
        director.outcome(o, android.os.SystemClock.uptimeMillis());
        face();
        int event = director.serial();
        later(() -> { if (director.serial() == event) { director.clear(); problem = null; pending = null; asking(); face(); } },
            o == tech.elonext.ai.design.RobotState.ATTENTION ? 120_000 : o == tech.elonext.ai.design.RobotState.SUCCESS ? 5_000 : 12_000);
    }

    private TextView spokenAnswer;
    private TextView[] spokenMeta;

    /** Everything the voice engine reports, for whichever screen is open. One listener for the life of this screen. */
    private final VoiceStack.View ears = new VoiceStack.View() {
        @Override public void onState(String st) { runOnUiThread(() -> { if (voiceState != null && "Voz".equals(current)) voiceState.setText(st); face(); }); }
        @Override public void onLevel(double db, boolean speech) { heardLevel((float) ((db + 55) / 40) * (speech ? 1f : 0.35f)); }
        @Override public void onSpeakLevel(float rms) { heardLevel(rms * 4); }
        @Override public void onStage(String s) { runOnUiThread(MainActivity.this::face); }
        @Override public void onHearing(String stable, String tentative) { runOnUiThread(() -> words((stable + " " + tentative).trim() + "…", "")); }
        @Override public void onUser(String t) { runOnUiThread(() -> {
            words(t, "");
            pending = null; asking();
            if (chatList == null) return;
            closeConfirmation();
            bubble(true, t, null);
            spokenMeta = new TextView[1];
            spokenAnswer = bubble(false, "…", spokenMeta);
        }); }
        @Override public void onPartialAnswer(String t) { runOnUiThread(() -> { words(heard, t); if (spokenAnswer != null) spokenAnswer.setText(t); }); }
        @Override public void onAnswer(Response r) { runOnUiThread(() -> {
            words(heard, r.text);
            if (spokenAnswer != null && spokenAnswer.isAttachedToWindow() || spokenAnswer != null && chatView.getParent() == null) finish(spokenAnswer, spokenMeta, r);
            spokenAnswer = null;
            ended(r);
        }); }
        @Override public void onError(String m) {
            runOnUiThread(() -> { spokenAnswer = null; ended(tech.elonext.ai.design.RobotState.ERROR, m); });
            toast(m);
        }
    };

    private void heardLevel(float v) { robot.level(v); capsule.level(v); }

    private void words(String said, String answered) {
        heard = said; reply = answered;
        if (voiceMode != null) voiceMode.words(said, answered);
    }

    // ------------------------------------------------------------------ Modo de voz

    /** Opens the voice screen and starts to listen, with the own recognizer or the phone's. */
    void talk(boolean open) {
        if (busy) { toast("Espere a resposta terminar ou toque em Parar."); return; }
        if (open && !Navigation.VOICE.equals(current)) { words("", ""); show(Navigation.VOICE); }
        problem = null; director.clear();
        if (!hasMic()) { withMic(() -> talk(false)); face(); return; }
        words("", "");
        if (core.voice().recognitionInstalled()) VoiceService.start(this, true);
        else phoneRecognizer();
        face();
    }

    void micTapped() {
        if (busy) { stopAnswer(); return; }
        if (phoneEars != null) { recognizer.cancel(); phoneEars = null; face(); return; }
        tech.elonext.ai.design.AssistantState st = now();
        switch (st.robot) {
            case LISTENING: core.voice().endSession(); break;
            case THINKING: case EXECUTING: case RESPONDING: core.voice().interrupt(); break;
            default: talk(false);
        }
    }

    void endVoice() { leaveVoice(); goBack(); }

    /** The microphone opened for this screen does not stay open behind another one. */
    private void leaveVoice() {
        if (phoneEars != null) { recognizer.cancel(); phoneEars = null; }
        if (core.voice().sessionOpen()) core.voice().endSession();
    }

    void toggleSound() { sound(!core.voice().spokenAnswers()); }

    /** The owner's own preference; it changes no volume, and turning it off ends what is being said now. */
    void sound(boolean on) {
        core.prefs.edit().putBoolean("voice_speak", on).apply();
        if (!on) core.voice().hush();
        core.voice().soundChanged();
        if (Navigation.SETTINGS.equals(current)) later(this::refresh, tech.elonext.ai.design.Motion.STATE);
        face();
    }

    boolean busy() { return busy; }
    void stopAnswer() { core.ai.cancel(); }

    /** Written at home: it goes on in the conversation. */
    void askInChat(String text) { show(Navigation.CHAT); ask(text); }

    /** Pausing, ending and activating, from the screens that manage the listening. */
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
        withMic(() -> {
            if (!core.voice().recognitionInstalled()) show(Navigation.SETUP);
            else if (core.voice().pausedByOwner()) core.voice().resume();
            else { VoiceService.start(this, false); Launcher.offer(this, core.prefs); }
        });
    }

    boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    /** What is missing for own offline voice: detector, the best recognizer and the voice, each with what it depends on. */
    List<ModelSpec> voiceParts() {
        List<String> ids = new ArrayList<>();
        if (!core.voice().recognitionInstalled()) { ids.add(VoiceStack.VAD); ids.add(core.voice().recognizers().get(0)); }
        if (!core.voice().speechInstalled()) ids.add(VoiceStack.TTS_ORDER.get(1));   // the first comes only inside the app
        return ids.isEmpty() ? Collections.emptyList() : ModelPacks.missing(ModelPacks.withDependencies(core.catalog, ids), this::isInstalled);
    }

    /** The set that fits this device now, minus what is installed (ModelPacks.recommended). */
    List<ModelSpec> recommendedParts() {
        if (core.factory.complete()) return Collections.emptyList();   // the full edition brought all it needs
        DeviceSnapshot snap = core.device.snapshot();
        ResourceGovernor g = new ResourceGovernor();
        int smart = g.budget(snap, ResourceGovernor.Profile.SMART).maxModelRamMb, advanced = g.budget(snap, ResourceGovernor.Profile.ADVANCED).maxModelRamMb;
        String fit = ModelPacks.recommended(core.catalog, snap.totalRamMb, smart, advanced, core.tier().largestPack), best = fit == null ? "lite" : fit;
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

    void guarded(String why, Runnable then) { guarded(why, then, null); }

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
    LinearLayout page(View[] outRoot) {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = Ui.column(this);
        col.setPadding(Ui.margin(this), 0, Ui.margin(this), Ui.dp(this, 24));
        sv.addView(col);
        outRoot[0] = sv;
        return col;
    }

    /** Plugin switches refuse with a reason (requirements, dependents): show it instead of failing. */
    private void pluginAction(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException e) { toast(e.getMessage()); }
    }

    private TextView toastView;

    /** In-app toast: panel above the navigation, 250 ms in and out, read aloud by TalkBack. */
    void toast(String s) {
        runOnUiThread(() -> {
            if (overlay == null || isFinishing()) return;
            if (toastView != null) overlay.removeView(toastView);
            TextView t = Ui.text(this, s, 14, Ui.TEXT, false);
            t.setBackground(Ui.round(this, Ui.SURFACE_2, 16, Ui.SOFT_LINE));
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
        chatScroll = new ScrollView(this);
        chatList = Ui.column(this);
        chatList.setPadding(Ui.margin(this), Ui.dp(this, 4), Ui.margin(this), Ui.dp(this, 8));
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
        chatStage = Ui.muted(this, "");
        chatStage.setTextColor(Ui.theme.infoText);
        chatStage.setPadding(Ui.margin(this) + Ui.dp(this, 48), 0, Ui.margin(this), Ui.dp(this, 8));
        chatStage.setVisibility(View.GONE);   // only while something is happening
        chatStage.addTextChangedListener(after(() -> chatStage.setVisibility(chatStage.length() == 0 ? View.GONE : View.VISIBLE)));
        col.addView(chatStage);
        chips = new android.widget.HorizontalScrollView(this);
        chips.setHorizontalScrollBarEnabled(false);
        LinearLayout ideas = Ui.row(this);
        ideas.setPadding(Ui.margin(this), 0, Ui.margin(this), 0);
        for (String s : IDEAS) {
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ip.setMarginEnd(Ui.dp(this, 8));
            ideas.addView(Ui.chip(this, s, v -> { if (!busy) ask(s); }), ip);
        }
        chips.addView(ideas);
        LinearLayout.LayoutParams hp = Ui.full();
        hp.bottomMargin = Ui.dp(this, 6);
        col.addView(chips, hp);
        composer = new Composer(this, "Fale com " + core.assistantName() + "…", true, this::ask);
        composer.field.setText(draft);
        LinearLayout.LayoutParams cp = Ui.full();
        cp.setMargins(Ui.margin(this), 0, Ui.margin(this), Ui.dp(this, 12));
        col.addView(composer.view, cp);
        chatView = col;
        loadConversation(0);
        return col;
    }

    /** Requests that work on any phone, without a model, and change nothing. */
    private static final String[] IDEAS = {"O que você sabe fazer?", "Quais são meus lembretes?", "Que horas são?", "Como está a bateria?"};
    private android.widget.HorizontalScrollView chips;
    /** Stored messages are put back at once; only a new one enters with movement. */
    private boolean restoring;
    private String stageName;

    private void working(String s) {
        stageName = s;
        if (chatStage != null) chatStage.setText(s == null || s.isEmpty() ? "" : Text.capitalize(s) + "…");
        face();
    }

    private void sync() { if (composer != null) { composer.sync(); chips.setVisibility(busy || keyboard ? View.GONE : View.VISIBLE); } }

    static android.text.TextWatcher after(Runnable r) {
        return new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { r.run(); }
        };
    }

    /**
     * Shows a stored conversation (0 = the open one, else the most recent). The chat is rebuilt from the database, so a
     * theme change, a rotation or a restart no longer empties it (0.6.0, etapa 37).
     */
    private void loadConversation(long wanted) {
        core.ioThread.execute(() -> {
            tech.elonext.ai.core.Conversations cs = core.ai.conversations;
            long id;
            List<tech.elonext.ai.core.Conversations.Message> ms;
            try {
                id = wanted != 0 ? wanted : cs.latest();
                if (id != 0 && id != cs.current()) core.ai.openConversation(id);   // the next turns continue it, with its context
                ms = id == 0 ? new ArrayList<>() : cs.messages(id, 80);
            } catch (RuntimeException e) {
                toast("Histórico não carregado: " + e.getMessage());
                return;
            }
            runOnUiThread(() -> {
                if (chatList == null || isFinishing()) return;
                if (busy) { reload = true; return; }   // a question is being answered: its bubbles stay
                chatList.removeAllViews();
                restoring = true;
                dated = 0;
                if (ms.isEmpty()) welcome();
                for (tech.elonext.ai.core.Conversations.Message m : ms) {
                    TextView[] meta = m.user() ? null : new TextView[1];
                    dateLine(m.created);
                    bubble(m.user(), m.text, meta);
                    if (meta != null) {
                        boolean cited = m.sources != null && !m.sources.isEmpty();
                        meta[0].setText(cited ? "Fontes: " + m.sources : "");
                        meta[0].setVisibility(cited ? View.VISIBLE : View.GONE);
                    }
                }
                restoring = false;
                // The question still open keeps its two buttons when the list is drawn again.
                if (confirmation != null) {
                    if (!ms.isEmpty() && ms.get(ms.size() - 1).text.contains("\"confirmo\"")) {
                        chatList.addView(confirmation);
                        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
                    } else confirmation = null;
                }
            });
        });
    }

    /** A question arrived before the stored messages: they are read again when it ends. */
    private boolean reload;
    private long dated;

    /** "Hoje, 09:41" over the first message and again after an hour of silence. */
    private void dateLine(long at) {
        if (at - dated < 3_600_000L) { dated = Math.max(dated, at); return; }
        dated = at;
        TextView t = Ui.muted(this, TasksScreen.when(at));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        chatList.addView(t, Ui.full());
    }

    private void welcome() {
        bubble(false, core.engines.installed().isEmpty()
            ? "Olá! Já respondo perguntas gerais, faço contas, guardo o que você pedir e executo comandos. Para uma conversa mais livre, instale um modelo em Capacidades › Modelos de IA."
            : "Olá! Pode perguntar ou pedir algo do aparelho, como abrir um aplicativo ou criar um lembrete.", null);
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
            catch (RuntimeException e) { toast("Não consegui buscar: " + e.getMessage()); return; }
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
        Ui.dialog(this).setTitle(sm.title).setItems(new String[] {"Renomear e guardar", "Exportar como texto", "Apagar esta conversa"}, (d, which) -> {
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
                    } catch (RuntimeException e) { toast("Não consegui exportar: " + e.getMessage()); }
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
    void attach() {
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

    /** The owner's words in a filled bubble on the right; the answer open on the page, beside the still character. */
    private TextView bubble(boolean user, String text, TextView[] metaOut) {
        TextView t = Ui.body(this, text);
        t.setTextIsSelectable(false);
        t.setOnLongClickListener(v -> { messageActions(t); return true; });
        longPressLabel(t);
        LinearLayout.LayoutParams lp = Ui.full();
        lp.topMargin = Ui.dp(this, user ? 16 : 18);
        if (user) {
            LinearLayout wrap = Ui.stack(this);
            wrap.setGravity(Gravity.END);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            t.setBackground(speech(true));
            t.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.76));
            wrap.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            chatList.addView(wrap, lp);
        } else {
            LinearLayout line = Ui.row(this), say = Ui.stack(this), who = Ui.row(this);
            say.setBackground(speech(false));
            say.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, metaOut == null ? 14 : 4));
            ImageView face = new ImageView(this);
            face.setImageBitmap(RobotView.avatar(this));
            face.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
            fp.setMarginEnd(Ui.dp(this, 7));
            who.addView(face, fp);
            who.addView(Ui.text(this, core.assistantName(), 12.5f, Ui.theme.infoText, true));
            say.addView(who);
            t.setPadding(0, Ui.dp(this, 5), 0, 0);
            say.addView(t);
            if (metaOut != null) {
                TextView meta = Ui.muted(this, "");
                meta.setPadding(0, Ui.dp(this, 4), 0, 0);
                meta.setVisibility(View.GONE);
                say.addView(meta);
                metaOut[0] = meta;
                LinearLayout tools = Ui.row(this);
                tools.addView(tool("Copiar", v -> copy(t.getText().toString())));
                tools.addView(Ui.muted(this, "·"));
                tools.addView(tool("Ações", v -> messageActions(t)));
                tools.setVisibility("…".equals(text) ? View.GONE : View.VISIBLE);
                say.addView(tools);
                toolbars.put(t, tools);
            }
            t.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.74));
            line.addView(say);
            chatList.addView(line, lp);
        }
        if (!restoring && !still()) Ui.enter(chatList.getChildAt(chatList.getChildCount() - 1), tech.elonext.ai.design.Motion.CHAT);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        return t;
    }

    /** A bubble with the corner of who speaks tucked in. */
    private android.graphics.drawable.GradientDrawable speech(boolean owner) {
        boolean dark = Ui.theme.dark;
        android.graphics.drawable.GradientDrawable g = Ui.round(this, owner ? dark ? 0xFF324139 : Ui.SURFACE_2 : dark ? 0xFF1A221F : Ui.SURFACE, 18, owner ? 0 : dark ? 0xFF2D3931 : Ui.LINE);
        float r = Ui.dp(this, 18), s = Ui.dp(this, 5);
        g.setCornerRadii(new float[] {r, r, r, r, owner ? s : r, owner ? s : r, owner ? r : s, owner ? r : s});
        return g;
    }

    private final Map<TextView, View> toolbars = new java.util.WeakHashMap<>();

    private TextView tool(String name, View.OnClickListener l) {
        TextView t = Ui.muted(this, name);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(Ui.dp(this, 48)); t.setMinWidth(Ui.dp(this, 48));
        t.setPadding(0, 0, Ui.dp(this, 8), 0);
        if (!"Copiar".equals(name)) t.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        t.setOnClickListener(l);
        return t;
    }

    private void copy(String text) {
        ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("ELONEXT", text));
        if (Build.VERSION.SDK_INT < 33) toast("Copiado.");   // Android 13+ shows its own confirmation
    }

    private View confirmation;

    private void closeConfirmation() {
        if (confirmation != null && confirmation.getParent() instanceof ViewGroup) ((ViewGroup) confirmation.getParent()).removeView(confirmation);
        confirmation = null;
    }

    /** What waits for a "confirmo" can also be answered by touch: the two buttons say exactly those words. */
    private void confirmation(Response r) {
        closeConfirmation();
        if (!waits(r)) return;
        LinearLayout head = Ui.row(this);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        ip.setMarginEnd(Ui.dp(this, 12));
        head.addView(Ui.glyph(this, R.drawable.ic_shield, Ui.ACCENT), ip);
        head.addView(Ui.label(this, "Revisar antes de continuar"));
        TextView why = Ui.text(this, "Nada é feito antes da sua confirmação.", 15, Ui.MUTED, false);
        why.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        Button no = Ui.tertiary(this, "Cancelar", v -> { if (!busy) ask("cancela"); });
        no.setTextColor(Ui.TEXT);
        LinearLayout card = Ui.panel(this, head, why, Ui.wide(this, 0, "Confirmar", v -> { if (!busy) ask("confirmo"); }), no);
        no.setLayoutParams(Ui.full());
        LinearLayout.LayoutParams lp = Ui.full();
        lp.topMargin = Ui.dp(this, 8);
        chatList.addView(card, lp);
        confirmation = card;
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    /** The final text of an answer, with what can be done with it. */
    private void finish(TextView answer, TextView[] meta, Response r) {
        answer.setText(r.text);
        if (r.route != Response.Route.ERROR) answer.setTag(r.requestId);   // it can be rated (T49)
        details.put(answer, details(r));
        meta[0].setText(sources(r));
        meta[0].setVisibility(r.sources.isEmpty() ? View.GONE : View.VISIBLE);
        fileOf(meta[0], r);
        View tools = toolbars.get(answer);
        if (tools != null) tools.setVisibility(View.VISIBLE);
        confirmation(r);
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
                tech.elonext.ai.core.Intelligence.Contest wrong = useful ? null : core.ai.contestable(responseId);
                if (wrong != null) core.nexus.contest(this, responseId, wrong);
                core.aiThread.execute(() -> toast(!core.ai.rate(responseId, useful) ? "Essa resposta já é antiga demais para avaliar."
                    : useful ? "Marcada como útil. O retorno fica só no aparelho." : "Marcada como não útil. Ela entra em Aprendizado como dúvida para revisar; nada é aprendido sozinho."));
            } else if (which == 0) {
                copy(text);
            } else startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartilhar"));
        }).show();
    }

    /** The same as writing in the field and touching Enviar. */
    void typed(String text) { if (chatView == null) chat(); if (busy || text.trim().isEmpty()) return; quiet = true; ask(text.trim()); quiet = false; }

    /** A request from a test on a phone in use: the answer is written and never spoken. */
    private boolean quiet;

    private void ask(String text) {
        busy = true;
        final boolean silent = quiet;
        problem = null;
        director.clear();
        pending = null; asking();
        closeConfirmation();
        sync();
        dateLine(System.currentTimeMillis());
        bubble(true, text, null);
        TextView[] meta = new TextView[1];
        TextView answer = bubble(false, "…", meta);
        StringBuilder streamed = new StringBuilder();
        words(text, "");
        working("pensando");
        core.aiThread.execute(() -> {
            Response r = core.ai.handle(Request.text(text), new Intelligence.Sink() {
                @Override public void stage(String s) { runOnUiThread(() -> MainActivity.this.working(s)); }
                @Override public void piece(String t) {
                    boolean first;
                    synchronized (streamed) { first = streamed.length() == 0; streamed.append(t); }
                    if (first) runOnUiThread(() -> MainActivity.this.working("escrevendo"));
                    runOnUiThread(() -> { synchronized (streamed) { answer.setText(streamed.toString()); } words(heard, answer.getText().toString()); chatScroll.fullScroll(View.FOCUS_DOWN); });
                }
            });
            Reminders.schedule(this);
            runOnUiThread(() -> {
                busy = false;
                finish(answer, meta, r);
                words(heard, r.text);
                working("");
                if (r.route == Response.Route.ERROR) chatStage.setText("Não consegui responder. Tente de novo.");
                ended(r);
                core.warm(false);
                sync();
                if (reload) { reload = false; loadConversation(0); }
                if (!silent && core.prefs.getBoolean("speak", false)) speakText(r.text);
            });
        });
    }

    /** Technical data of an answer, shown only when asked for (long press, "Detalhes"). */
    private final Map<TextView, String> details = new java.util.WeakHashMap<>();

    private static String sources(Response r) { return r.sources.isEmpty() ? "" : (r.sources.size() == 1 ? "Fonte: " : "Fontes: ") + String.join("; ", r.sources); }

    private static String details(Response r) {
        StringBuilder m = new StringBuilder("Respondido por: ").append(routeName(r.route));
        if (AppEdition.test()) m.append(r.model == null ? "" : "\nModelo: " + r.model).append("\nTempo: ").append(r.latencyMs).append(" ms");
        if (r.understood != null) m.append("\nEntendi como: ").append(r.understood);
        if (!r.sources.isEmpty()) m.append("\n").append(sources(r));
        if (AppEdition.test() && r.engineStats != null) m.append("\n").append(r.engineStats);
        return m.toString();
    }

    private static String routeName(Response.Route r) {
        switch (r) {
            case RULE: return "resposta pronta";
            case TOOL: return "cálculo ou comando";
            case MEMORY: return "memória";
            case KNOWLEDGE: return "biblioteca";
            case PLAN: return "vários passos";
            case GENERATIVE: return "inteligência de conversa";
            case DELEGATE: return "ação no celular";
            case CLARIFY: return "pergunta de volta";
            case REFUSE: return "recusa";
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
                        Ui.info(MainActivity.this, "Voz cadastrada", "Sua voz está salva neste celular."
                            + (AppEdition.test() ? String.format(Locale.ROOT, "\n\n%d trechos de uma gravação, menor concordância %.2f. Gravação: %s.", e.gate.enrollmentSamples(), e.minSelfScore, q) : "")
                            + "\n\nIsto não é senha: o que é sensível continua pedindo confirmação.");
                        refresh();
                    }); }
                    @Override public void onProblem(String problem, VoiceEnrollment.Quality q) { runOnUiThread(() ->
                        Ui.info(MainActivity.this, "Gravar de novo", problem + (q == null || !AppEdition.test() ? "" : "\n\nMedido: " + q + "."))); }
                });
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            catch (RuntimeException e) { runOnUiThread(() -> Ui.info(MainActivity.this, "Cadastro de voz", "O cadastro não foi concluído: " + e.getMessage())); }
        });
    }

    /**
     * Without the own recognizer, the one the phone offers. From Android 12 on there is one that never leaves the device;
     * any other may send the sound to its maker, so it is used only after the owner says yes once.
     */
    private void phoneRecognizer() {
        boolean local = android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this);
        if (!local && SpeechRecognizer.isRecognitionAvailable(this) && !core.prefs.getBoolean(PHONE_EARS, false)) {
            Ui.confirm(this, "Usar o reconhecimento do celular?", "A voz do ELONEXT não está instalada. O reconhecimento deste celular pode enviar o som pela internet ao fabricante ou ao Google. "
                + "Para ouvir sem internet, baixe a voz em Ajustes › Voz e fala.", "Usar o do celular", () -> { core.prefs.edit().putBoolean(PHONE_EARS, true).apply(); phoneRecognizer(); });
            return;
        }
        if (!local && !SpeechRecognizer.isRecognitionAvailable(this)) {
            ended(tech.elonext.ai.design.RobotState.ERROR, "Falta o reconhecimento de voz. Baixe a voz em Ajustes › Voz e fala, ou escreva em Texto.");
            return;
        }
        if (recognizer == null) recognizer = local ? SpeechRecognizer.createOnDeviceSpeechRecognizer(this) : SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { phoneEars = "ouvindo"; face(); }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float db) { heardLevel((db + 2) / 12); }   // Android documents roughly -2 to 10 dB
            @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { phoneEars = "reconhecendo"; face(); }
            @Override public void onError(int e) {
                phoneEars = null;
                if (e == SpeechRecognizer.ERROR_CLIENT) { face(); return; }
                ended(tech.elonext.ai.design.RobotState.ERROR, e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? "Não ouvi nada. Toque no microfone e tente de novo."
                    : "O reconhecimento de voz do celular falhou" + (AppEdition.test() ? " (código " + e + ")" : "") + ". Tente de novo ou escreva em Texto.");
            }
            @Override public void onPartialResults(Bundle b) {
                List<String> p = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (p != null && !p.isEmpty()) words(p.get(0) + "…", "");
            }
            @Override public void onEvent(int t, Bundle b) { }
            @Override public void onResults(Bundle b) {
                phoneEars = null;
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty() || busy) { face(); return; }
                if (chatView == null) chat();
                ask(r.get(0));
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
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) { if (then != null) then.run(); }
            else if (Navigation.VOICE.equals(current)) ended(tech.elonext.ai.design.RobotState.ERROR, "Sem o microfone eu não consigo ouvir. Libere em Ajustes › Permissões ou continue em Texto.");
            else toast("Sem o microfone eu não consigo ouvir. Você pode escrever na conversa ou liberar em Ajustes › Permissões.");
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

    // ------------------------------------------------------------------ Voz

    private TextView voiceState;

    private View voice() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        VoiceStack vs = core.voice();
        voiceState = Ui.label(this, vs.listening() ? "Microfone ligado" : "Microfone desligado");
        Ui.add(col, Ui.card(this, voiceState));
        List<ModelSpec> parts = voiceParts();
        if (!parts.isEmpty()) Ui.add(col, Ui.card(this, Ui.body(this, "Faltam partes para ouvir e falar sem internet."),
            Ui.actions(this, Ui.button(this, "Baixar a voz (" + Ui.size(ModelPacks.bytes(parts)) + ")", true, v -> installAll(parts, "Voz")))));
        boolean running = vs.handsFree(), paused = vs.pausedByOwner();
        Ui.add(col, Ui.actions(this,
            paused ? Ui.button(this, "Continuar", true, v -> { core.voice().resume(); content.postDelayed(this::refresh, 400); })
                : running ? Ui.button(this, "Pausar", true, v -> { core.voice().pause(); content.postDelayed(this::refresh, 400); }) : null,
            Ui.button(this, running ? "Desligar assistente" : "Ativar assistente", !running && parts.isEmpty(), v -> {
                if (core.voice().handsFree()) { startService(new Intent(this, VoiceService.class).setAction(VoiceService.STOP)); content.postDelayed(this::refresh, 400); return; }
                withMic(() -> {
                    if (!core.voice().recognitionInstalled()) { toast("Baixe a voz primeiro."); return; }
                    VoiceService.start(this, false);
                    Launcher.offer(this, core.prefs);
                    voiceState.setText("Ligando o microfone…");
                });
            })));
        Ui.add(col, Ui.fold(this, "Microfone", this::microphone));
        col.addView(Ui.section(this, "Respostas"));
        col.addView(Ui.switchRow(this, 0, "Respostas por voz", on -> on ? "Falo quando você usa a voz" : "Desativadas", vs.spokenAnswers(), this::sound));
        col.addView(Ui.switchRow(this, 0, "Falar na conversa escrita", on -> on ? "Leio também o que você pediu por texto" : "Desativado",
            core.prefs.getBoolean("speak", false), on -> core.prefs.edit().putBoolean("speak", on).apply()));
        Ui.add(col, Ui.fold(this, "Palavra de ativação e tipo de voz", this::voiceSettings));
        Ui.add(col, Ui.fold(this, "Pronúncia", this::pronunciation));
        Ui.add(col, Ui.fold(this, "O que ouvi por último", this::voiceTurns));
        if (AppEdition.test()) Ui.add(col, Ui.fold(this, "Teste de voz", this::voiceTrial));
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
                            @Override public void onDone(Calibration c) { runOnUiThread(() -> {
                                Ui.info(MainActivity.this, "Microfone calibrado", (c.warnings.isEmpty() ? "Já uso o volume certo para a sua voz." : String.join("\n", c.warnings))
                                    + (AppEdition.test() ? String.format(Locale.ROOT, "\n\nRuído %.0f dBFS · voz %.0f dBFS · separação %.0f dB\nGanho inicial %.0f dB · limiar do detector %.2f", c.noiseDb, c.speechDb, c.snrDb, c.initialGainDb, c.startThreshold) : ""));
                                refresh();
                            }); }
                        });
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    catch (RuntimeException e) { toast("Não consegui calibrar: " + e.getMessage()); }
                });
            })));
        Calibration cal = vs.calibration();
        col.addView(Ui.muted(this, cal == null ? "Ainda não calibrado. Eu me ajusto à sua voz enquanto você fala; calibrar ajuda em lugares com ruído." :
            !AppEdition.test() ? "Microfone calibrado. Faça de novo se mudar de ambiente ou de celular." : String.format(Locale.ROOT, "Calibração: ruído %.0f dBFS, voz %.0f dBFS, ganho inicial %.0f dB.", cal.noiseDb, cal.speechDb, cal.initialGainDb)));

        if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
            CheckBox ns = Ui.target(new CheckBox(this));
            ns.setText("Reduzir o ruído do ambiente");
            ns.setTextColor(Ui.TEXT);
            ns.setChecked(core.prefs.getBoolean(VoiceStack.NOISE_SUPPRESSION, true));
            ns.setOnCheckedChangeListener((b, on) -> core.prefs.edit().putBoolean(VoiceStack.NOISE_SUPPRESSION, on).apply());
            Ui.add(col, ns);
        }
        CheckBox partials = Ui.target(new CheckBox(this));
        partials.setText("Mostrar o que estou ouvindo enquanto você fala (gasta mais bateria)");
        partials.setTextColor(Ui.TEXT);
        partials.setChecked(vs.partialsOn());
        partials.setOnCheckedChangeListener((b, on) -> core.voice().setPartials(on));
        Ui.add(col, partials);
        if (core.device.games.allowed()) {   // without the usage access nobody knows that a game is open
            CheckBox game = Ui.target(new CheckBox(this));
            game.setText("Fechar o microfone enquanto um jogo estiver aberto");
            game.setTextColor(Ui.TEXT);
            game.setChecked(core.prefs.getBoolean(VoiceStack.GAME_PAUSE, false));
            game.setOnCheckedChangeListener((b, on) -> core.prefs.edit().putBoolean(VoiceStack.GAME_PAUSE, on).apply());
            Ui.add(col, game);
        }
    }

    static final float[] SPEEDS = {0.85f, 1f, 1.2f};

    /** The preview is always the engine that will answer, never a recording. */
    void hear(tech.elonext.ai.voice.VoiceProfile p, float speed) {
        core.ioThread.execute(() -> {
            boolean ok;
            try { ok = core.voice().preview(p, speed, core.ai.personality().ownerTreatment); }
            catch (RuntimeException | UnsatisfiedLinkError e) { ok = false; }
            if (!ok) toast(core.voice().speechInstalled() ? "A voz instalada não tem o perfil " + p.name() + "." : core.factory.busy() ? "Ainda estou preparando as vozes. Tente em instantes." : "As vozes TITAN e NOVA ainda não estão neste celular.");
        });
    }

    private void voiceSettings(LinearLayout col) {
        VoiceStack vs = core.voice();
        EditText wake = Ui.input(this, "Palavras de ativação, separadas por vírgula", false); wake.setText(vs.wakeNames());
        Ui.add(col, wake); Ui.add(col, Ui.muted(this, VoiceStack.NAMES_HINT));
        CheckBox aec = Ui.target(new CheckBox(this)); aec.setText("Poder me interromper falando"); aec.setTextColor(Ui.TEXT);
        aec.setChecked(vs.echoCancel());
        if (!android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
            aec.setEnabled(false); aec.setText("Neste celular não dá para me interromper falando. Toque em Parar.");
        }
        Ui.add(col, aec);
        CheckBox ack = Ui.target(new CheckBox(this)); ack.setText("Dizer \"um instante\" quando a resposta demorar"); ack.setTextColor(Ui.TEXT);
        ack.setChecked(core.prefs.getBoolean("voice_backchannel", true));
        Ui.add(col, ack);
        final tech.elonext.ai.voice.VoiceProfile[] voices = tech.elonext.ai.voice.VoiceProfile.values();
        String[] names = new String[voices.length];
        for (int i = 0; i < voices.length; i++) names[i] = voices[i].name() + ". " + voices[i].detail;
        RadioGroup speaker = choice(names, vs.profile().ordinal());
        col.addView(Ui.muted(this, "Voz")); Ui.add(col, speaker);
        RadioGroup speed = choice(new String[] {"Lenta", "Normal", "Rápida"}, core.prefs.getFloat("voice_speed", 1f) < 0.95f ? 0 : core.prefs.getFloat("voice_speed", 1f) > 1.05f ? 2 : 1);
        col.addView(Ui.muted(this, "Velocidade")); Ui.add(col, speed);
        Ui.add(col, Ui.actions(this, Ui.button(this, "Ouvir esta voz", false, v -> hear(voices[checkedIndex(speaker)], SPEEDS[checkedIndex(speed)])), Ui.button(this, "Salvar ajustes da voz", true, v -> {
            String w = wake.getText().toString().trim();
            (w.isEmpty() ? core.prefs.edit().remove("voice_wake") : core.prefs.edit().putString("voice_wake", w)).putBoolean("voice_aec", aec.isChecked()).putBoolean("voice_backchannel", ack.isChecked())
                .putFloat("voice_speed", SPEEDS[checkedIndex(speed)]).apply();
            vs.setProfile(voices[checkedIndex(speaker)]);
            toast("Ajustes salvos; valem na próxima escuta.");
        })));

    }

    private tech.elonext.ai.voice.VoiceTrial.Place trialPlace = tech.elonext.ai.voice.VoiceTrial.Place.QUIET;

    /** The owner reads the phrases; each is compared by what it means. The microphone opens only on the button. */
    private void voiceTrial(LinearLayout col) {
        final tech.elonext.ai.voice.VoiceTrial trial = core.voice().trial();
        final tech.elonext.ai.voice.VoiceTrial.Place[] places = tech.elonext.ai.voice.VoiceTrial.Place.values();
        col.addView(Ui.muted(this, "Leia cada frase com a sua voz normal. Nada é executado e nenhum áudio é guardado."));
        RadioGroup place = choice(new String[] {places[0].label, places[1].label, places[2].label}, trialPlace.ordinal());
        Ui.add(col, place);
        TextView phrase = Ui.label(this, ""), last = Ui.muted(this, ""), sum = Ui.body(this, "");
        last.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.add(col, Ui.card(this, phrase, last));
        final Button[] read = new Button[1];
        final Runnable show = () -> {
            int n = trial.count(trialPlace, null), all = tech.elonext.ai.voice.VoiceTrial.PHRASES.size();
            phrase.setText(n >= all ? "Lista completa." : (n + 1) + " de " + all + ": \u201c" + tech.elonext.ai.voice.VoiceTrial.PHRASES.get(n) + "\u201d");
            read[0].setEnabled(n < all);
            StringBuilder b = new StringBuilder();
            for (tech.elonext.ai.voice.VoiceTrial.Place p : places) b.append(b.length() == 0 ? "" : "\n").append(trial.line(p));
            sum.setText(b);
        };
        place.setOnCheckedChangeListener((g, id) -> { trialPlace = places[Math.max(0, checkedIndex(g))]; last.setText(""); show.run(); });
        read[0] = Ui.button(this, "Ler a frase", true, v -> withMic(() -> readPhrase(trial, last, read[0], show)));
        Ui.add(col, Ui.actions(this, read[0], Ui.button(this, "Recomeçar", false, v -> { trial.clear(); last.setText(""); show.run(); }),
            Ui.button(this, "Compartilhar resultado", false, v -> {
                if (trial.rows().isEmpty()) { toast("Leia pelo menos uma frase."); return; }
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, trial.report(BuildConfig.VERSION_NAME, android.os.Build.MODEL + ", Android " + android.os.Build.VERSION.RELEASE)), "Compartilhar"));
            })));
        Ui.add(col, sum);
        show.run();
    }

    private void readPhrase(tech.elonext.ai.voice.VoiceTrial trial, TextView last, Button read, Runnable show) {
        final VoiceStack vs = core.voice();
        final tech.elonext.ai.voice.VoiceTrial.Place where = trialPlace;
        final int n = trial.count(where, null);
        if (n >= tech.elonext.ai.voice.VoiceTrial.PHRASES.size()) return;
        if (!vs.recognitionInstalled()) { toast("Baixe a voz primeiro."); return; }
        if (vs.handsFree()) { toast("Desligue a escuta contínua antes do teste."); return; }
        final String asked = tech.elonext.ai.voice.VoiceTrial.PHRASES.get(n);
        read.setEnabled(false);
        last.setText("abrindo o microfone…");
        core.ioThread.execute(() -> {
            final VoiceStack.Dictation d = new VoiceStack.Dictation() {
                private VoiceDiagnostics.Turn turn = new VoiceDiagnostics.Turn();
                @Override public boolean order() { return true; }
                @Override public void measured(VoiceDiagnostics.Turn t) { turn = t; }
                @Override public void ready() { say("Pode falar."); }
                @Override public void speech() { say("Ouvindo…"); }
                @Override public void recognizing() { say("Reconhecendo…"); }
                @Override public void text(String t) { done(t); }
                @Override public void failed(boolean nothing) {
                    if (nothing) done("");
                    else runOnUiThread(() -> { last.setText("O microfone não abriu. Tente de novo."); show.run(); });
                }
                private void say(String t) { runOnUiThread(() -> last.setText(t)); }
                private void done(String t) {
                    tech.elonext.ai.voice.VoiceTrial.Row r = trial.add(where, asked, t, turn);
                    String how = r.outcome == tech.elonext.ai.voice.VoiceTrial.Outcome.RIGHT ? "Entendi certo" : r.outcome == tech.elonext.ai.voice.VoiceTrial.Outcome.ASKED ? "Eu pediria confirmação"
                        : r.outcome == tech.elonext.ai.voice.VoiceTrial.Outcome.SILENT ? "Não ouvi nada" : r.outcome == tech.elonext.ai.voice.VoiceTrial.Outcome.WRONG ? "Entendi outra coisa" : "Não entendi";
                    runOnUiThread(() -> { last.setText(how + (r.heard.isEmpty() ? "." : ": \u201c" + r.heard + "\u201d" + (r.cause() == tech.elonext.ai.voice.VoiceTrial.Cause.NONE ? "" : ". Erro de " + r.cause().label + ".")) + (r.quality == tech.elonext.ai.voice.CaptureQuality.GOOD ? "" : " " + r.quality.advice)); show.run(); });
                }
            };
            try {
                if (!vs.dictate(d)) runOnUiThread(() -> { last.setText("O microfone está em uso. Espere e tente de novo."); show.run(); });
            } catch (RuntimeException | UnsatisfiedLinkError e) { runOnUiThread(() -> { last.setText("O microfone não abriu. Tente de novo."); show.run(); }); }
        });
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

    /** What was heard and what helps, without the measures. */
    private void heard(LinearLayout col, List<VoiceDiagnostics.Turn> turns) {
        if (turns.isEmpty()) { col.addView(Ui.muted(this, "Nada ouvido desde que o aplicativo abriu.")); return; }
        for (int i = turns.size() - 1; i >= Math.max(0, turns.size() - 8); i--) {
            VoiceDiagnostics.Turn t = turns.get(i);
            tech.elonext.ai.voice.CaptureQuality q = tech.elonext.ai.voice.CaptureQuality.of(t);
            LinearLayout card = Ui.card(this, Ui.body(this, t.text.isEmpty() ? "Não entendi a fala" : "\u201c" + Text.clip(t.text, 80) + "\u201d"));
            if (!t.understood.isEmpty()) card.addView(Ui.muted(this, "Entendi como: \u201c" + Text.clip(t.understood, 100) + "\u201d"));
            if (q != tech.elonext.ai.voice.CaptureQuality.GOOD) card.addView(Ui.muted(this, q.advice));
            Ui.add(col, card);
        }
    }

    private void voiceTurns(LinearLayout col) {
        VoiceStack vs = core.voice();
        if (!AppEdition.test()) { heard(col, vs.diagnostics.recent()); return; }
        StringBuilder d = new StringBuilder("Falhas por etapa: ").append(failures(vs.diagnostics.summary())).append('\n');
        List<VoiceDiagnostics.Turn> turns = vs.diagnostics.recent();
        for (int i = turns.size() - 1; i >= Math.max(0, turns.size() - 8); i--) {
            VoiceDiagnostics.Turn t = turns.get(i);
            d.append(String.format(Locale.ROOT, "\n• %s — voz %.0f dBFS, ruído %.0f, ganho %.0f dB, %d ms, reconhecido em %d ms: \"%s\"%s",
                t.failedAt == VoiceDiagnostics.Stage.OK ? "ok" : stage(t.failedAt.name()), t.speechDb, t.noiseDb, t.gainDb, t.speechMs, t.recognizeMs,
                Text.clip(t.text, 80), t.reason.isEmpty() ? "" : " (" + t.reason + ")"));
            tech.elonext.ai.voice.CaptureQuality q = tech.elonext.ai.voice.CaptureQuality.of(t);
            if (q != tech.elonext.ai.voice.CaptureQuality.GOOD) d.append("\n   som: ").append(q.label).append(". ").append(q.advice);
            if (t.answerMs > 0) d.append("\n   respondido em ").append(t.answerMs).append(" ms");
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
            Ui.add(col, Ui.card(this, Ui.body(this, "Para o ELONEXT reconhecer a sua voz e ignorar as outras, instale \"Reconhecer a sua voz\" em Capacidades › Modelos.")));
        } else {
            SpeakerGate gate = vs.speakerGate();
            Ui.add(col, Ui.card(this, Ui.body(this, (gate == null ? "Voz não cadastrada. O cadastro é uma gravação só: fique em silêncio um instante e fale naturalmente por cerca de 10 segundos." : "Voz cadastrada" + (AppEdition.test() ? " (" + gate.enrollmentSamples() + " trechos" + (gate.adaptedSamples() > 0 ? ", " + gate.adaptedSamples() + " melhorias autorizadas" : "") + ")" : "") + ". Ela fica protegida neste celular.")
                + "\nCom \"Ignorar outras vozes\" ligado, descarto a fala de outras pessoas enquanto espero você chamar. Frases muito curtas passam, e o botão de falar atende qualquer pessoa."
                + "\nIsto não é senha: o que é sensível continua pedindo confirmação na tela.")));
            CheckBox filter = Ui.target(new CheckBox(this)); filter.setText("Ignorar outras vozes na escuta contínua"); filter.setTextColor(Ui.TEXT);
            filter.setChecked(vs.speakerFilterOn() && gate != null);
            filter.setEnabled(gate != null);
            filter.setOnCheckedChangeListener((b, on) -> core.voice().setSpeakerFilter(on));
            Ui.add(col, filter);
            CheckBox adapt = Ui.target(new CheckBox(this)); adapt.setText("Aprender com a minha voz quando eu usar o botão de falar"); adapt.setTextColor(Ui.TEXT);
            adapt.setChecked(vs.speakerAdaptOn()); adapt.setEnabled(gate != null);
            adapt.setOnCheckedChangeListener((b, on) -> core.voice().setSpeakerAdapt(on));
            Ui.add(col, adapt);
            List<View> buttons = new ArrayList<>();
            buttons.add(Ui.button(this, gate == null ? "Cadastrar minha voz" : "Cadastrar de novo", gate == null, v -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_ENROLL); return; }
                enrollVoice();
            }));
            if (gate != null) buttons.add(Ui.button(this, "Apagar cadastro", false, v -> Ui.confirm(this, "Apagar o cadastro da voz",
                "O aplicativo deixa de reconhecer a sua voz. Não dá para desfazer; você pode cadastrar de novo depois.", "Apagar",
                () -> { core.voice().clearSpeaker(); toast("Cadastro de voz apagado."); refresh(); })));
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

    private boolean memoryList;

    private View memories() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        int total = (int) core.ai.memory.size();
        Ui.intro(col, null, "O que você pediu para eu guardar. Veja, corrija ou apague.");
        EditText q = Ui.search(this, "Buscar informações");
        LinearLayout.LayoutParams qp = Ui.full();
        qp.topMargin = Ui.dp(this, 12);
        col.addView(q, qp);
        LinearLayout results = Ui.column(this), rest = Ui.column(this);
        col.addView(results); col.addView(rest);
        Runnable search = () -> {
            String term = q.getText().toString().trim();
            results.removeAllViews();
            rest.setVisibility(term.isEmpty() ? View.VISIBLE : View.GONE);
            if (term.isEmpty()) return;
            core.aiThread.execute(() -> {
                List<MemoryStore.Hit> hits = core.ai.memory.search(term, 10, 0.4);
                runOnUiThread(() -> {
                    if (!term.equals(q.getText().toString().trim())) return;
                    results.removeAllViews();
                    results.addView(Ui.section(this, hits.isEmpty() ? "Nada encontrado" : "Encontradas"));
                    if (hits.isEmpty()) results.addView(Ui.muted(this, "Nenhuma memória fala disso. Tente outra palavra."));
                    for (MemoryStore.Hit h : hits) Ui.add(results, memoryCard(h.memory, null));
                });
            });
        };
        q.addTextChangedListener(after(() -> { q.removeCallbacks(search); q.postDelayed(search, 300); }));
        if (memoryList) {
            rest.addView(Ui.section(this, memoryFilter == null ? "Todas" : memoryFilter.label));
            for (Memory m : memoryFilter == null ? core.ai.memory.list(null, 200) : core.ai.memory.listCategory(memoryFilter, 200)) Ui.add(rest, memoryCard(m, null));
            return root[0];
        }
        rest.addView(Ui.section(this, "Categorias"));
        if (total == 0) Ui.add(rest, Ui.muted(this, "Nada guardado ainda. Diga \"lembre que\" e o que quer guardar."));
        else rest.addView(Ui.listRow(this, R.drawable.ic_memory, "Tudo o que guardei", count(total), v -> openMemories(null)));
        java.util.Map<tech.elonext.ai.memory.MemoryTaxonomy.Category, Integer> counts = core.ai.memory.categoryCounts();
        for (tech.elonext.ai.memory.MemoryTaxonomy.Category c : tech.elonext.ai.memory.MemoryTaxonomy.Category.values())
            if (counts.get(c) != null) rest.addView(Ui.listRow(this, R.drawable.ic_note, c.label, count(counts.get(c)), v -> openMemories(c)));
        rest.addView(Ui.listRow(this, R.drawable.ic_clock, "Histórico", "Conversas armazenadas", v -> { show(Navigation.CHAT); conversations(); }));
        rest.addView(Ui.section(this, "Privacidade"));
        rest.addView(Ui.listRow(this, R.drawable.ic_lock, "Gerenciar dados", "Ver e excluir informações", v -> show("Privacidade")));
        TextView foot = Ui.muted(this, "A exclusão exige confirmação. Senhas e outros dados sensíveis não são memorizados automaticamente.");
        foot.setPadding(0, Ui.dp(this, 12), 0, 0);
        rest.addView(foot);
        return root[0];
    }

    private static String count(int n) { return n + (n == 1 ? " informação" : " informações"); }
    private void openMemories(tech.elonext.ai.memory.MemoryTaxonomy.Category c) { memoryFilter = c; memoryList = true; refresh(); }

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
                String when = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, Ui.PT).format(new java.util.Date(r.takenAt));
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
        Ui.add(col, Ui.fold(this, R.drawable.ic_place, "Rotinas por lugar", on ? "Ligadas" : "Desligadas", body -> {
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
            + "\nSó funciona com o ELONEXT aberto na tela e a escuta ligada: não peço sua localização em segundo plano."
            + "\nOs lugares ficam só neste celular, não entram nas cópias e somem em \"Apagar todos os meus dados\"." + (PlaceWatcher.watching() ? "\nAcompanhando a localização agora." : "")));
        if (!granted) body.addView(Ui.button(this, "Liberar localização", false, v -> askLocation()));
        }));
    }

    /** T31 (objetivos 7 e 8): projetos, tarefas, relações e procedimentos já guardados, cada um com o seu jeito de mudar. */
    private void workspace(LinearLayout col) {
        tech.elonext.ai.core.WorkspaceOverview o = tech.elonext.ai.core.WorkspaceOverview.of(core.ai, 20);
        col.addView(Ui.section(this, "Projetos, tarefas, relações e rotinas"));
        if (o.isEmpty() && core.ai.routines.count() == 0) {
            col.addView(Ui.muted(this, "Nada ainda. Na conversa: \"estou trabalhando no projeto …\", \"me lembre de …\", \"lembre que minha irmã se chama …\", \"quando eu disser modo foco, silencia o som e abre o Spotify\" ou \"todo dia às 7h abre o Spotify\"."));
            return;
        }
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Ui.PT);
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
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Ui.PT);
        StringBuilder b = new StringBuilder("\n");
        for (tech.elonext.ai.agent.Routines.Run x : runs) b.append("\n").append(df.format(new java.util.Date(x.at))).append(": ").append(x.outcome());
        return b.toString();
    }

    private View memoryCard(Memory m, String extra) {
        java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Ui.PT);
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
        Ui.add(col, Ui.fold(this, "O que posso importar", d -> d.addView(Ui.muted(this, "PDF, Word, Excel, EPUB, imagens, páginas da web e arquivos de texto, dados ou código. Tudo fica neste celular. "
            + (ocr ? "Páginas digitalizadas e imagens também são lidas." : "Para ler imagens e páginas digitalizadas, instale a leitura de textos em Capacidades › Modelos.")))));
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
                    if (ev.isEmpty()) results.addView(Ui.muted(this, "Não achei isso nos seus documentos nem nos pacotes de conhecimento." + (AppEdition.test() ? "\n" + String.join("\n", why) : "")));
                    for (KnowledgeBase.Evidence e : ev) Ui.add(results, Ui.card(this, Ui.label(this, e.citation()), Ui.body(this, tech.elonext.ai.util.Text.clip(e.text, 600)), AppEdition.test() ? Ui.muted(this, "via " + e.via) : null));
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
                    Ui.body(this, a.text()), Ui.muted(this, "Frases dos seus documentos, com a fonte de cada uma." + (AppEdition.test() ? " Busca: " + how : "")))));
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
                })), Ui.button(this, "Salvar relatório", false, v -> saveReport(id, f[1])), Ui.button(this, "Comparar", false, v -> compareWith(id, f[1], docs)), Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover documento", "Apaga o documento da biblioteca. O arquivo original não muda.", "Remover", () -> {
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
            ? "Descrevo imagens e vídeos, respondo perguntas sobre eles e resumo documentos e telas. Só uso o que você escolher."
            : "Para entender imagens e vídeos, instale \"" + ModelNames.SEEING + "\" em Capacidades › Modelos."));
        Ui.add(col, Ui.button(this, "Olhar com a câmera", true, v -> startActivity(VisionActivity.intent(this, VisionAnswer.missing(core, "look") == null ? "look" : "read", "back", null))));
        Ui.add(col, Ui.actions(this, Ui.button(this, "Ler texto de imagem", false, v -> {
            if (!ocr) { Ui.info(this, "Falta instalar", "Para ler imagens, instale \"" + ModelNames.READING + "\" em Capacidades › Modelos."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_READ_IMAGE);
        }), Ui.button(this, "Entender imagem", false, v -> {
            if (!sees) { Ui.info(this, "Falta instalar", "Instale \"" + ModelNames.SEEING + "\" em Capacidades › Modelos."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_UNDERSTAND);
        }), Ui.button(this, "Entender a tela", false, v -> {
            if (!sees && core.vision().ocrModel() == null) { Ui.info(this, "Falta instalar", "Instale \"" + ModelNames.SEEING + "\" ou \"" + ModelNames.READING + "\" em Capacidades › Modelos."); return; }
            Ui.info(this, "Ler a tela uma vez", "O Android vai perguntar o que compartilhar. Escolha um app (ou a tela inteira e abra o app em 1 segundo). O ELONEXT tira uma imagem, para a captura na hora e analisa no aparelho; a imagem não é guardada.");
            android.media.projection.MediaProjectionManager pm = getSystemService(android.media.projection.MediaProjectionManager.class);
            startActivityForResult(pm.createScreenCaptureIntent(), REQ_SCREEN);
        }), Ui.button(this, "Transcrever áudio", false, v -> {
            if (!core.voice().recognitionInstalled()) { Ui.info(this, "Falta instalar", "Para transcrever, baixe a voz em Ajustes › Voz e fala."); return; }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), REQ_AUDIO);
        }), Ui.button(this, "Ler vídeo", false, v -> {
            if (!sees && core.vision().ocrModel() == null && !core.voice().recognitionInstalled()) { Ui.info(this, "Falta instalar", "Para ler vídeos, instale em Capacidades › Modelos a leitura de textos ou o entendimento de imagens, ou baixe a voz em Ajustes › Voz e fala."); return; }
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
                    report.append("não importado: ").append(name).append(": ").append(e.getMessage()).append('\n');
                }
            }
            int n = core.indexPending();
            runOnUiThread(() -> {
                Ui.info(this, "Importação", report + (n > 0 && AppEdition.test() ? "\n" + n + " vetores calculados." : ""));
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
        String fit = ModelPacks.recommended(core.catalog, snap.totalRamMb, smart, advanced, core.tier().largestPack), recommended = fit == null ? "lite" : fit;   // nothing fits this minute: the lightest set
        Ui.intro(col, null, "Arquivos que me fazem ouvir, falar, ler e conversar sem internet.");
        List<ModelSpec> rest = new ArrayList<>(), here = new ArrayList<>(), moving = new ArrayList<>();
        for (ModelSpec s : core.catalog) (isInstalled(s.id) ? here : downloadStatus.containsKey(s.id) || core.installer.state(s.id) == ModelInstaller.State.PAUSED ? moving : rest).add(s);
        if (!moving.isEmpty()) { col.addView(Ui.section(this, "Em andamento")); for (ModelSpec s : moving) Ui.add(col, modelCard(s)); }
        boolean complete = core.factory.complete();
        freeSpace(col);
        if (complete) Ui.add(col, Ui.card(this, Ui.label(this, "Tudo no aplicativo"), Ui.muted(this, core.factory.busy() ? "Colocando no lugar o que veio no aplicativo, sem internet: " + core.factory.percent() + "%."
            : "Ouvir, falar, comandos, memória e leitura já vieram. Nada precisa ser baixado. Para conversar livremente, instale uma opção abaixo ou conecte a central em Conhecimento › Pesquisa online.")));
        else {
            col.addView(Ui.section(this, "Recomendado para este aparelho"));
            Ui.add(col, packCard(recommended, snap.totalRamMb, ModelPacks.budgetFor(recommended, smart, advanced), true));
        }
        col.addView(Ui.section(this, "Gerenciamento"));
        col.addView(Ui.fold(this, R.drawable.ic_gauge, "Perfil do aparelho", tierLine(), this::tierChoice));
        col.addView(Ui.fold(this, R.drawable.ic_download, complete ? "Modelos maiores" : "Modelos disponíveis", rest.isEmpty() ? "Todos já estão no aparelho" : complete ? "Opcionais" : "Consultar o catálogo", b -> {
            for (String p : ModelPacks.PACKS) if (complete || !p.equals(recommended)) Ui.add(b, packCard(p, snap.totalRamMb, ModelPacks.budgetFor(p, smart, advanced), false));
            for (ModelSpec s : rest) Ui.add(b, modelCard(s));
        }));
        col.addView(Ui.fold(this, R.drawable.ic_model, "Modelos instalados", here.isEmpty() ? "Nenhum ainda" : here.size() + (here.size() == 1 ? " modelo · conferir ou remover" : " modelos · conferir ou remover"), b -> {
            if (here.isEmpty()) b.addView(Ui.muted(this, "Sem nenhum, continuo com comandos, contas, memórias e documentos."));
            for (ModelSpec s : here) Ui.add(b, modelCard(s));
        }));
        col.addView(Ui.switchRow(this, R.drawable.ic_wifi, "Baixar apenas por Wi-Fi", on -> on ? "Não usa os dados móveis" : "Pode usar os dados móveis", core.prefs.getBoolean("models_wifi_only", true),
            on -> core.prefs.edit().putBoolean("models_wifi_only", on).apply()));
        col.addView(Ui.section(this, "Armazenamento"));
        col.addView(Ui.fold(this, R.drawable.ic_modules, "Espaço utilizado", Ui.size(core.installer.usedBytes()) + " · " + Ui.size(core.installer.dir().getUsableSpace()) + " livres", this::modelStorage));
        resting(col);
        TextView foot = Ui.muted(this, "Nenhum modelo é baixado sem você tocar em baixar.");
        foot.setPadding(0, Ui.dp(this, 12), 0, 0);
        col.addView(foot);
        return root[0];
    }

    /** Large files the app no longer needs. The owner sees each one and its size before anything goes; memories and conversations are not here. */
    void freeSpace(LinearLayout col) {
        List<ModelSpec> spare = core.installer.spare(core.fullCatalog);
        long left = core.installer.leftovers(false), total = ModelPacks.bytes(spare) + left;
        if (total < 50L << 20) return;
        StringBuilder what = new StringBuilder();
        boolean talk = false;
        for (ModelSpec s : spare) { what.append("\n• ").append(title(s)).append(", ").append(Ui.size(s.sizeBytes)); talk |= Engines.isLanguageModel(s); }
        if (left > 0) what.append("\n• Cópias antigas e downloads incompletos, ").append(Ui.size(left));
        String after = talk ? "\n\nSem o modelo de conversa, comandos, agenda, memória e voz continuam no celular. Para perguntas abertas será preciso instalar um modelo ou conectar a central em Pesquisa online." : "";
        Ui.add(col, Ui.card(this, Ui.label(this, "Liberar " + Ui.size(total)), Ui.muted(this, "Modelos antigos que o aplicativo não precisa mais. Suas memórias, conversas e ajustes não são tocados."),
            Ui.actions(this, Ui.button(this, "Ver e liberar", true, v -> Ui.confirm(this, "Liberar " + Ui.size(total), "Serão apagados do celular:" + what + after, "Liberar", () -> core.ioThread.execute(() -> {
                core.engines.unloadAll();
                long gone = 0; String failed = null;
                for (ModelSpec s : spare) try { core.installer.remove(s); gone += s.sizeBytes; } catch (Exception e) { failed = title(s) + ": " + e.getMessage(); }
                gone += core.installer.leftovers(true);
                core.ai.audit.record("models", "app", "espaço liberado a pedido do dono: " + Ui.size(gone));
                toast(failed == null ? Ui.size(gone) + " liberados." : "Parte não saiu. " + failed);
                refresh();
            }))))));
    }

    private String tierLine() { return tech.elonext.ai.util.Text.capitalize(core.tier().label) + (core.tier() == core.device.tier(core.safeMode) ? " · automático" : " · escolhido por você"); }

    /** The tier starts from what Android reports; the choice only changes what is recommended and which recognizer comes first. */
    private void tierChoice(LinearLayout col) {
        final tech.elonext.ai.governor.DeviceTier[] all = {null, tech.elonext.ai.governor.DeviceTier.LIGHT, tech.elonext.ai.governor.DeviceTier.BALANCED, tech.elonext.ai.governor.DeviceTier.ADVANCED};
        tech.elonext.ai.governor.DeviceTier auto = core.device.tier(core.safeMode);
        col.addView(Ui.muted(this, core.tier().does + " Memória, calor e bateria continuam sendo medidos antes de abrir qualquer modelo."));
        if (auto == tech.elonext.ai.governor.DeviceTier.RECOVERY) return;
        String saved = core.prefs.getString(Core.TIER, "");
        int now = 0;
        String[] names = {"Automático (" + auto.label + ")", "Leve", "Equilibrado", "Avançado"};
        for (int i = 1; i < all.length; i++) if (all[i].name().equals(saved)) now = i;
        RadioGroup g = choice(names, now);
        g.setOnCheckedChangeListener((v, id) -> {
            int i = Math.max(0, checkedIndex(g));
            (i == 0 ? core.prefs.edit().remove(Core.TIER) : core.prefs.edit().putString(Core.TIER, all[i].name())).apply();
            later(this::refresh, tech.elonext.ai.design.Motion.STATE);
        });
        Ui.add(col, g);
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
            for (ModelSpec s : models) Ui.add(b, Ui.card(this, Ui.body(this, title(s)), Ui.muted(this, Ui.size(s.sizeBytes)), Ui.actions(this, Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover " + title(s),
                "Apaga este modelo do celular. Suas memórias não mudam. Para ter de volta será preciso baixar de novo.", "Remover", () -> restingRemove(() -> { core.engines.unloadAll(); core.installer.remove(s); }))))));
            for (tech.elonext.ai.knowledge.packs.KnowledgePackSpec p : packs) Ui.add(b, Ui.card(this, Ui.body(this, p.title), Ui.muted(this, Ui.size(core.packs.bytesOnDisk(p))), Ui.actions(this, Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover " + p.title,
                "Apaga este pacote do celular. Suas memórias e documentos não mudam. Para ter de volta será preciso baixar de novo.", "Remover", () -> restingRemove(() -> core.packs.remove(p.id, core.fullPackCatalog)))))));
        }));
    }

    private void restingRemove(Removal job) {
        core.ioThread.execute(() -> { try { job.run(); } catch (Exception e) { toast("Não consegui: " + e.getMessage()); } refresh(); });
    }

    private interface Removal { void run() throws Exception; }

    private void modelStorage(LinearLayout col) {
        String loaded = core.engines.loaded();
        col.addView(Ui.muted(this, "Em uso por modelos: " + Ui.size(core.installer.usedBytes()) + " de " + Ui.size(ModelPacks.modelBudgetBytes()) + "." + (AppEdition.test() ? " Na memória agora: " + (loaded == null ? "nenhum" : loaded) + "." : "")));
        if (loaded != null && AppEdition.test()) Ui.add(col, Ui.actions(this, Ui.button(this, "Descarregar da memória", false, v -> { core.engines.unloadAll(); refresh(); })));
        col.addView(Ui.muted(this, (AppEdition.test() ? "Agora: " + core.installer.dir() + ". " : "") + "Você pode mudar os modelos de pasta. Copio e confiro cada um antes de apagar o original; se algo falhar, nada muda. Versões anteriores guardadas não são levadas."));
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
                toast(found.isEmpty() ? "Não achei nenhum modelo novo nesta pasta." : "Recuperados e conferidos: " + String.join(", ", found));
            } catch (Exception ex) { toast("Não consegui: " + ex.getMessage()); }
            refresh();
        })));
        Ui.add(col, Ui.actions(this, folderButtons.toArray(new android.view.View[0])));
    }

    /** What came inside the app and is still being put in place counts as here: it is not offered for download. */
    private boolean isInstalled(String id) { return core.installer.state(id) == ModelInstaller.State.INSTALLED || core.factory.coming(id); }

    private String modelName(String id) {
        ModelSpec s = core.engines.spec(id);
        return s == null ? id : title(s);
    }

    /** The test edition names the file; the official one says what it is for. */
    private static String title(ModelSpec s) { return AppEdition.test() ? s.name : ModelNames.of(s); }

    private static String names(List<ModelSpec> models) {
        List<String> n = new ArrayList<>();
        for (ModelSpec s : models) n.add(title(s));
        return String.join(", ", n);
    }

    private static String roleName(String role) {
        switch (role == null ? "" : role) {
            case "fast": case "main": case "advanced": return "conversa";
            case "embedding": return "busca por sentido";
            case "asr": return "reconhecimento de voz";
            case "tts": return "voz neural";
            case "vad": return "detector de voz";
            case "phonemes": return "fonemas para as vozes";
            case "speaker": return "reconhecimento da sua voz";
            case "sounds": return "sons do ambiente";
            case "objects": return "objetos pela câmera";
            case "classify": return "classificação de imagens";
            case "hands": return "gestos da mão";
            case "body": return "presença e postura";
            case "denoise": return "supressão de ruído na fala";
            case "ocr": return "leitura de texto em imagens";
            case "reranker": return "busca precisa nos documentos";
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
        b.append("\nPara conversar agora: ").append(k.activeLlm.isEmpty() ? "nenhum cabe na memória livre agora" : modelName(k.activeLlm));
        if (!k.conditional.isEmpty() && AppEdition.test()) b.append("\nSó com mais memória livre: ").append(String.join("; ", k.conditional));
        if (AppEdition.test()) {
        b.append("\nRAM: ").append(k.plan.feasible ? "pico de ~" + k.plan.peakMb() + " MB num turno de voz (limite agora " + budgetMb + " MB)" : "não cabe agora: " + k.plan.reason);
        if (!k.plan.reloadedEachTurn.isEmpty()) b.append("; recarregados a cada turno: ").append(String.join(", ", k.plan.reloadedEachTurn));
        if (!k.excluded.isEmpty()) b.append("\nFora neste aparelho: ").append(String.join(", ", k.excluded));
        }
        if (!missing.isEmpty()) c.addView(Ui.actions(this, Ui.button(this, "Instalar (" + Ui.size(ModelPacks.bytes(missing)) + ")", recommended,
            v -> Ui.confirm(this, title, "Baixo e confiro um de cada vez: " + names(missing) + ".", "Instalar", () -> installAll(missing, title)))));
        c.addView(Ui.fold(this, "Detalhes", d -> d.addView(Ui.muted(this, b.toString()))));
        return c;
    }

    private View modelCard(ModelSpec s) {
        ModelInstaller.State st = core.installer.state(s.id);
        String status = downloadStatus.get(s.id);
        LinearLayout c = Ui.card(this);
        c.addView(Ui.label(this, title(s) + (s.experimental ? " (experimental)" : "")));
        c.addView(Ui.muted(this, (core.installer.comesInApp(s.id) ? "Faz parte do aplicativo" : capital(stateName(st)) + ", " + Ui.size(s.sizeBytes)) + (st == ModelInstaller.State.PAUSED ? " (" + Ui.size(core.installer.partialBytes(s)) + " baixados)" : "")));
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
                c.addView(Ui.muted(this, "Há uma versão nova. A atual continua em uso até a nova ser conferida."));
                buttons.add(Ui.button(this, "Atualizar", true, v -> installAll(Collections.singletonList(s), title(s))));
            }
            if (AppEdition.test() && Engines.isLanguageModel(s)) more.add(Ui.button(this, "Medir", false, v -> benchmark(s)));
            if (!core.installer.comesInApp(s.id)) more.add(Ui.button(this, "Verificar", false, v -> verify(s)));
            if (!core.installer.comesInApp(s.id)) {
            more.add(Ui.button(this, "Voltar à versão anterior", false, v -> core.ioThread.execute(() -> {
                try { toast(core.installer.rollback(s) ? "Versão anterior restaurada." : "Não há versão anterior guardada."); } catch (Exception e) { toast("Não consegui: " + e.getMessage()); }
                refresh();
            })));
            List<ModelSpec> needing = ModelPacks.dependents(core.catalog, s.id, this::isInstalled);
            String breaks = needing.isEmpty() ? "" : " Deixam de funcionar sem ele: " + names(needing) + ".";
            more.add(Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover modelo", "Apaga " + Ui.size(s.sizeBytes) + " do aparelho. Pode ser instalado de novo depois." + breaks, "Remover", () -> core.ioThread.execute(() -> {
                core.engines.unloadAll();
                try { core.installer.remove(s); } catch (Exception e) { toast("Não consegui: " + e.getMessage()); }
                refresh();
            }))));
            }
        }
        if (!buttons.isEmpty()) c.addView(Ui.actions(this, buttons.toArray(new View[0])));
        c.addView(Ui.fold(this, "Detalhes", d -> {
            d.addView(Ui.muted(this, roleName(s.role) + " · " + Ui.size(s.sizeBytes) + (AppEdition.test() ? " · RAM ~" + s.ramMb + " MB" + (s.quantization.isEmpty() ? "" : " · " + s.quantization) : " · " + s.name) + " · licença " + s.license + " · " + stateName(st)
            + (st == ModelInstaller.State.PAUSED ? " (" + Ui.size(core.installer.partialBytes(s)) + " baixados)" : "")));
            if (AppEdition.test()) {
                if (!s.notes.isEmpty()) d.addView(Ui.muted(this, s.notes));
                benchmarkLine(d, s);
            }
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
        if (chain.size() <= 1) { installAll(chain.isEmpty() ? Collections.singletonList(s) : chain, title(s)); return; }
        List<ModelSpec> deps = new ArrayList<>(chain.subList(0, chain.size() - 1));
        Ui.confirm(this, "Instalar junto", title(s) + " precisa também de: " + names(deps) + ". Instalar tudo (" + Ui.size(ModelPacks.bytes(chain)) + ")?", "Instalar", () -> installAll(chain, title(s)));
    }

    /** Downloads and verifies the models one after another; stops at the first pause or failure. */
    void installAll(List<ModelSpec> chain, String label) {
        long need = 0;
        for (ModelSpec s : chain) need += s.sizeBytes - core.installer.partialBytes(s);
        if (getFilesDir().getUsableSpace() < need + (256L << 20)) { Ui.info(this, "Sem espaço", "Preciso de " + Ui.size(need + (256L << 20)) + " livres. Libere espaço e tente de novo."); return; }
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
                            if ("Modelos".equals(current)) refresh();
                        });
                        downloadStatus.remove(s.id);
                        done++;
                    } catch (InterruptedIOException e) {
                        for (ModelSpec r : chain) downloadStatus.remove(r.id);
                        toast("Download pausado. Você pode continuar depois.");
                        refresh();
                        return;
                    } catch (Exception e) {
                        for (ModelSpec r : chain) downloadStatus.remove(r.id);
                        toast("Não baixei " + title(s) + ": " + e.getMessage() + (done > 0 ? " O que já chegou continua instalado." : ""));
                        refresh();
                        return;
                    }
                }
                core.indexPending();
                toast(chain.size() == 1 ? "Instalado e conferido: " + label + "." : "Tudo instalado e conferido: " + label + ".");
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
        toast("Conferindo " + title(s) + "…");
        core.ioThread.execute(() -> {
            try {
                List<String> problems = core.installer.verifyInstalled(s);
                toast(problems.isEmpty() ? "Está tudo certo com este arquivo."
                    : "Arquivo com defeito" + (AppEdition.test() ? " (" + String.join("; ", problems) + ")" : "") + ". Remova e instale de novo.");
            } catch (Exception e) { toast("Não consegui: " + e.getMessage()); }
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

    // ------------------------------------------------------------------ Aprendizado

    /** Etapa 50: the owner's vocabulary, with what is still unknown, and correction or removal of each meaning. */
    private void learnedVocabulary(LinearLayout col) {
        col.addView(Ui.label(this, "Vocabulário aprendido"));
        col.addView(Ui.muted(this, "Abreviações, gírias, apelidos e erros de digitação que aprendi com você. Ensine com \"dnv = de novo\", corrija com \"vdd não é verdade\" ou \"*palavra\" logo depois de um erro. O que eu deduzo sozinho só vale depois de 3 evidências. Sua mensagem original nunca é alterada."));
        List<tech.elonext.ai.learning.Lexicon.Entry> act = core.ai.lexicon.active();
        if (act.isEmpty()) col.addView(Ui.muted(this, "Você ainda não me ensinou nenhuma palavra."));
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
        col.addView(Ui.muted(this, "Trechos de enciclopédias que já responderam perguntas suas, com a fonte e a data. Ficam separados das suas memórias."));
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
        if (s.canarySize > 0 && AppEdition.test()) b.append("\nFrases de verificação: ").append(s.canaryCorrect).append(" de ").append(s.canarySize)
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
        Ui.add(col, Ui.card(this, Ui.label(this, "Resumo do aprendizado"), Ui.body(this, b.toString()), Ui.actions(this, undoToday)));
    }

    private static String kindName(String kind) {
        switch (kind) {
            case "vocabulary": return "vocabulário";
            case "intent_example": return "jeitos de pedir";
            case "procedure": return "procedimentos";
            case "habit_dismissed": return "hábitos dispensados";
            case "correction": return "correções";
            default: return kind;
        }
    }

    private View learning() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        Ui.intro(col, null, "Aprendo só o que você ensina, e tudo pode ser desfeito.");
        Switch pause = Ui.target(new Switch(this));
        pause.setText("Pausar aprendizado"); pause.setTextColor(Ui.TEXT);
        pause.setChecked(core.ai.learning.paused());
        pause.setOnCheckedChangeListener((CompoundButton b, boolean on) -> { core.ai.learning.setPaused(on); core.prefs.edit().putBoolean("learning_paused", on).apply(); });
        Ui.add(col, Ui.card(this, pause));
        Ui.add(col, Ui.fold(this, "Como funciona", d -> d.addView(Ui.muted(this, "Diga \"quando eu disser X, quero dizer Y\" ou, logo depois de um pedido, \"não, isso era um lembrete\". Também noto hábitos para dar sugestões. Se a correção contradiz o que eu já sabia, pergunto antes; se me faria errar outras coisas, recuso. Nada do que aprendo roda sozinho."))));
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
            String what = "pending".equals(status) ? "aguarda confirmação" : "rejected".equals(status) ? "recusada" : "você marcou como não útil";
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
            Ui.add(col, Ui.card(this, Ui.body(this, f[2]), Ui.muted(this, kindName(f[1]) + " · " + (active ? "ativo" : "desfeito")), Ui.actions(this,
                Ui.button(this, "Desfazer", false, v -> { core.ai.learning.rollback(id); refresh(); }),
                Ui.danger(this, "Apagar", v -> Ui.confirm(this, "Apagar aprendizado", "Apaga \"" + f[2] + "\". Não dá para desfazer.", "Apagar",
                    () -> { core.ai.learning.delete(id); refresh(); })))));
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
        Ui.intro(col, null, "Nenhum aplicativo se conecta sem a sua aprovação.");
        List<ClientRegistry.Client> list = core.clients.list();
        if (list.isEmpty()) Ui.add(col, Ui.body(this, "Nenhum aplicativo pediu acesso ainda."));
        if (AppEdition.test()) Ui.add(col, Ui.fold(this, "Certificado deste app", d -> { d.addView(cert); d.addView(Ui.muted(this, "SHA-256. Aplicativos conferem este valor antes de se conectar (SDK: ElonextClient).")); }));
        for (ClientRegistry.Client c : list) {
            boolean jarvis = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE.equals(c.pkg);
            LinearLayout card = Ui.card(this, Ui.label(this, jarvis ? "JARVIS" : c.pkg), Ui.body(this, clientState(c.state)),
                Ui.muted(this, (c.state == ClientRegistry.State.APPROVED ? "pode: " + capabilities(c.granted) : "pede: " + capabilities(c.requested))
                    + (AppEdition.test() ? "\n" + c.pkg + " · assinatura " + c.cert.substring(0, 16) + "…" : "")));
            boolean known = ClientRegistry.recognized(c.pkg, c.cert);
            if (!known) card.addView(Ui.body(this, "Não consegui confirmar que este é o aplicativo original. Ele não pode ser conectado."));
            else if (jarvis) card.addView(Ui.muted(this, "É o JARVIS original."));
            List<View> b = new ArrayList<>();
            if (known) b.add(Ui.button(this, c.state == ClientRegistry.State.APPROVED ? "Alterar" : "Aprovar", true, v -> approve(c)));
            if (c.state == ClientRegistry.State.APPROVED) b.add(Ui.danger(this, "Revogar", v -> { core.clients.revoke(c.pkg, c.cert); refresh(); }));
            else if (c.state == ClientRegistry.State.PENDING) b.add(Ui.button(this, "Negar", false, v -> { core.clients.deny(c.pkg, c.cert); refresh(); }));
            b.add(Ui.danger(this, "Remover", v -> { core.clients.forget(c.pkg, c.cert); refresh(); }));
            card.addView(Ui.actions(this, b.toArray(new View[0])));
            Ui.add(col, card);
        }
        // Plugins (§16): declarative manifests only; nothing in a plugin is executable code.
        col.addView(Ui.section(this, "Extensões"));
        col.addView(Ui.body(this, "Frases novas para o que o ELONEXT já sabe fazer."));
        Ui.add(col, Ui.fold(this, "O que é uma extensão", d -> d.addView(Ui.muted(this, "Um arquivo que me ensina frases novas para o que eu já faço. Não contém código. Só funciona depois que você ativa, e para se uma atualização pedir mais permissões."))));
        Ui.add(col, Ui.button(this, "Instalar de um arquivo", false, v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_PLUGIN)));
        for (tech.elonext.ai.agent.Plugins.Plugin p : core.ai.plugins.list()) {
            // Lifecycle changes are audited inside Plugins; the screen only shows the real state and its reason.
            tech.elonext.ai.agent.Plugins.State st = p.state;
            boolean on = st == tech.elonext.ai.agent.Plugins.State.ENABLED;
            boolean locked = st == tech.elonext.ai.agent.Plugins.State.REVOKED || st == tech.elonext.ai.agent.Plugins.State.QUARANTINED;
            String shown = on ? "ativo" : st == tech.elonext.ai.agent.Plugins.State.SUSPENDED ? "suspenso"
                : st == tech.elonext.ai.agent.Plugins.State.REVOKED ? "revogado" : st == tech.elonext.ai.agent.Plugins.State.QUARANTINED ? "em quarentena" : "desativado";
            LinearLayout card = Ui.card(this, Ui.label(this, p.name + " " + p.version + " · " + shown),
                Ui.muted(this, !AppEdition.test() ? p.description + (p.reason == null ? "" : "\nMotivo: " + p.reason) + "\nFrases: " + String.join(", ", p.phrases())
                    + (p.requires.isEmpty() ? "" : "\nPrecisa de: " + p.requires) + (on && core.ai.plugins.blocked(p) != null ? "\nBloqueada: " + core.ai.plugins.blocked(p) : "")
                    : p.id + "\n" + p.description + (p.reason == null ? "" : "\nmotivo: " + p.reason)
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
            b.add(Ui.danger(this, "Remover", v -> Ui.confirm(this, "Remover extensão", "Para usar de novo será preciso instalar outra vez.", "Remover",
                () -> { pluginAction(() -> core.ai.plugins.remove(p.id)); refresh(); })));
            card.addView(Ui.actions(this, b.toArray(new View[0])));
            Ui.add(col, card);
        }
        // Catalog shipped with the app: validated like a file install; installing never enables.
        col.addView(Ui.label(this, "Vieram com o aplicativo"));
        List<tech.elonext.ai.agent.Plugins.CatalogEntry> offered = core.ai.plugins.catalog(core.pluginPackages());
        if (offered.isEmpty()) col.addView(Ui.muted(this, "Nenhuma extensão disponível."));
        for (tech.elonext.ai.agent.Plugins.CatalogEntry e : offered) {
            tech.elonext.ai.agent.Plugins.Plugin p = e.offered;
            String state = e.updatable() ? "instalado " + e.installedVersion + " · atualização " + p.version : e.installed() ? "instalado" : "não instalado";
            LinearLayout card = Ui.card(this, Ui.label(this, p.name + " " + p.version + " · " + state),
                Ui.muted(this, p.description), Ui.fold(this, "O que ele usa", d -> d.addView(Ui.muted(this, tools(p.permissions) + (!AppEdition.test() ? "" : p.signer == null ? "\nsem assinatura do autor" : "\nassinado por " + p.signer.substring(0, 16) + "…")))));
            if (!e.installed() || e.updatable())
                card.addView(Ui.actions(this, Ui.button(this, e.updatable() ? "Atualizar" : "Instalar", false, v -> {
                    pluginAction(() -> {
                        tech.elonext.ai.agent.Plugins.Plugin q = core.ai.plugins.install(e.text);
                        toast(q.name + " " + q.version + " instalada" + (q.state == tech.elonext.ai.agent.Plugins.State.ENABLED ? " e ativa." : ". Para usar, toque em Ativar."));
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
        String name = tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE.equals(c.pkg) ? "JARVIS" : c.pkg;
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
        if (core.databaseRecovered) card.addView(Ui.muted(this, "Seus dados estavam com defeito e foram recuperados de uma cópia. O arquivo antigo continua guardado neste celular."));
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
                if (i.technical != null && AppEdition.test()) d.append(" (").append(i.technical).append(')');
            }
            Ui.add(c, Ui.card(this, Ui.body(this, d.toString())));
        }));
    }

    private View diagnostics() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        if (core.safeMode) Ui.add(col, Ui.card(this, Ui.body(this, "Modo seguro: o aplicativo fechou " + core.crashes.recent().size()
                + " vezes em 10 minutos. Pacotes de conhecimento e cópias automáticas estão em pausa. Conversa e comandos continuam funcionando."),
            Ui.button(this, "Sair do modo seguro", true, v -> { core.leaveSafeMode(); refresh(); })));
        tech.elonext.ai.governor.DeviceSnapshot now = core.device.snapshot();
        Ui.grid(col, Ui.tile(this, now.totalRamMb <= 0 ? "Não medida" : String.format(Ui.PT, "%.1f de %.1f GB", now.availRamMb / 1024.0, now.totalRamMb / 1024.0), "Memória livre"),
            Ui.tile(this, now.batteryPct < 0 ? "Não medida" : now.batteryPct + "%" + (now.charging ? ", carregando" : ""), "Bateria"),
            Ui.tile(this, now.thermal <= 0 ? "Normal" : now.thermal == 1 ? "Morno" : now.thermal == 2 ? "Quente" : "Muito quente", "Temperatura, segundo o Android"),
            Ui.tile(this, Ui.size(getFilesDir().getUsableSpace()), "Espaço livre"));
        LinearLayout health = Ui.column(this);
        Ui.add(col, health);
        core.ioThread.execute(() -> {   // measured now, off the main thread; the technical part stays folded
            tech.elonext.ai.diagnostics.SelfDiagnosis.Report rep = core.ai.diagnose(false);
            runOnUiThread(() -> { if (rep != null && !isDestroyed()) healthCard(health, rep); });
        });
        Ui.add(col, Ui.actions(this, Ui.button(this, "Enviar diagnóstico", true, v -> sendDiagnosis()),
            Ui.button(this, "Atualizar", false, v -> refresh()),
            Ui.button(this, "Religar o que parou", false, v -> { for (String k : new ArrayList<>(core.ai.guardian.report().keySet())) core.ai.guardian.reset(k); toast("Pronto. O que tinha parado vai tentar de novo."); refresh(); })));
        if (AppEdition.test()) technicalData(col);
        return root[0];
    }

    /** What helps to understand a problem, shown whole before it leaves: nothing the owner said, saved or opened is in it. */
    private void sendDiagnosis() {
        core.ioThread.execute(() -> {
            tech.elonext.ai.diagnostics.SelfDiagnosis.Report rep = core.ai.diagnose(false);
            StringBuilder t = new StringBuilder("ELONEXT ").append(BuildConfig.VERSION_NAME).append(" · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE).append('\n');
            if (rep != null) for (tech.elonext.ai.diagnostics.SelfDiagnosis.Item i : rep.items) t.append('\n').append(i.part).append(": ")
                .append(i.level == tech.elonext.ai.diagnostics.SelfDiagnosis.Level.OK ? "certo" : i.level == tech.elonext.ai.diagnostics.SelfDiagnosis.Level.UNKNOWN ? "não verificado" : i.problem);
            for (tech.elonext.ai.diagnostics.InstallReport.Item i : InstallCheck.run(this, core)) if (i.verdict != tech.elonext.ai.diagnostics.InstallReport.Verdict.OK) t.append('\n').append(i);
            String text = t.toString();
            runOnUiThread(() -> { if (!isDestroyed()) Ui.confirm(this, "Enviar diagnóstico", "Vai só o texto abaixo, para quem você escolher. Não inclui conversas, memórias nem documentos.\n\n" + text, "Escolher para quem",
                () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Diagnóstico do ELONEXT").putExtra(Intent.EXTRA_TEXT, text), "Enviar diagnóstico"))); });
        });
    }

    /** Test edition only (AppEdition): the measures behind each part. */
    private void technicalData(LinearLayout col) {
        StringBuilder b = new StringBuilder();
        b.append("Versão ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        b.append("Perfil do aparelho: ").append(tierLine()).append(" · arquitetura ").append(String.join(", ", Build.SUPPORTED_ABIS)).append('\n');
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
        b.append("Personagem: ").append(effects(false) == tech.elonext.ai.governor.VisualPolicy.Effects.STILL ? "parado para poupar o aparelho" : robot.moving() ? "animado" : "fora da tela ou em repouso").append(", ").append(robot.drawing()).append("\n");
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
        String measured = b.toString().trim();
        Ui.add(col, Ui.fold(this, "Dados técnicos", d -> d.addView(Ui.body(this, measured))));
        List<tech.elonext.ai.diagnostics.InstallReport.Item> inst = InstallCheck.run(this, core);
        StringBuilder ib = new StringBuilder();
        for (tech.elonext.ai.diagnostics.InstallReport.Item it : inst) ib.append(it).append('\n');
        tech.elonext.ai.diagnostics.InstallReport.Verdict iv = tech.elonext.ai.diagnostics.InstallReport.overall(inst);
        String checks = ib.toString().trim();
        Ui.add(col, Ui.fold(this, "Instalação e migração: " + (iv == tech.elonext.ai.diagnostics.InstallReport.Verdict.OK ? "tudo certo" : iv == tech.elonext.ai.diagnostics.InstallReport.Verdict.WARN ? "com avisos" : "com problema"), d -> d.addView(Ui.body(this, checks))));
        Ui.add(col, Ui.actions(this,
            Ui.button(this, "Liberar RAM", false, v -> { core.engines.unloadAll(); refresh(); }),
            Ui.button(this, "Indexar vetores pendentes", false, v -> core.ioThread.execute(() -> toast(core.indexPending() + " itens indexados.")))));
    }

    /** What was really done, newest first: when and what, from the audit record. */
    List<String[]> activity(int n) {
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("dd/MM HH:mm", Ui.PT);
        List<String[]> out = new ArrayList<>();
        for (String line : core.ai.audit.recent(AppEdition.test() ? n : n * 10)) {   // "time kind actor detail"
            String[] f = line.split(" ", 4);
            String what = AppEdition.test() ? f.length > 3 && !f[3].isEmpty() ? f[3].replace("COMPLETED", "concluído") : f[1] : ActivityText.say(f[1], f.length > 3 ? f[3] : "");
            if (what != null && out.size() < n) out.add(new String[] {when.format(new java.util.Date(Long.parseLong(f[0]))), what});
        }
        return out;
    }

    private View executions() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        List<TextView> done = new ArrayList<>();
        for (String[] f : activity(40)) {
            TextView t = Ui.muted(this, f[0] + "  " + f[1]);
            t.setPadding(0, 0, 0, Ui.dp(this, 6));
            done.add(t);
        }
        int first = Math.min(12, done.size());
        LinearLayout list = Ui.card(this, Ui.label(this, "Últimas ações"));
        for (TextView t : done.subList(0, first)) list.addView(t);
        if (done.isEmpty()) list.addView(Ui.muted(this, "Nada executado ainda."));
        Ui.add(col, list);
        if (done.size() > first) Ui.add(col, Ui.fold(this, "Ações anteriores", d -> { for (TextView t : done.subList(first, done.size())) { if (t.getParent() != null) ((ViewGroup) t.getParent()).removeView(t); d.addView(t); } }));
        if (AppEdition.test()) Ui.add(col, Ui.card(this, Ui.label(this, "Tempo de resposta (últimos 30 dias)"), Ui.body(this, evidenceText(core.ai.evidence(30))),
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
    private boolean reduceMotion() { return !android.animation.ValueAnimator.areAnimatorsEnabled() || core.prefs.getBoolean(CALM, false); }

    /** Nothing may move now: the owner's choice, a game, heat, battery saver or little memory. */
    boolean still() { return effects(false) == tech.elonext.ai.governor.VisualPolicy.Effects.STILL; }

    /** What moves on the screen asks again whether it may. */
    void motionChanged() { robot.restart(); capsule.restart(); }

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
        col.addView(Ui.label(this, "Frases das extensões ativas"));
        Ui.add(col, Ui.card(this, Ui.muted(this, caps.isEmpty() ? "Nenhuma extensão ativa." : String.join("\n", caps))));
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
        col.addView(Ui.body(this, "Qual parte cuidou de cada pedido. Um comando simples vai direto para a execução."));
        List<tech.elonext.ai.agent.Team.Run> runs = core.ai.team.recent(12);
        col.addView(Ui.section(this, "Últimos pedidos"));
        if (runs.isEmpty()) col.addView(Ui.muted(this, "Nenhum desde que o aplicativo abriu."));
        java.text.DateFormat hm = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Ui.PT);
        for (tech.elonext.ai.agent.Team.Run r : runs) {
            col.addView(Ui.muted(this, hm.format(new java.util.Date(r.time)) + "  " + r.names()));
            for (tech.elonext.ai.agent.Team.Assignment a : r.steps)   // a plan: who did each step and how it ended
                col.addView(Ui.muted(this, "    " + a.role.name + ": " + a.step + (a.status == tech.elonext.neural.api.Outcome.Status.COMPLETED ? "" : " (não concluído" + (a.detail.isEmpty() ? "" : ": " + a.detail) + ")")));
        }
        for (tech.elonext.ai.agent.Team.Kind k : new tech.elonext.ai.agent.Team.Kind[] {tech.elonext.ai.agent.Team.Kind.SPECIALIST, tech.elonext.ai.agent.Team.Kind.SUBAGENT})
            Ui.add(col, Ui.fold(this, k == tech.elonext.ai.agent.Team.Kind.SPECIALIST ? "Partes principais" : "Partes de apoio", d -> {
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
        for (Navigation.Section c : Navigation.SECTIONS) for (Navigation.Item i : c.items) if (i.sensitive) which.append(which.length() == 0 ? "" : ", ").append(i.title);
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
        col.addView(Ui.section(this, "Tema"));
        String themePref = core.prefs.getString("theme", "escuro");
        Ui.add(col, Ui.segmented(this, new String[] {"Escuro", "Claro", "Automático"},
            "claro".equals(themePref) ? "Claro" : "auto".equals(themePref) ? "Automático" : "Escuro",
            pick -> { core.prefs.edit().putString("theme", "Claro".equals(pick) ? "claro" : "Automático".equals(pick) ? "auto" : "escuro").apply(); recreate(); }));
        col.addView(Ui.section(this, "Personagem"));
        boolean still = effects(false) == tech.elonext.ai.governor.VisualPolicy.Effects.STILL;
        Ui.add(col, Ui.muted(this, (still ? "Agora ele está parado para poupar o aparelho. " : "") + "Ele se move só enquanto está na tela. Fica parado com as animações desligadas no Android, na economia de bateria, em jogos, com o aparelho quente ou com pouca memória."));
        return root[0];
    }

    // ------------------------------------------------------------------ Desempenho

    private View performance() {
        View[] root = new View[1];
        LinearLayout col = page(root);
        RadioGroup prof = new RadioGroup(this);
        String[][] profiles = {{"AUTO", "Automático"}, {"ECONOMIC", "Econômico"}, {"SMART", "Inteligente"}, {"ADVANCED", "Avançado"}, {"WORK", "Trabalho"}, {"REST", "Descanso"}, {"GAMER", "Jogo"}, {"THERMAL", "Celular quente"}};
        for (String[] p : profiles) {
            RadioButton rb = new RadioButton(this);
            rb.setText(p[1]); rb.setTextColor(Ui.TEXT); rb.setTag(p[0]); rb.setMinHeight(Ui.dp(this, 48));
            prof.addView(rb);
            if (core.ai.profile().name().equals(p[0])) rb.setChecked(true);
        }
        prof.setOnCheckedChangeListener((g, id) -> core.setProfile(ResourceGovernor.Profile.valueOf((String) g.findViewById(id).getTag())));
        col.addView(Ui.section(this, "Perfil de uso"));
        Ui.add(col, Ui.card(this, prof));
        Ui.add(col, Ui.fold(this, "O que muda em cada perfil", d -> d.addView(Ui.muted(this, "Automático escolhe sozinho. Econômico poupa bateria. Avançado usa mais o celular e responde melhor. Trabalho lê documentos longos. Descanso faz só o essencial. Jogo e Celular quente reduzem tudo ao mínimo.\nVocê também pode dizer \"modo trabalho\" ou \"volta ao modo automático\". Com o celular quente, eu sempre reduzo."
            + (AppEdition.test() ? "\nAgora: " + core.ai.budget() : "")))));

        Ui.add(col, Ui.fold(this, "Jogos", this::gameSettings));
        if (AppEdition.test() || EngineBinary.gpuOn(this) || EngineBinary.npuOn(this)) Ui.add(col, Ui.fold(this, "Aceleração", this::gpuSettings));   // who turned it on can still turn it off
        return root[0];
    }

    private void gameSettings(LinearLayout col) {
        GameWatcher games = core.device.games;
        col.addView(Ui.muted(this, games.allowed()
            ? "No perfil Automático, quando um jogo abre eu reduzo o que faço para não atrapalhar. Reconheço o que o Android marca como jogo e o que você acrescentar abaixo."
            : "Para saber que um jogo abriu, libere o \"Acesso ao uso\" para o " + getApplicationInfo().loadLabel(getPackageManager()) + " na tela do Android. Leio só o nome do aplicativo aberto. Sem isso, escolha o perfil Jogo quando for jogar."));
        Switch detect = Ui.target(new Switch(this));
        detect.setText("Perceber quando um jogo abre"); detect.setTextColor(Ui.TEXT);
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
        EditText ways = Ui.input(this, "Tratamentos: senhor, senhora, meu rei, princesa… (vazio = nenhum)", false); ways.setText(String.join(", ", p.treatments));
        EditText called = Ui.input(this, "Respostas quando você me chama, uma por linha (opcional)", true); called.setText(String.join("\n", p.wakeReplies));
        Ui.add(col, ways); Ui.add(col, called);
        Personality.Profile[] all = Personality.Profile.values();
        String[] manners = new String[all.length];
        for (int i = 0; i < all.length; i++) manners[i] = all[i].label + ": " + all[i].about.toLowerCase(java.util.Locale.ROOT);
        RadioGroup manner = choice(manners, p.profile.ordinal());
        col.addView(Ui.muted(this, "Personalidade")); Ui.add(col, manner);
        col.addView(Ui.muted(this, "Os ajustes abaixo valem para \"Do meu jeito\"."));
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
            n.treatments = Personality.list(ways.getText().toString(), 8, 40);
            n.wakeReplies = Personality.phrases(called.getText().toString());
            n.formality = selected(form); n.length = selected(len); n.humor = selected(hum);
            n.apply(all[selected(manner)]);
            core.ai.setPersonality(n);
            if (!n.assistantName.equals(p.assistantName)) core.answersTo(n.assistantName);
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
        web.setText("Pesquisar na Wikipédia quando eu não souber"); web.setTextColor(Ui.TEXT);
        web.setChecked(core.ai.onlineSearch());
        web.setOnCheckedChangeListener((b, on) -> core.ioThread.execute(() -> core.ai.setOnlineSearch(on)));
        Ui.add(col, Ui.card(this, web, Ui.muted(this, "Pergunto antes de cada pesquisa e mostro as palavras que vão sair do celular. Memórias, documentos e conversas não saem. A resposta diz a fonte e a data, e o trecho fica guardado para depois.")));

        core.nexus.show(this, col);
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
                core.ioThread.execute(() -> { core.ai.clearConversation(); core.voice().forgetTurns(); runOnUiThread(() -> { chatView = null; toast("Histórico de conversas apagado (memórias continuam)."); }); })))));

        Ui.add(col, Ui.danger(this, "Apagar todos os meus dados", v -> guarded("Apagar todos os seus dados", () -> Ui.confirm(this, "Apagar todos os meus dados",
            "Apaga conversas, memórias e o histórico delas, documentos da biblioteca, aprendizados, lembretes, os cadastros da sua voz e do seu rosto e as cópias guardadas aqui. "
                + "Ficam os modelos instalados, os aplicativos conectados, os ajustes e o registro do que foi feito, com este apagamento. Arquivos que você exportou continuam onde estão" + (core.nexus.client.registered() ? ", e a sua conta na central se apaga em Pesquisa online" : "") + ". Não dá para desfazer.",
            "Apagar tudo", () -> core.aiThread.execute(() -> {
                int n = core.ai.eraseAllPersonalData("dono");
                PlaceWatcher.sync(this, core);   // T64: no place routine left, the location updates stop
                core.voice().clearSpeaker();
                core.voice().forgetTurns();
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
                    + (r.ocrText.isEmpty() ? "" : "\n\nTexto lido:\n" + r.ocrText) + (AppEdition.test() ? "\n\n" + r.summary() : "");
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
            bubble(true, "Arquivo: " + name, null);
            if (type != null && type.startsWith("image/")) {
                if (!core.vision().understandingAvailable() && core.vision().ocrModel() == null) { attachFromChat = false; bubble(false, "Para entender imagens, instale o entendimento de imagens ou a leitura de textos em Capacidades › Modelos. Nada saiu do celular.", null); return; }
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
            toast("Importando e conferindo…");
            core.ioThread.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    core.installer.importLocal(s, in);
                    toast(title(s) + ": importado e conferido.");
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
                    String doubt = p.uncertainLines().isEmpty() ? "" : "\n\nAlgumas linhas estavam difíceis de ler. Confira o que for importante.";
                    runOnUiThread(() -> Ui.info(this, "Texto da imagem", text + (AppEdition.test() ? "\n\n" + meta : doubt)));
                } catch (Exception e) { toast("Não consegui ler: " + e.getMessage()); }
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
                    byte[] json = Personal.pack(core, new tech.elonext.ai.memory.Backup(core.ai).exportJson()).getBytes(StandardCharsets.UTF_8);
                    out.write(pass == null ? json : tech.elonext.ai.security.SealedBox.seal(json, pass));
                    core.ai.audit.record("memory", "app", "memórias exportadas para arquivo escolhido pelo proprietário" + (pass == null ? " (sem criptografia)" : " (AES-256-GCM com senha)"));
                    toast(pass == null ? "Cópia exportada sem senha. Quem tiver o arquivo consegue ler: guarde em local seguro."
                        : "Cópia exportada com senha. Sem ela ninguém abre o arquivo, nem nós.");
                } catch (Exception e) { toast("Não consegui exportar: " + e.getMessage()); }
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
                    toast(p.name + " instalada" + (p.state == tech.elonext.ai.agent.Plugins.State.ENABLED ? " e ativa." : ". Para usar, ative em Ajustes › Privacidade › Aplicativos conectados."));
                } catch (IllegalArgumentException e) { toast("Extensão recusada: " + e.getMessage()); }
                catch (Exception e) { toast("Extensão não instalada: " + e.getMessage()); }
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
                        catch (Exception e) { toast("Não consegui importar: " + e.getMessage()); }
                        finally { java.util.Arrays.fill(pass, '\0'); }
                    })));
                } catch (Exception e) { toast("Não consegui importar: " + e.getMessage()); }
            });
        }
    }

    /** Passphrase held only between the dialog and the file picker's answer, then wiped. */
    private char[] exportPassphrase;

    private void importMemories(byte[] json) {
        try {
            String copy = new String(json, StandardCharsets.UTF_8);
            tech.elonext.ai.memory.Backup.Result r = new tech.elonext.ai.memory.Backup(core.ai).restore(copy);
            boolean mine = Personal.unpack(core, copy);
            core.ai.audit.record("memory", "app", "cópia restaurada: " + r.added + " itens novos, " + r.kept + " mantidos");
            Reminders.schedule(this);
            RoutineRunner.schedule(this, core);
            toast(r.added == 0 && r.kept == 0 ? mine ? "Seus nomes, sua voz e seu jeito de responder voltaram." : "Tudo o que está na cópia já estava aqui." : r.added + " itens restaurados."
                + (r.kept == 0 ? "" : " " + r.kept + (r.kept == 1 ? " memória atual é diferente da cópia e foi mantida." : " memórias atuais são diferentes da cópia e foram mantidas.")));
        } catch (Exception e) { toast("Não consegui importar: " + e.getMessage()); }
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
        box.addView(Ui.muted(this, export ? "Sem a senha ninguém abre o arquivo, nem você, e não há como recuperá-la. Deixe vazio para exportar sem proteção."
            : "Este arquivo tem senha. Digite a que você criou ao exportar."));
        box.addView(a);
        if (export) box.addView(b);
        Ui.dialog(this).setTitle(export ? "Proteger a exportação" : "Abrir arquivo com senha").setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar", (d, w) -> {
                String p1 = a.getText().toString(), p2 = b.getText().toString();
                if (export && p1.isEmpty() && p2.isEmpty()) { then.accept(null); return; }
                if (export && !p1.equals(p2)) { toast("As senhas não conferem."); return; }
                if (p1.length() < 8) { toast("A senha precisa de pelo menos 8 caracteres."); return; }
                then.accept(p1.toCharArray());
            }).show();
    }
}
