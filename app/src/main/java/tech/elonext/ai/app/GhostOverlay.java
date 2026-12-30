package tech.elonext.ai.app;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.design.Palette;
import tech.elonext.ai.governor.VisualPolicy;
import tech.elonext.ai.util.Text;

/**
 * GHOST ONE over other apps: one small window with {@link GhostPill}, only with the owner's permission ("Sobrepor a outros
 * apps") and only while the listening service runs. Android's own chip shows an icon and a text and accepts no drawing, so
 * this is where the character moves. It sits below the status bar, never on it, moves where the owner drags it, and opens
 * a second small window only for a question that waits for a yes or for an answer the owner asked for. It opens no microphone: the state and the levels come from the one that is open.
 */
final class GhostOverlay {
    static final String PREF = "ghost_overlay", RESTING = "ghost_overlay_resting", CARDS = "ghost_overlay_cards";
    private static final String X = "ghost_overlay_x", Y = "ghost_overlay_y";

    /** What a touch means; the service that owns the voice decides. */
    interface Touch { void tap(GhostState s); void answer(String word); default void closed() {} }

    static boolean allowed(Context c) { return Settings.canDrawOverlays(c); }
    static boolean on(Context c) {
        android.content.SharedPreferences p = Core.get(c).prefs;
        return p.getBoolean(PREF, true) && p.getBoolean(GhostScreen.PREF, true) && allowed(c);
    }
    static Intent settings(Context c) { return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", c.getPackageName(), null)); }

    private static Demo demo;

    private final Context c;
    private final WindowManager wm;
    private final Core core;
    private final Touch touch;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private GhostPill pill;
    private View question;
    private WindowManager.LayoutParams lp, below;
    private String asked;
    private boolean bars = true, still, reading, leaving, last;
    /** A card still being read after the listening ended. */
    private static GhostOverlay parting;
    private final Runnable read = this::close;
    private long looked = -60_000;

    GhostOverlay(Context context, Touch touch) {
        c = context; this.touch = touch; core = Core.get(context);
        wm = context.getSystemService(WindowManager.class);
    }

    /** Main thread. {@code null} takes it off the screen. */
    void show(GhostState s) {
        if (s == null || demo != null && demo.over != this) { hide(); return; }
        if (root == null && !attach()) return;
        pill.show(s);
        if (reading && s != GhostState.THINKING && s != GhostState.CONFIRM) {   // the time to read counts from the end of the speech
            if (s == GhostState.RESPONDING) { leaving = false; main.removeCallbacks(read); }
            else if (!leaving) { leaving = true; main.postDelayed(read, LINGER); }
        } else if (s != GhostState.CONFIRM) ask();
        place();
    }

    void level(float v) { GhostPill p = pill; if (p != null) p.level(v); }

    /** Animations off, saving battery, hot or in a game: the picture of each state, without the movement. */
    private boolean still() {
        long now = SystemClock.uptimeMillis();
        if (now - looked > 15_000) {
            looked = now;
            still = VisualPolicy.choose(core.device.snapshot(), !android.animation.ValueAnimator.areAnimatorsEnabled() || core.prefs.getBoolean(MainActivity.CALM, false), false) == VisualPolicy.Effects.STILL;
        }
        return still;
    }

    private boolean attach() {
        if (parting != null) parting.hide();
        pill = new GhostPill(c, this::still);
        root = new FrameLayout(c) {
            @Override public WindowInsets onApplyWindowInsets(WindowInsets in) {
                // A video or a game hides the status bar: the resting capsule leaves with it.
                if (Build.VERSION.SDK_INT >= 30) { boolean b = in.isVisible(WindowInsets.Type.statusBars()); if (b != bars) { bars = b; main.post(GhostOverlay.this::place); } }
                return super.onApplyWindowInsets(in);
            }
            @Override protected void onConfigurationChanged(Configuration n) { super.onConfigurationChanged(n); main.post(GhostOverlay.this::place); }
        };
        root.addView(pill, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        lp = window(ViewGroup.LayoutParams.WRAP_CONTENT, core.prefs.getInt(X, 0), core.prefs.getInt(Y, 0));
        drag(pill);
        if (add(root, lp)) return true;
        root = null; pill = null;
        return false;
    }

    private WindowManager.LayoutParams window(int wide, int x, int y) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(wide, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;   // Android keeps the window below the status bar: y counts from there
        p.x = x; p.y = y;
        p.setTitle("GHOST ONE");
        p.windowAnimations = android.R.style.Animation_Toast;
        return p;
    }

    private boolean add(View v, WindowManager.LayoutParams p) {
        try { wm.addView(v, p); return true; }
        catch (WindowManager.BadTokenException | SecurityException | IllegalStateException e) {   // taken back in the settings meanwhile
            core.ai.audit.record("voice", "app", "o Android não deixou mostrar a cápsula: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** At rest it leaves the way free: landscape and full screen belong to the video or the game. */
    private void place() {
        if (root == null) return;
        if (last) { root.setVisibility(View.GONE); return; }     // only the card, with nobody listening behind it
        boolean rest = !pill.state().open(), wide = c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        root.setVisibility(rest && (wide || !bars) ? View.GONE : View.VISIBLE);
    }

    private void drag(View v) {
        int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        float[] from = new float[4];
        boolean[] moved = new boolean[1];
        v.setOnClickListener(x -> touch.tap(pill.state()));
        v.setOnLongClickListener(x -> { if (!moved[0]) openApp(); return true; });
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: from[0] = e.getRawX(); from[1] = e.getRawY(); from[2] = lp.x; from[3] = lp.y; moved[0] = false; return false;
                case MotionEvent.ACTION_MOVE:
                    if (!moved[0] && Math.hypot(e.getRawX() - from[0], e.getRawY() - from[1]) < slop) return false;
                    if (!moved[0]) { moved[0] = true; x.cancelLongPress(); x.setPressed(false); }
                    move(from[2] + e.getRawX() - from[0], from[3] + e.getRawY() - from[1]);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) return false;
                    core.prefs.edit().putInt(X, lp.x).putInt(Y, lp.y).apply();
                    return true;
                default: return moved[0];
            }
        });
    }

    private void move(float x, float y) {
        if (root == null) return;
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        int side = Math.max(0, (m.widthPixels - root.getWidth()) / 2), low = Math.max(0, m.heightPixels - 3 * root.getHeight());
        lp.x = Math.round(Math.max(-side, Math.min(side, x))); lp.y = Math.round(Math.max(0, Math.min(low, y)));
        wm.updateViewLayout(root, lp);
        if (question != null) { below.x = lp.x; below.y = lp.y + root.getHeight(); wm.updateViewLayout(question, below); }
    }

    private void remove(View v) {
        try { wm.removeViewImmediate(v); } catch (IllegalArgumentException e) { /* Android already took it away */ }
    }

    private void openApp() {
        c.startActivity(new Intent(c, MainActivity.class).putExtra("screen", "conversa").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** The only panel that opens by itself: something waits for a yes. {@code null} takes the question away. */
    void ask() { ask(null, "", "", "", ""); }
    void ask(String text) { ask(text, "Confirmar", "confirmo", "Cancelar", "cancela"); }
    void ask(tech.elonext.ai.core.Asked q) { ask(q.text, q.kind.yesLabel, q.kind.yes, q.kind.noLabel, q.kind.no); }

    private void ask(String text, String yesLabel, String yesWord, String noLabel, String noWord) {
        if (root == null || !reading && java.util.Objects.equals(text, asked)) return;
        clear();
        asked = text;
        if (text == null) return;
        LinearLayout card = shell(GhostState.CONFIRM);
        android.widget.TextView words = Ui.text(c, Text.clip(text, 160), 14, Palette.IVORY, false);
        words.setMaxLines(4); words.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(words);
        Button yes = Ui.primary(c, yesLabel, v -> touch.answer(yesWord)), no = dark(noLabel, v -> touch.answer(noWord));
        yes.setBackground(Ui.pressable(c, Palette.ORANGE, 0)); yes.setTextColor(Palette.ON_ORANGE);
        // A window of another app over this one must not be able to steal the yes.
        yes.setFilterTouchesWhenObscured(true);
        card.addView(Ui.actions(c, yes, no));
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        if (!under(card)) asked = null;
    }

    private LinearLayout shell(GhostState s) {
        LinearLayout card = Ui.stack(c);
        card.setBackground(GhostCapsule.shell(c, s, 20));
        card.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 8));
        return card;
    }

    private boolean under(View card) {
        pill.measure(0, 0);
        below = window(Math.min(Ui.dp(c, 300), c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 32)), lp.x, lp.y + pill.getMeasuredHeight());
        if (!add(card, below)) return false;
        question = card;
        return true;
    }

