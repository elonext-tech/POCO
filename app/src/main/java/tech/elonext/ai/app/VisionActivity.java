package tech.elonext.ai.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import tech.elonext.ai.vision.owner.FaceQuality;
import tech.elonext.ai.vision.owner.OwnerConsent;
import tech.elonext.ai.vision.owner.OwnerEnrollment;
import tech.elonext.ai.vision.owner.OwnerFace;
import tech.elonext.ai.vision.owner.OwnerProfile;

/**
 * The camera on request: the image, one short line and two buttons (switch and close). Each request looks at one
 * picture, answered on the device and spoken; a tap on the image asks again. The camera closes when the owner leaves,
 * when the screen locks, on "fecha a câmera" or after a minute without use. Nothing is written to disk, except, in the
 * owner's voluntary face enrollment (started only from the Control Center, after consent), the encrypted vectors of
 * their face (OwnerFaceStore); the pictures themselves are discarded there too.
 */
public final class VisionActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int REQ_CAMERA = 1;
    private static final long IDLE_MS = 60_000;
    /** The open session, for commands that arrive by voice or text while it is on screen. */
    @android.annotation.SuppressLint("StaticFieldLeak")   // cleared in finish() and onDestroy()
    static volatile VisionActivity open;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable idle = this::finish;
    private Core core;
    private TextureView view;
    private TextView state;
    private volatile CameraSession camera;
    private OrientationEventListener turning;
    private Size size;
    private boolean front, resumed, asking, looking;
    private String action = "look", question;
    /** Time to hear the request and turn the head. */
    private static final long PRESENCE_MS = 3200;
    /** The face enrollment in progress ("enroll" action), or null. */
    private OwnerEnrollment enrolling;
    /** Hand signs, only while this screen is open and the owner turned them on here. */
    private LiveVision live;
    private boolean gestures;
    private android.widget.ImageView hand;
    /** The answer stopped by an open hand, said again after the thumb up. */
    private String paused;
    private volatile String said;
    private long consentAt;
    /** Objetivo 18: a picture the owner shared from another app ("picture" action); no camera while it is shown. */
    private android.net.Uri picture;
    private String pictureType;
    private ImageView still;
    /** Answers of an older request, or of a closed session, are dropped. */
    private volatile int turn;

    /** The owner's face enrollment, after they accepted {@link OwnerConsent#TEXT} at {@code consentAt}. */
    static Intent enroll(android.content.Context c, long consentAt) {
        return intent(c, "enroll", "front", null).putExtra("consentAt", consentAt);
    }

    static Intent intent(android.content.Context c, String action, String lens, String question) {
        return new Intent(c, VisionActivity.class).putExtra("action", action).putExtra("lens", lens).putExtra("question", question)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    /** A picture shared from another app (ShareEntry): the vision flow on it, without the camera. */
    static Intent picture(android.content.Context c, android.net.Uri uri, String mime) {
        return new Intent(c, VisionActivity.class).putExtra("action", "picture").setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        core = Core.get(this);
        Ui.apply(Ui.choose(this, core.prefs.getString("theme", "escuro")));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // for as long as the session lasts, at most a minute idle
        setTitle("Visão");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        view = new TextureView(this);
        view.setSurfaceTextureListener(this);
        view.setContentDescription("Imagem da câmera. Toque para eu olhar de novo.");
        view.setOnClickListener(v -> { if (enrolling != null) sample(); else look(action, question); });
        root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        still = new ImageView(this);
        still.setScaleType(ImageView.ScaleType.FIT_CENTER);
        still.setBackgroundColor(Ui.BG);
        still.setContentDescription("Imagem compartilhada. Toque para eu olhar de novo.");
        still.setOnClickListener(v -> showPicture());
        still.setVisibility(View.GONE);
        root.addView(still, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = Ui.stack(this);
        bar.setBackgroundColor(tech.elonext.ai.design.Palette.alpha(Ui.BG, 0xD9));
        int p = Ui.dp(this, 16);
        bar.setPadding(p, p, p, p);
        state = Ui.text(this, "Abrindo a câmera…", 16, Ui.TEXT, false);
        state.setGravity(Gravity.CENTER_HORIZONTAL);
        state.setMaxLines(9);
        state.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(state, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout buttons = Ui.row(this);
        buttons.setGravity(Gravity.CENTER);
        int b = Ui.dp(this, 56), gap = Ui.dp(this, 20);
        LinearLayout.LayoutParams one = new LinearLayout.LayoutParams(b, b), two = new LinearLayout.LayoutParams(b, b), mid = new LinearLayout.LayoutParams(b, b);
        two.setMarginStart(gap);
        mid.setMarginStart(gap);
        buttons.addView(Ui.iconButton(this, R.drawable.ic_camera_switch, "Trocar de câmera", false, v -> command("switch", null, null)), one);
        hand = Ui.iconButton(this, R.drawable.ic_hand, "Ligar gestos", false, v -> setGestures(!gestures));
        buttons.addView(hand, mid);
        gestures = core.prefs.getBoolean("camera_gestures", false);
        buttons.addView(Ui.iconButton(this, R.drawable.ic_close, "Encerrar a câmera", false, v -> finish()), two);
        LinearLayout.LayoutParams rows = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rows.topMargin = Ui.dp(this, 14);
        bar.addView(buttons, rows);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        root.setOnApplyWindowInsetsListener((v, in) -> {   // edge to edge on Android 15+: the buttons stay above the gesture bar
            int bottom = Build.VERSION.SDK_INT >= 30 ? in.getInsets(android.view.WindowInsets.Type.systemBars()).bottom : in.getSystemWindowInsetBottom();
            bar.setPadding(p, p, p, p + bottom);
            return in;
        });
        setContentView(root);
        turning = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int d) { CameraSession c = camera; if (c != null && d != ORIENTATION_UNKNOWN) c.held(d); }
        };
        take(getIntent());
        showGestures();
        open = this;
    }

    private void take(Intent i) {
        String a = i.getStringExtra("action");
        if ("picture".equals(a) && i.getData() != null) {
            picture = i.getData();
            pictureType = i.getType();
            action = "look";
            question = null;
            return;
        }
        picture = null;
        if ("enroll".equals(a)) {
            consentAt = i.getLongExtra("consentAt", 0);
            front = true;
            if (enrolling != null) enrolling.cancel();
            enrolling = null;
            action = "enroll";
            question = null;
            return;
        }
        action = "read".equals(a) || "presence".equals(a) ? a : "look";
        question = i.getStringExtra("question");
        front = "front".equals(i.getStringExtra("lens"));
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if ("picture".equals(i.getStringExtra("action")) && i.getData() != null) {
            take(i);
            stop();
            showPicture();
            return;
        }
        if ("enroll".equals(i.getStringExtra("action"))) {
            take(i);
            stop();
            if (resumed && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
            return;
        }
        String lens = i.getStringExtra("lens");
        String a = i.getStringExtra("action");
        command("read".equals(a) || "presence".equals(a) ? a : "look", lens, i.getStringExtra("question"));
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        rest();
        if (picture != null) { if (!looking && still.getVisibility() != View.VISIBLE) showPicture(); return; }   // no camera for a shared picture
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { if (camera == null) start(); }
        else if (!asking) { asking = true; state.setText("Preciso da câmera para olhar."); requestPermissions(new String[] {Manifest.permission.CAMERA}, REQ_CAMERA); }
    }

    @Override public void onRequestPermissionsResult(int req, String[] names, int[] results) {
        super.onRequestPermissionsResult(req, names, results);
        asking = false;
        if (req != REQ_CAMERA || results.length == 0) { finish(); return; }
        if (results[0] == PackageManager.PERMISSION_GRANTED) { if (resumed && camera == null) start(); return; }
        String no = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) ? "Sem a sua autorização eu não abro a câmera."
            : "A câmera está bloqueada para mim. Libere em Ajustes do Android, Aplicativos, ELONEXT, Permissões.";
        Toast.makeText(this, no, Toast.LENGTH_LONG).show();
        core.ioThread.execute(() -> VisionAnswer.speak(core, no));
        finish();
    }

    /** Leaving the front for any reason turns the camera off at once. */
    @Override protected void onPause() { resumed = false; stop(); super.onPause(); }

    /** Another app, the home screen or the lock screen: the session is over, unless Android is asking for the permission. */
    @Override protected void onStop() { super.onStop(); if (!asking) finish(); }

    @Override public void finish() {
        if (open == this) open = null;
        SceneEyes.forget();
        turn++;
        ui.removeCallbacksAndMessages(null);
        stop();
        if (looking) { looking = false; core.vision().cancel(); }
        if (enrolling != null) { enrolling.cancel(); enrolling = null; }
        super.finish();
    }

    @Override protected void onDestroy() { if (open == this) open = null; stop(); super.onDestroy(); }

    @Override public boolean dispatchTouchEvent(MotionEvent e) { if (!looking) rest(); return super.dispatchTouchEvent(e); }

    /** Restarts the minute after which an unused camera closes. */
    private void rest() { ui.removeCallbacks(idle); ui.postDelayed(idle, IDLE_MS); }

    private void start() {
        if (picture != null) return;
        SurfaceTexture st = view.getSurfaceTexture();
        if (st == null) return;   // onSurfaceTextureAvailable calls again
        CameraSession[] mine = new CameraSession[1];
        boolean signs = gestures && !"enroll".equals(action) && LiveVision.missing(core) == null;
        mine[0] = camera = new CameraSession(this, signs, why -> ui.post(() -> { if (camera == mine[0]) broken(why); }));
        camera.open(front, st, s -> ui.post(() -> { size = s; fit(); }));
        if (turning.canDetectOrientation()) turning.enable();
        if (signs) {
            LiveVision[] l = new LiveVision[1];
            l[0] = live = new LiveVision(core, () -> looking, new LiveVision.Listener() {
                @Override public void onGesture(tech.elonext.ai.vision.scene.GestureControl.Command c) { ui.post(() -> { if (live == l[0]) gesture(c); }); }
                @Override public void onStopped(String why) { ui.post(() -> { if (live == l[0]) { live = null; Toast.makeText(VisionActivity.this, why, Toast.LENGTH_LONG).show(); } }); }
            });
            live.start(camera);
            core.ai.audit.record("vision", "app", "gestos pela câmera ligados pelo dono; nenhuma imagem é guardada");
        }
        if ("enroll".equals(action)) beginEnrollment(); else look(action, question);
    }

    /** Turns the hand signs on or off, by the button here or by a hook of the app; needs the camera reopened. */
    void setGestures(boolean want) {
        if (enrolling != null) { state.setText("No cadastro do rosto os gestos ficam desligados."); return; }
        String no = want ? LiveVision.missing(core) : null;
        if (no != null) { state.setText(no); rest(); return; }
        gestures = want;
        core.prefs.edit().putBoolean("camera_gestures", want).apply();
        showGestures();
        Toast.makeText(this, want ? "Gestos: mão aberta pausa, joia continua, dois dedos interrompem e punho fechado encerra." : "Gestos desligados.", Toast.LENGTH_LONG).show();
        if (camera == null) return;
        turn++;
        if (looking) { looking = false; core.vision().cancel(); }
        stop();
        if (resumed) start();
    }

    private void showGestures() {
        hand.setContentDescription(gestures ? "Desligar gestos" : "Ligar gestos");
        hand.setImageTintList(android.content.res.ColorStateList.valueOf(gestures ? Ui.ACCENT : Ui.TEXT));
    }

    /** A held hand sign. None of them reaches anything outside this screen, so nothing sensitive depends on a gesture. */
    private void gesture(tech.elonext.ai.vision.scene.GestureControl.Command c) {
        rest();
        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        switch (c) {
            case END: core.voice().interrupt(); finish(); break;
            case PAUSE:
                if (!core.voice().speaking()) break;   // nothing to pause
                paused = said;
                core.voice().interrupt();
                state.setText("Pausei. Faça joia para eu continuar.");
                break;
            case CONTINUE:
                if (paused != null) { String again = paused; paused = null; state.setText(again); core.ioThread.execute(() -> VisionAnswer.speak(core, again)); }
                else if (!looking && !core.voice().speaking() && tech.elonext.ai.vision.scene.GestureControl.mayConfirm(c, tech.elonext.neural.api.Risk.READ_ONLY)) look(action, question);
                break;
            case INTERRUPT:
                paused = null;
                core.voice().interrupt();
                if (looking) { turn++; looking = false; core.vision().cancel(); }
                state.setText("Parei.");
                break;
            default: break;
        }
    }

    private void stop() {
        LiveVision l = live;
        live = null;
        if (l != null) l.stop();
        turning.disable();
        CameraSession c = camera;
        camera = null;
        if (c != null) c.close();
    }

    private void broken(String why) {
        turn++;
        looking = false;
        stop();
        state.setText(why);
        core.ioThread.execute(() -> VisionAnswer.speak(core, why));
        rest();
    }

    /** A request while the session is open, from any thread: look, read, switch, gestures_on, gestures_off or close. */
    void command(String what, String lens, String ask) {
        ui.post(() -> {
            if (isFinishing()) return;
            if ("close".equals(what)) { finish(); return; }
            if ("gestures_on".equals(what) || "gestures_off".equals(what)) { setGestures(what.endsWith("on")); return; }
            if (enrolling != null && "switch".equals(what)) { state.setText("No cadastro do rosto eu uso só a câmera da frente."); return; }
            if (enrolling != null) { enrolling.cancel(); enrolling = null; }   // the owner asked for something else
            if (picture != null) {   // a camera request leaves the shared picture
                picture = null;
                still.setVisibility(View.GONE);
                still.setImageDrawable(null);
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED && !asking) {
                    asking = true; requestPermissions(new String[] {Manifest.permission.CAMERA}, REQ_CAMERA);
                }
            }
            boolean to = "switch".equals(what) ? !front : lens == null ? front : "front".equals(lens);
            if (!"switch".equals(what)) { action = what; question = ask; }
            if (to != front || camera == null) {
                front = to;
                stop();
                if (resumed && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
            } else look(action, question);
        });
    }

    /** One more picture for the owner to keep; false when the camera is not open. The receiver owns the bytes. */
    boolean picture(java.util.function.Consumer<byte[]> got) {
        CameraSession c = camera;
        if (c == null || enrolling != null) return false;
        ui.post(this::rest);
        c.shoot(got);
        return true;
    }

    private void look(String what, String ask) {
        CameraSession c = camera;
        if (c == null) return;
        if ("presence".equals(what)) { presence(c); return; }
        if (core.nexus.undecided() && VisionAnswer.goesOut(core, what, front, ask)) { core.nexus.consent(this, () -> look(what, ask)); return; }
        int mine = ++turn;
        if (looking) core.vision().cancel();
        looking = true;
        ui.removeCallbacks(idle);
        state.setText("read".equals(what) ? "Lendo…" : "Olhando…");
        paused = null;
        boolean face = front;
        tech.elonext.ai.vision.scene.SceneQuestion q = "read".equals(what) ? null : SceneEyes.parse(ask);
        if (q == null || q.kind != tech.elonext.ai.vision.scene.SceneQuestion.Kind.MOVEMENT) { c.shoot(image -> answer(image, null, mine, what, face, ask)); return; }
        c.shoot(first -> ui.postDelayed(() -> {   // movement needs two moments
            if (mine == turn && camera == c) c.shoot(image -> answer(image, first, mine, what, face, ask)); else java.util.Arrays.fill(first, (byte) 0);
        }, 700));
    }

    private void answer(byte[] image, byte[] earlier, int mine, String what, boolean face, String ask) {
        core.ioThread.execute(() -> {
            String text;
            boolean answered = false;
            try {
                if (mine != turn) return;
                text = VisionAnswer.camera(core, image, earlier, what, face, ask);
                answered = true;
                core.ai.audit.record("vision", "app", "uma imagem da câmera vista a pedido e descartada");
            } catch (Exception e) {
                core.ai.audit.record("vision", "app", "imagem da câmera não analisada: " + e.getMessage());
                text = e instanceof Nexus.Unseen ? e.getMessage() : "Não consegui entender a imagem agora. Tente de novo.";
            } finally {
                java.util.Arrays.fill(image, (byte) 0);
                if (earlier != null) java.util.Arrays.fill(earlier, (byte) 0);
            }
            if (mine != turn) return;
            String said = text;
            this.said = text;
            // What the camera saw becomes the subject of the conversation ("o que você sabe sobre isso?"); only the
            // answer text and the question go there, never the picture. Failures are not noted.
            if (answered) core.aiThread.execute(() -> core.ai.noteSeen(ask, said));
            ui.post(() -> { if (mine == turn) { looking = false; state.scrollTo(0, 0); state.setText(said); rest(); } });
            VisionAnswer.speak(core, said);
        });
    }

    /** Module 54: three looks with the turns drawn now. Only the points of the face are compared; no picture is kept. */
    private void presence(CameraSession c) {
        int mine = ++turn;
        if (looking) core.vision().cancel();
        ui.removeCallbacks(idle);
        OwnerRecognition owner = new OwnerRecognition(core);
        String no = !front ? "Para conferir sua presença eu uso a câmera da frente." : owner.model() == null ? "Para isso, baixe o reconhecimento do dono em Ajustes › Dispositivos e atualizações › Armazenamento."
            : !owner.store.exists() ? tech.elonext.ai.vision.owner.OwnerMatcher.Verdict.NOT_ENROLLED.message : null;
        action = "look";
        question = null;
        if (no != null) { looking = false; state.setText(no); core.ioThread.execute(() -> VisionAnswer.speak(core, no)); rest(); return; }
        looking = true;
        tech.elonext.ai.vision.owner.PresenceCheck check = new tech.elonext.ai.vision.owner.PresenceCheck(new java.security.SecureRandom());
        ask(c, owner, check, mine, check.prompt());
    }

    /** Says what to do, gives time for it, looks once and goes on from the verdict. */
    private void ask(CameraSession c, OwnerRecognition owner, tech.elonext.ai.vision.owner.PresenceCheck check, int mine, String say) {
        state.setText(say);
        core.ioThread.execute(() -> VisionAnswer.speak(core, say));
        ui.postDelayed(() -> {
            if (mine != turn || camera != c) return;
            c.shoot(image -> core.ioThread.execute(() -> {
                tech.elonext.ai.vision.owner.PresenceCheck.Step st;
                try {
                    if (mine != turn) return;
                    st = owner.presence(image, check);
                } catch (Exception e) {
                    core.ai.audit.record("vision", "app", "prova de presença falhou: " + e.getClass().getSimpleName());
                    ui.post(() -> { if (mine == turn) { looking = false; state.setText("Não consegui conferir agora."); rest(); } });
                    return;
                } finally { java.util.Arrays.fill(image, (byte) 0); }
                ui.post(() -> {
                    if (mine != turn) return;
                    if (!st.over()) { ask(c, owner, check, mine, st.message); return; }
                    looking = false;
                    said = st.message;
                    state.setText(st.message);
                    core.ioThread.execute(() -> VisionAnswer.speak(core, st.message));
                    rest();
                });
            }));
        }, PRESENCE_MS);
    }

    /** Starts the enrollment once the front camera is on: consent first, the model installed, then five taps. */
    private void beginEnrollment() {
        String why = null;
        if (consentAt <= 0) why = "O cadastro do rosto começa em Capacidades › Identidade › Meu rosto, depois que você concorda.";
        else if (new OwnerRecognition(core).model() == null) why = "Para cadastrar seu rosto, baixe o reconhecimento do dono em Ajustes › Dispositivos e atualizações › Armazenamento.";
        if (why != null) { action = "look"; state.setText(why); String w = why; core.ioThread.execute(() -> VisionAnswer.speak(core, w)); rest(); return; }
        enrolling = new OwnerEnrollment(OwnerConsent.given(consentAt), OwnerRecognition.modelId(new OwnerRecognition(core).model()), OwnerEnrollment.SAMPLES);
        String first = "Cadastro do rosto: 5 fotos, só você na imagem. " + enrolling.prompt() + " Toque na imagem para cada foto.";
        view.setContentDescription("Imagem da câmera da frente. Toque para tirar a foto do cadastro.");
        state.setText(first);
        core.ioThread.execute(() -> VisionAnswer.speak(core, first));
        rest();
    }

    /** One enrollment picture: judged on the device, only its vector is kept (and only when accepted). */
    private void sample() {
        CameraSession c = camera;
        OwnerEnrollment en = enrolling;
        if (c == null || en == null || looking) return;
        int mine = ++turn;
        looking = true;
        ui.removeCallbacks(idle);
        state.setText("Olhando…");
        OwnerRecognition owner = new OwnerRecognition(core);
        c.shoot(image -> core.ioThread.execute(() -> {
            String text;
            boolean done = false;
            try {
                if (mine != turn) return;
                OwnerFace.Observation o = owner.observe(image, FaceQuality.Rules.enrollment());
                OwnerEnrollment.Step st;
                try { st = en.offer(o); } finally { o.wipe(); }
                text = st.outcome == OwnerEnrollment.Outcome.ACCEPTED && !en.complete() ? st.message + " (" + st.collected + " de " + st.needed + ")" : st.message;
                if (en.complete()) {
                    OwnerProfile p = en.finish(System.currentTimeMillis());
                    try { owner.store.save(p); } finally { p.wipe(); }
                    core.ai.audit.record("vision", "app", "rosto do dono cadastrado com consentimento (versão " + OwnerConsent.VERSION + "): " + OwnerEnrollment.SAMPLES + " vetores cifrados, nenhuma foto");
                    text = "Pronto, seu rosto está cadastrado. Quando você disser \"olha para mim\", eu digo se reconheço você. Para apagar, vá em Capacidades › Identidade › Meu rosto.";
                    done = true;
                }
            } catch (IllegalStateException e) {
                return;   // the enrollment was cancelled meanwhile
            } catch (Exception e) {
                core.ai.audit.record("vision", "app", "foto do cadastro do rosto não usada: " + e.getClass().getSimpleName());
                text = "Não consegui usar esta foto. Tente de novo.";
            } finally {
                java.util.Arrays.fill(image, (byte) 0);
            }
            if (mine != turn) return;
            String said = text;
            boolean over = done;
            ui.post(() -> {
                if (mine != turn) return;
                looking = false;
                state.scrollTo(0, 0);
                state.setText(said);
                if (over) { enrolling = null; action = "look"; ui.postDelayed(this::finish, 6000); } else rest();
            });
            VisionAnswer.speak(core, said);
        }));
    }

    /**
     * The shared picture (objetivo 18): read once from the sender's content URI (read grant only), shown, described by
     * the same vision flow as the camera, and the answer becomes the subject of the conversation. Nothing is stored.
     */
    private void showPicture() {
        android.net.Uri uri = picture;
        if (uri == null) return;
        if (core.nexus.undecided() && VisionAnswer.goesOut(core, "look", false, "O que tem nesta imagem")) { core.nexus.consent(this, this::showPicture); return; }
        int mine = ++turn;
        if (looking) core.vision().cancel();
        looking = true;
        ui.removeCallbacks(idle);
        state.setText("Olhando a imagem…");
        core.ioThread.execute(() -> {
            byte[] image = null;
            String text;
            boolean answered = false;
            try {
                image = readPicture(uri);
                if (image == null) text = "A imagem é grande demais (mais de " + (tech.elonext.ai.bridge.BridgeContract.MAX_IMAGE_BYTES >> 20) + " MB).";
                else {
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inSampleSize = 4;
                    android.graphics.Bitmap shown = android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, o);
                    if (mine != turn) return;
                    if (shown != null) ui.post(() -> { if (mine == turn) { still.setImageBitmap(shown); still.setVisibility(View.VISIBLE); } });
                    text = VisionAnswer.camera(core, image, null, "look", false, "O que tem nesta imagem");
                    answered = true;
                    core.ai.audit.record("vision", "app", "uma imagem compartilhada vista a pedido e descartada" + (pictureType == null ? "" : " (" + pictureType + ")"));
                }
            } catch (Exception e) {
                core.ai.audit.record("vision", "app", "imagem compartilhada não analisada: " + e.getClass().getSimpleName());
                text = e instanceof Nexus.Unseen ? e.getMessage() : "Não consegui abrir ou entender a imagem compartilhada.";
            } finally {
                if (image != null) java.util.Arrays.fill(image, (byte) 0);
            }
            if (mine != turn) return;
            String said = text;
            if (answered) core.aiThread.execute(() -> core.ai.noteSeen("o que tem na imagem que eu compartilhei", said));
            ui.post(() -> { if (mine == turn) { looking = false; state.scrollTo(0, 0); state.setText(said); rest(); } });
            VisionAnswer.speak(core, said);
        });
    }

    /** The bytes behind the shared URI, at most {@link tech.elonext.ai.bridge.BridgeContract#MAX_IMAGE_BYTES}; null when larger. */
    private byte[] readPicture(android.net.Uri uri) throws java.io.IOException {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("sem conteúdo");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                total += n;
                if (total > tech.elonext.ai.bridge.BridgeContract.MAX_IMAGE_BYTES) return null;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** Fills the view without distortion: Android already turns the preview upright, only the proportion is corrected. */
    private void fit() {
        if (size == null || view.getWidth() == 0) return;
        float w = view.getWidth(), h = view.getHeight(), cw = size.getHeight(), ch = size.getWidth();   // upright phone, sensor lying down
        float s = Math.max(w / cw, h / ch);
        Matrix m = new Matrix();
        m.setScale(cw * s / w, ch * s / h, w / 2, h / 2);
        view.setTransform(m);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
        if (resumed && camera == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { fit(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { stop(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
}
