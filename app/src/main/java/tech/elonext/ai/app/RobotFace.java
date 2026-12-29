package tech.elonext.ai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.design.GhostClip;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.RobotState;

/**
 * The official character at the size of a button: the studio picture of each expression, never another drawing. It changes
 * expression with a short fade and one gesture, leans while it thinks, nods while it works and grows with the measured
 * voice. At rest, off the screen or with animations reduced it draws nothing again.
 */
final class RobotFace extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF at = new RectF();
    private final BooleanSupplier still;
    private RobotState state = RobotState.IDLE, before;
    private ValueAnimator change, work;
    private float fade = 1, turn, level;
    private int serial;
    private long since;

    RobotFace(Context c, BooleanSupplier still) {
        super(c);
        this.still = still;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the words beside it say the same
    }

    void show(RobotState next, int event) {
        if (next == state && (event == serial || !next.oneShot())) { serial = event; return; }
        before = next == state ? null : state;
        state = next; serial = event; level = 0; since = android.os.SystemClock.uptimeMillis();
        restart();
    }

    void level(float rms) {
        if (!state.audible() || Float.isNaN(rms) || Float.isInfinite(rms)) return;
        level = .4f * level + .6f * Math.max(0, Math.min(1, rms));
        postInvalidateOnAnimation();
    }

    void close() {
        if (change != null) { change.cancel(); change = null; }
        if (work != null) { work.cancel(); work = null; }
        fade = 1; turn = 0; before = null;
    }

    void restart() {
        RobotState from = before;
        close();
        invalidate();
        if (!isAttachedToWindow() || !isShown() || !ValueAnimator.areAnimatorsEnabled() || still.getAsBoolean()) return;
        before = from; fade = 0;
        change = ValueAnimator.ofFloat(0, 1).setDuration(Motion.REACT);
        change.setInterpolator(new LinearInterpolator());
        change.addUpdateListener(a -> { fade = (float) a.getAnimatedValue(); invalidate(); });
        change.start();
        if (small()) GhostFrames.ready(getContext(), GhostClip.of(state), this::invalidate);
        if (state != RobotState.THINKING && state != RobotState.EXECUTING && !state.audible()) return;
        work = ValueAnimator.ofFloat(0, 1).setDuration(state == RobotState.THINKING ? Motion.TILT : Motion.NOD);
        work.setInterpolator(new LinearInterpolator()); work.setRepeatCount(ValueAnimator.INFINITE);
        work.addUpdateListener(a -> { turn = (float) a.getAnimatedValue(); invalidate(); });
        work.start();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); restart(); }
    @Override protected void onDetachedFromWindow() { close(); super.onDetachedFromWindow(); }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); if (visible) restart(); else close(); }

    @Override protected void onDraw(Canvas c) {
        float side = Math.min(getWidth(), getHeight()), x = getWidth() / 2f, y = getHeight() / 2f;
        if (side <= 0) return;
        float wave = (float) Math.sin(2 * Math.PI * turn), settle = (float) (Math.sin(Math.PI * Math.min(1, fade)) * (1 - fade));   // one soft rebound
        float grow = 1 + .06f * settle + (state.audible() ? .07f * level : 0), k = before == null ? 1 : Math.min(1, fade * Motion.REACT / Motion.STATE);
        c.save();
        if (state == RobotState.THINKING) c.rotate(5 * wave, x, y);
        if (state == RobotState.EXECUTING) c.translate(0, side * .035f * wave);
        if (state == RobotState.ERROR) c.translate(side * .05f * settle * (float) Math.sin(6 * Math.PI * fade), 0);
        c.scale(grow, grow, x, y);
        at.set(x - side / 2, y - side / 2, x + side / 2, y + side / 2);
        if (k < 1) picture(c, before, 1 - k);
        picture(c, state, k);
        c.restore();
    }

    private boolean small() { return Math.min(getWidth(), getHeight()) <= 1.4f * GhostClip.SIDE; }

    private void picture(Canvas c, RobotState s, float alpha) {
        if (alpha <= 0) return;
        paint.setAlpha(Math.round(255 * alpha));
        // At the size of an icon it plays the movement of the original model; larger, the studio picture is sharper.
        if (s == state && small() && (change != null || work != null)) {
            GhostClip clip = GhostClip.of(s);
            if (GhostFrames.draw(c, clip, clip.frame(android.os.SystemClock.uptimeMillis() - since, level), at, paint)) return;
        }
        Bitmap b = RobotView.small(getContext(), s);
        if (b == null) return;
        c.drawBitmap(b, null, at, paint);
    }
}