    private void clear() {
        main.removeCallbacks(read);
        if (question != null) remove(question);
        question = null; asked = null; reading = leaving = false;
    }

    /** After the speech, the time a card stays; and the shortest answer worth reading instead of only hearing. */
    private static final long LINGER = 12_000;
    static final int WORTH = 60;

    /** The heading of a card, or null when the answer is only spoken: short ones, what was remembered about the owner, refusals and errors. */
    static String heading(tech.elonext.ai.core.Response r) {
        if (r == null || r.text == null) return null;
        switch (r.route) { case MEMORY: case CLARIFY: case REFUSE: case ERROR: return null; default: }
        if (!"day".equals(r.intent)) return r.text.length() < WORTH ? null : "Resposta";
        if (r.text.startsWith("Bom dia") || r.text.startsWith("Boa noite")) return "Seu dia";
        if (r.text.contains("Fonte: MET")) return "Tempo";
        return r.text.contains("•") || r.text.matches("(?s)\\d+ de \\d+\\. .*") ? "Notícias" : null;
    }

    /** The answer to what was just asked, to read without opening the app. It leaves by itself. */
    void result(String heading, String text) {
        if (root == null || heading == null) return;
        clear();
        LinearLayout card = shell(GhostState.IDLE);
        android.widget.TextView top = Ui.text(c, heading, 12, Palette.ORBITAL, true), words = Ui.text(c, Text.clip(text, 900), 14, Palette.IVORY, false);
        if (Build.VERSION.SDK_INT >= 28) top.setAccessibilityHeading(true);
        words.setMaxLines(8); words.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        words.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6));
        words.setImportantForAccessibility(core.voice().spokenAnswers() ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        card.addView(top); card.addView(words);
        Button shut = dark("Fechar", v -> close());
        card.addView("Notícias".equals(heading) ? Ui.actions(c, dark("Próxima", v -> touch.answer("próxima notícia")), dark("Abrir", v -> touch.answer("abre essa notícia")), shut) : Ui.actions(c, shut));
        reading = under(card);
    }

    private Button dark(String label, View.OnClickListener l) {
        Button b = Ui.secondary(c, label, l);
        b.setBackground(Ui.pressable(c, 0xFF222D27, 0xFF445149)); b.setTextColor(Palette.IVORY);
        b.setFilterTouchesWhenObscured(true);
        return b;
    }

    boolean reading() { return reading; }
    /** The question with its two buttons is on the screen. */
    boolean asking() { return question != null && asked != null && !reading; }
    boolean attached() { return root != null; }

    private void close() { clear(); if (last) hide(); else touch.closed(); }

    /** The listening ended: the capsule goes now, and what is being read stays its time. */
    void leave() {
        if (!reading) { hide(); return; }
        last = leaving = true; parting = this;
        place();
        main.removeCallbacks(read); main.postDelayed(read, LINGER);
    }

    void hide() {
        if (root == null) return;
        clear();
        remove(root);
        root = null; pill = null; last = false;
        if (parting == this) parting = null;
        GhostFrames.forget();
    }

    // ------------------------------------------------------------------ demonstração

    static boolean demonstrating() { return demo != null; }

    /**
     * Every state in a row, where the capsule really appears, so it can be seen and recorded without speaking. It is always
     * called a demonstration: no microphone, no sound, no command, and the levels are a drawing.
     */
    static void demonstrate(Context c, Runnable after) {
        if (demo != null) demo.end();
        demo = new Demo(c.getApplicationContext(), after);
        demo.run();
    }
    static void stopDemonstration() { if (demo != null) demo.end(); }

    private static final class Demo implements Runnable {
        private static final GhostState[] ORDER = {GhostState.IDLE, GhostState.LISTENING, GhostState.THINKING, GhostState.EXECUTING, GhostState.RESPONDING, GhostState.DONE,
            GhostState.IDLE, GhostState.LISTENING, GhostState.THINKING, GhostState.CONFIRM, GhostState.ERROR, GhostState.IDLE};
        private static final int[] LASTS = {7000, 5000, 4000, 5000, 5000, 2500, 4000, 2500, 2000, 4500, 3500, 4000};
        final GhostOverlay over;
        private final Runnable after;
        private final Handler main = new Handler(Looper.getMainLooper());
        private int step = -1;
        private long began;

        Demo(Context c, Runnable after) {
            this.after = after;
            over = new GhostOverlay(c, new Touch() {
                @Override public void tap(GhostState s) { end(); }
                @Override public void answer(String word) { end(); }
            });
        }

        private final Runnable voice = new Runnable() {
            @Override public void run() {
                float t = (SystemClock.uptimeMillis() - began) / 1000f;
                over.level((float) (Math.abs(Math.sin(t * 5.1) * Math.sin(t * 1.9 + .6)) * .8 + .15 * Math.abs(Math.sin(t * 13))));
                main.postDelayed(this, 50);
            }
        };

        @Override public void run() {
            main.removeCallbacks(voice);
            if (++step == ORDER.length) { end(); return; }
            began = SystemClock.uptimeMillis();
            over.show(ORDER[step]);
            if (ORDER[step] == GhostState.CONFIRM) over.ask("Demonstração: aqui aparece o que vai ser feito. Nada será executado.");
            if (ORDER[step].face().audible()) voice.run();
            main.postDelayed(this, LASTS[step]);
        }

        void end() {
            main.removeCallbacksAndMessages(null);
            over.hide();
            if (demo == this) demo = null;
            if (after != null) after.run();
        }
    }
}
