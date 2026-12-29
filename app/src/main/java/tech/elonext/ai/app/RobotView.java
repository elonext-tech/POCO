package tech.elonext.ai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.os.SystemClock;
import android.view.TextureView;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.RobotState;

/**
 * The ELONEXT character: the official 3D model ({@link Robot3D}) playing the clip of the state, over the still picture of
 * the same state, which stays when the phone cannot draw 3D or must be spared. The state is also told by a mark
 * ({@link #mark()}) and by a text the screen owns. It opens no microphone and plays nothing: levels arrive already measured.
 * Nothing runs while it is off the screen, with animations off, saving battery, in a game, hot or short of memory.
 */
final class RobotView extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final long KEEP = 20_000, CHECK = 15_000;
    private static final int[] STILL = {R.drawable.robo_idle, R.drawable.robo_listening, R.drawable.robo_thinking, R.drawable.robo_speaking,
        R.drawable.robo_executing, R.drawable.robo_success, R.drawable.robo_warning, R.drawable.robo_error, R.drawable.robo_silent};   // order of RobotState
    private static Bitmap picture, avatar;
    private static RobotState pictured;
    /** Why 3D is not used in this process, or null. Asked once: a phone that failed is not made to fail on every screen. */
    private static volatile String refused;
    private static int failures;   // the first may be a screen that left in the middle of the loading

    /** The small face of the conversation, shared and never recycled while the process lives. */
    static synchronized Bitmap avatar(Context c) {
        if (avatar == null) avatar = decode(c, R.drawable.robo_avatar);
        return avatar;
    }

    private static synchronized Bitmap still(Context c, RobotState s) {
        if (picture == null || pictured != s) { picture = decode(c, STILL[s.ordinal()]); pictured = s; }
        return picture;
    }

    private static Bitmap decode(Context c, int id) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(c.getResources(), id, o);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF at = new RectF(), arc = new RectF();
    private final Rect crop = new Rect();
    private final BooleanSupplier still;
    private final Mark mark;
    private final Runnable check = this::check, leave = this::close;
    private RobotState state = RobotState.IDLE;
    private ValueAnimator motion;
    private TextureView canvas;
    private Robot3D engine;
    private float p, level;
    private boolean played, muted, live, playing;
    private int serial;
    private long lastLevel;

    /** @param still asks, when the motion would start, whether the phone can spare it (VisualPolicy). */
    RobotView(Context c, BooleanSupplier still) {
        super(c);
        this.still = still;
        mark = new Mark(c);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);   // the text beside it says the same, once
    }

    View mark() { return mark; }

    RobotState state() { return state; }

    /**
     * @param event number of the outcome being shown: a second success is a new event, a redraw of the first is not
     * @param muted answers in text only: where the body goes when an outcome ends
     */
    void show(RobotState next, int event, boolean muted) {
        boolean again = next.oneShot() && event != serial;
        this.muted = muted;
        if (next == state && !again) return;
        serial = event;
        state = next; level = 0; played = false;
        mark.requestLayout();
        restart();
    }

    /** A real level, 0..1, at most 30 times a second. Ignored in the states that have no sound. */
    void level(float rms) {
        if (!state.audible() || Float.isNaN(rms) || Float.isInfinite(rms)) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastLevel < 30) return;
        lastLevel = now;
        level = 0.3f * level + 0.7f * Math.max(0f, Math.min(1f, rms));
        if (!isShown()) return;
        mark.postInvalidateOnAnimation();
        if (playing) engine.level(level);
    }

    float level() { return level; }

    boolean moving() { return playing; }

    /** For the diagnosis screen: how the character is being drawn. */
    String drawing() { return refused != null ? "imagem parada (" + refused + ")" : live ? "3D" : "imagem parada"; }

    private boolean onScreen() { return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE; }

    private static String support(Context c) {
        android.app.ActivityManager m = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (m == null || m.isLowRamDevice()) return "aparelho com pouca memória";
        return m.getDeviceConfigurationInfo().reqGlEsVersion >= 0x30000 ? null : "sem OpenGL ES 3";
    }

    private void stop() {
        if (motion != null) { motion.removeAllUpdateListeners(); motion.removeAllListeners(); motion.cancel(); motion = null; }
        removeCallbacks(check);
        if (engine != null) engine.pause();
        playing = false;
    }

    /** Frees the graphics memory. The next time it is seen it loads again. */
    void close() {
        stop();
        HOLD.removeCallbacks(leave);
        if (engine != null) engine.close();
        engine = null; live = false;
        if (canvas != null) removeView(canvas);
        canvas = null;
        invalidate();
    }

    /** Call when the screen comes back or the power or animation settings may have changed. */
    void restart() {
        stop();
        invalidate(); mark.invalidate();
        if (!onScreen()) return;
        HOLD.removeCallbacks(leave);
        boolean once = state.oneShot(), spare = still.getAsBoolean(), animated = ValueAnimator.areAnimatorsEnabled() && !spare, first = !played;
        p = once ? 1 : 0;
        played = true;
        if (refused == null && engine == null && !spare) refused = support(getContext());
        if (spare || refused != null) { if (engine != null || canvas != null) close(); }   // saving: the still picture costs nothing
        else {
            if (engine == null) {
                engine = new Robot3D(getContext(), why -> HOLD.post(() -> failed(why)));
                canvas = new TextureView(getContext());
                canvas.setOpaque(false);
                canvas.setSurfaceTextureListener(this);
                addView(canvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            // An outcome plays once. Coming back to the screen later shows where it ended, not the clip again.
            RobotState rest = once ? state.after(muted) : state;
            if (!animated || !once) engine.play(state.clip(), false, null, animated);
            else if (first) engine.play(state.clip(), true, rest == state ? null : rest.clip(), true);
            else engine.play(rest.clip(), false, null, rest != state);
            playing = animated;
            postDelayed(check, CHECK);
        }
        boolean lively = state == RobotState.THINKING || state == RobotState.EXECUTING || state.audible() || state == RobotState.SUCCESS && first;
        if (!animated || !lively) return;
        motion = ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(once ? Motion.ONCE : Motion.LOOP);
        motion.setInterpolator(new LinearInterpolator());
        motion.setRepeatCount(once ? 0 : ValueAnimator.INFINITE);
        motion.addUpdateListener(a -> { p = (float) a.getAnimatedValue(); mark.invalidate(); });
        if (once) motion.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { motion = null; }
        });
        motion.start();
    }

    private void failed(String why) {
        android.util.Log.w("ELONEXT", "robô 3D: " + why);
        if (++failures > 1) refused = why;
        close();
        restart();
    }

    /** The phone may get hot or low on battery with the same screen open. */
    private void check() { if (still.getAsBoolean() || !ValueAnimator.areAnimatorsEnabled()) restart(); else postDelayed(check, CHECK); }

    /** Off the screen: stop at once, and free the graphics memory if it does not come back soon. */
    private void away() { stop(); level = 0; HOLD.removeCallbacks(leave); HOLD.postDelayed(leave, KEEP); }

    private static final android.os.Handler HOLD = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); restart(); }
    @Override protected void onDetachedFromWindow() { away(); super.onDetachedFromWindow(); }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); if (visible) restart(); else away(); }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { if (engine != null) engine.surface(st, w, h); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { if (engine != null) engine.surface(st, w, h); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { if (!live && engine != null) { live = true; invalidate(); } }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        live = false; invalidate();
        if (engine == null) return true;
        engine.gone(st);
        return false;
    }

    @Override protected void onDraw(Canvas c) {
        float side = Math.min(getWidth(), getHeight());
        if (side <= 0 || live) return;
        Bitmap b = still(getContext(), state);
        if (b == null) return;
        int half = Math.round(b.getWidth() / 2f * Robot3D.HALF / 1.525f), mid = b.getWidth() / 2;   // the pictures show 3.05 units of the same camera
        crop.set(mid - half, mid - half, mid + half, mid + half);
        at.set((getWidth() - side) / 2, (getHeight() - side) / 2, (getWidth() + side) / 2, (getHeight() + side) / 2);
        c.drawBitmap(b, crop, at, paint);
    }

    private static float pulse(float v) { return 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * v); }

    /** The still picture of a state at the size of an icon, for GHOST ONE; decoded once and shared. */
    static synchronized Bitmap small(Context c, RobotState s) {
        Bitmap b = SMALL[s.ordinal()];
        if (b != null) return b;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false; o.inSampleSize = 2;
        b = BitmapFactory.decodeResource(c.getResources(), STILL[s.ordinal()], o);
        if (b == null) return null;
        int half = Math.round(b.getWidth() / 2f * Robot3D.HALF / 1.525f), mid = b.getWidth() / 2;
        return SMALL[s.ordinal()] = Bitmap.createBitmap(b, mid - half, mid - half, 2 * half, 2 * half);
    }
    private static final Bitmap[] SMALL = new Bitmap[STILL.length];

    /** The colour of a state, for the mark and for the text beside it. */
    static int color(RobotState s) {
        switch (s) {
            case LISTENING: case THINKING: case EXECUTING: return Ui.theme.infoText;
            case RESPONDING: case ATTENTION: return Ui.ACCENT;
            case SUCCESS: return Ui.theme.success;
            case ERROR: return Ui.DANGER;
            default: return Ui.MUTED;
        }
    }

    /** What the state looks like outside the face: dot, wave, dots, ring, check, "!", X or muted speaker. */
    private final class Mark extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

        /** As tall as the row gives; wide only when there is a wave to show. */
        @Override protected void onMeasure(int w, int h) {
            int tall = MeasureSpec.getSize(h);
            float wide = state.audible() ? 3.6f : state == RobotState.IDLE ? 0.5f : 1.2f;
            setMeasuredDimension(Math.min(MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w), Math.round(tall * wide)), tall);
        }

        private void line(Canvas c, float x1, float y1, float x2, float y2, float width) { ink.setStrokeWidth(width); c.drawLine(x1, y1, x2, y2, ink); }

        @Override protected void onDraw(Canvas c) {
            float k = getHeight() / 30f, x = getWidth() / 2f / k, y = 15;   // drawn on a 30-unit tall strip
            c.save(); c.scale(k, k);
            ink.setColor(color(state)); ink.setStyle(Paint.Style.FILL); ink.setStrokeCap(Paint.Cap.ROUND);
            boolean moving = motion != null;
            switch (state) {
                case IDLE: c.drawCircle(x, y, 3.1f, ink); break;
                case LISTENING: case RESPONDING:
                    for (int i = 0; i < 15; i++) {   // flat bars mean no sound; only a measured level lifts them
                        float envelope = 1 - Math.abs(i - 7) / 8f, h = 2.4f + 24 * envelope * level * (.5f + .5f * pulse((moving ? 4 * p : 0) + i * .16f));
                        line(c, x + (i - 7) * 6.4f, y - h / 2, x + (i - 7) * 6.4f, y + h / 2, 2.8f);
                    }
                    break;
                case THINKING:
                    for (int i = 0; i < 3; i++) { ink.setAlpha(moving ? (int) (85 + 170 * pulse(2 * p - i * .18f)) : 255); c.drawCircle(x + (i - 1) * 11, y, 3.1f, ink); }
                    break;
                case EXECUTING:
                    ink.setStyle(Paint.Style.STROKE); ink.setStrokeWidth(2.2f);
                    ink.setColor(Ui.LINE); c.drawCircle(x, y, 10, ink);
                    ink.setColor(color(state)); arc.set(x - 10, y - 10, x + 10, y + 10);
                    c.drawArc(arc, 720 * p - 90, 112, false, ink);
                    break;
                case SUCCESS: {
                    ring(c, x, y);
                    float r = moving ? Math.min(1, p * 2) : 1, a = Math.min(1, r * 2), b = Math.max(0, r * 2 - 1);
                    line(c, x - 5.5f, y, x - 5.5f + 4 * a, y + 4 * a, 2.2f);
                    if (b > 0) line(c, x - 1.5f, y + 4, x - 1.5f + 7 * b, y + 4 - 8 * b, 2.2f);
                    break;
                }
                case ATTENTION: ring(c, x, y); line(c, x, y - 5.5f, x, y + 1, 2.2f); line(c, x, y + 5.2f, x, y + 5.3f, 2.6f); break;
                case ERROR: ring(c, x, y); line(c, x - 4, y - 4, x + 4, y + 4, 2.2f); line(c, x + 4, y - 4, x - 4, y + 4, 2.2f); break;
                default:
                    line(c, x - 10, y - 3, x - 6, y - 3, 2); line(c, x - 6, y - 3, x - 1, y - 7.5f, 2); line(c, x - 1, y - 7.5f, x - 1, y + 7.5f, 2);
                    line(c, x - 1, y + 7.5f, x - 6, y + 3, 2); line(c, x - 6, y + 3, x - 10, y + 3, 2); line(c, x - 10, y + 3, x - 10, y - 3, 2);
                    line(c, x + 4, y - 3.5f, x + 11, y + 3.5f, 2); line(c, x + 11, y - 3.5f, x + 4, y + 3.5f, 2);
            }
            c.restore();
        }

        private void ring(Canvas c, float x, float y) {
            ink.setStyle(Paint.Style.STROKE); ink.setStrokeWidth(1.8f); c.drawCircle(x, y, 11, ink); ink.setStyle(Paint.Style.FILL);
        }
    }
}
