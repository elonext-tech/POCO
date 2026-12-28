package tech.elonext.ai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.RobotState;

/**
 * The ELONEXT character (Motion System V4): the approved picture, decoded once for the whole process, moved with small
 * canvas transforms. The face is never redrawn; the state is told by a mark outside of it ({@link #mark()}) and by a
 * text the screen owns. It opens no microphone and plays nothing: levels arrive already measured.
 * Nothing runs while it is off the screen, with animations off, saving battery, in a game, hot or short of memory.
 */
final class RobotView extends View {
    private static Bitmap face, avatar;

    /** The picture, shared by every instance and never recycled while the process lives. */
    static synchronized Bitmap face(Context c, boolean small) {
        Bitmap b = small ? avatar : face;
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            b = BitmapFactory.decodeResource(c.getResources(), small ? R.drawable.robo_avatar : R.drawable.robo, o);
            if (small) avatar = b; else face = b;
        }
        return b;
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF at = new RectF(), arc = new RectF();
    private final java.util.function.BooleanSupplier still;
    private final Mark mark;
    private RobotState state = RobotState.IDLE;
    private ValueAnimator motion;
    private float p, level, blend = 1;
    private boolean played;
    private int serial;
    private long lastLevel;

    /** @param still asks, when the motion would start, whether the phone can spare it (VisualPolicy). */
    RobotView(Context c, java.util.function.BooleanSupplier still) {
        super(c);
        this.still = still;
        mark = new Mark(c);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the text beside it says the same, once
    }

    View mark() { return mark; }

    RobotState state() { return state; }

    /** @param event number of the outcome being shown: a second success is a new event, a redraw of the first is not. */
    void show(RobotState next, int event) {
        boolean again = next.oneShot() && event != serial;
        if (next == state && !again) return;
        serial = event;
        state = next; level = 0; p = 0; played = false; blend = 0;
        mark.requestLayout();
        restart();
        redraw();
    }

    /** A real level, 0..1, at most 20 times a second. Ignored in the states that have no sound. */
    void level(float rms) {
        if (!state.audible() || Float.isNaN(rms) || Float.isInfinite(rms)) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastLevel < 50) return;
        lastLevel = now;
        level = 0.55f * level + 0.45f * Math.max(0f, Math.min(1f, rms));
        if (isShown()) mark.postInvalidateOnAnimation();
    }

    float level() { return level; }

    boolean moving() { return motion != null; }

    private boolean canMove() {
        return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE && ValueAnimator.areAnimatorsEnabled() && !still.getAsBoolean();
    }

    private void stop() {
        if (motion == null) return;
        motion.removeAllUpdateListeners(); motion.cancel(); motion = null;
    }

    /** Call when the screen comes back or the power or animation settings may have changed. */
    void restart() {
        stop();
        p = 0; blend = 1;
        boolean once = state.oneShot();
        if (once && played || state == RobotState.SILENT || !canMove()) {
            if (once) { p = 1; played = true; }
            redraw();
            return;
        }
        if (once) played = true;
        blend = 0;
        motion = ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(once ? Motion.ONCE : Motion.LOOP);
        motion.setInterpolator(new LinearInterpolator());
        motion.setRepeatCount(once ? 0 : ValueAnimator.INFINITE);
        final long born = SystemClock.uptimeMillis();
        motion.addUpdateListener(a -> {
            p = (float) a.getAnimatedValue();
            blend = Math.min(1f, (SystemClock.uptimeMillis() - born) / (float) Motion.STATE);
            redraw();
        });
        if (once) motion.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { motion = null; }
        });
        motion.start();
    }

    private void redraw() { invalidate(); mark.invalidate(); }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); restart(); }
    @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); if (visible) restart(); else { stop(); level = 0; } }

    private static float sin(float v) { return (float) Math.sin(2 * Math.PI * v); }
    private static float pulse(float v) { return 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * v); }

    @Override protected void onDraw(Canvas c) {
        float side = Math.min(getWidth(), getHeight());
        if (side <= 0) return;
        float unit = getResources().getDisplayMetrics().density, dy = 0, tilt = 0, z = 1, damp = (float) Math.exp(-4 * p);
        if (motion != null) switch (state) {
            case IDLE: dy = -2 * sin(p); z = 1 + .006f * pulse(p); break;
            case LISTENING: dy = -1.6f * sin(p); tilt = -pulse(p); z = 1 + .012f * pulse(p); break;
            case THINKING: dy = -2 * sin(p); tilt = 1.8f * sin(p); break;
            case RESPONDING: dy = -1.4f * sin(3 * p); tilt = .8f * sin(2 * p); break;
            case EXECUTING: dy = -1.5f * sin(2 * p); tilt = 1.5f * sin(p); break;
            case SUCCESS: dy = -8 * damp * sin(p); z = 1 + .05f * Math.max(0, damp * sin(p)); break;
            case ATTENTION: tilt = -2.8f * damp * sin(p); break;
            case ERROR: tilt = 3 * damp * sin(2 * p); break;
            default: break;
        }
        // 4 % of air on each side keeps the largest movement inside the view.
        float size = side * 0.92f * z, cx = getWidth() / 2f, cy = getHeight() / 2f + dy * unit * blend;
        c.save();
        c.rotate(tilt * blend, cx, cy);
        at.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
        paint.setAlpha(255);
        c.drawBitmap(face(getContext(), false), null, at, paint);
        c.restore();
    }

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
