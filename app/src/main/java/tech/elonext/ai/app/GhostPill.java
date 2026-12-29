package tech.elonext.ai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.design.GhostClip;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.Palette;

/**
 * The capsule that floats over other apps, no bigger than a music chip: the original character and, while something
 * happens, one sign beside it. Everything drawn comes from a fact: the bars are the measured voice, blue for the owner's and
 * orange for its own; work without a known length turns and never shows a number. It draws only when the picture changes,
 * and nothing at all with the screen off.
 */
final class GhostPill extends View {
    /** In dp: the capsule, the character, what surrounds it for the pulse and the finger, and the sign beside it. */
    private static final int TALL = 34, BOT = 28, AROUND = 8, SIGN = 38;
    private static final long OPEN = 320, PULSE = 620, LIVELY = 33;

    private final BooleanSupplier still;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG), body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF shape = new RectF(), at = new RectF();
    private final float dp;
    private GhostState state = GhostState.IDLE;
    private GhostClip clip = GhostClip.IDLE, before;
    private long since = SystemClock.uptimeMillis(), pulse, turned;
    private final android.graphics.Path head = new android.graphics.Path();
    private float open, openFrom, level;
    private volatile float heard;
    private volatile long heardAt;
    private boolean on = true;
    private final Runnable frame = this::invalidate;

    GhostPill(Context c, BooleanSupplier still) {
        super(c);
        this.still = still;
        dp = c.getResources().getDisplayMetrics().density;
        ink.setStrokeCap(Paint.Cap.ROUND); ink.setStrokeJoin(Paint.Join.ROUND);
        setFocusable(true);
        say();
    }

    void show(GhostState next) {
        if (next == state) return;
        long now = SystemClock.uptimeMillis();
        boolean was = state.open(), one = next == GhostState.DONE || next == GhostState.CONFIRM || next == GhostState.ERROR;
        if (next.open() && !was || one) pulse = now;   // waking up, or the end of something: one soft wave
        openFrom = open; turned = now;
        before = clip; clip = GhostClip.of(next.face());
        state = next; since = now; level = 0; heard = 0;
        say();
        GhostFrames.ready(getContext(), clip, this::invalidate);
        invalidate();
    }

    GhostState state() { return state; }

    /** From the audio threads: only kept, and read by the next picture. */
    void level(float v) { if (v >= 0) { heard = Math.min(1, v); heardAt = SystemClock.uptimeMillis(); } }

    private void say() {
        String what = state == GhostState.IDLE ? "Pronto para ouvir" : state == GhostState.SILENT ? "Escuta em pausa" : state.label.replace("…", "");
        setContentDescription("GHOST ONE. " + what);
        if (state.open()) announce();
    }

    private void announce() { setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE); }

    @Override protected void onMeasure(int w, int h) {
        // Always the open size: Android slides a window whose width changes, and the capsule would jump aside. What opens is the drawing.
        setMeasuredDimension(Math.round((TALL + 2 * AROUND + SIGN) * dp), Math.round((TALL + 2 * AROUND) * dp));
    }

    @Override public void onScreenStateChanged(int screen) {
        super.onScreenStateChanged(screen);
        on = screen == SCREEN_STATE_ON;
        if (on) { since = SystemClock.uptimeMillis(); invalidate(); } else removeCallbacks(frame);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Display d = getDisplay();
        on = d == null || d.getState() != Display.STATE_OFF;
        GhostFrames.ready(getContext(), clip, this::invalidate);
    }
    @Override protected void onDetachedFromWindow() { removeCallbacks(frame); super.onDetachedFromWindow(); }

    @Override protected void onDraw(Canvas c) {
        removeCallbacks(frame);
        long now = SystemClock.uptimeMillis(), t = now - since;
        boolean moves = ValueAnimator.areAnimatorsEnabled() && !still.getAsBoolean();
        float to = state.open() ? 1 : 0, k = moves ? Motion.easeOut((now - turned) / (float) OPEN) : 1;
        open = openFrom + (to - openFrom) * k;
        float target = now - heardAt < 400 && state.face().audible() ? heard : 0;
        level += (target - level) * (target > level ? .55f : .22f);

        float breath = moves && state == GhostState.IDLE ? GhostClip.breath(t) : 0, cx = getWidth() / 2f, cy = getHeight() / 2f, half = (TALL + SIGN * open) / 2 * dp, r = TALL / 2f * dp;
        float ring = pulse > 0 && moves ? (now - pulse) / (float) PULSE : 1;
        shape.set(cx - half, cy - r, cx + half, cy + r);
        int light = GhostCapsule.light(state.face());
        if (ring < 1) {   // activation: the outline leaves the capsule and fades
            float out = Motion.easeOut(ring) * (AROUND - 1) * dp;
            at.set(shape); at.inset(-out, -out);
            line(light, 2 * dp * (1 - ring) + 1); ink.setAlpha(Math.round(220 * (1 - ring)));
            c.drawRoundRect(at, r + out, r + out, ink);
        }
        if (body.getShader() == null) body.setShader(new LinearGradient(0, cy - r, 0, cy + r, 0xFF26312E, 0xFF101615, Shader.TileMode.CLAMP));
        c.drawRoundRect(shape, r, r, body);
        line(state.open() ? light : GhostCapsule.border(state), dp); ink.setAlpha(state.open() ? 150 : 255);
        at.set(shape); at.inset(dp / 2, dp / 2);
        c.drawRoundRect(at, r, r, ink);

        float bump = ring < 1 ? .10f * (float) Math.sin(Math.PI * ring) : 0, size = BOT * dp * (1 + .06f * breath + bump + (state == GhostState.RESPONDING ? .06f * level : 0)), x = shape.left + r, y = cy;
        at.set(x - size / 2, y - size / 2, x + size / 2, y + size / 2);
        float change = before == null || !moves ? 1 : Math.min(1, (now - turned) / (float) Motion.STATE);
        if (change < 1) { paint.setAlpha(255); GhostFrames.draw(c, before, before.still(), at, paint); }
        else before = null;
        paint.setAlpha(Math.round(255 * change));
        int f = !moves ? clip.still() + clip.frames * Math.round(level * (clip.levels - 1)) : state == GhostState.IDLE && breath == 0 ? 0 : clip.frame(t, level);
        if (!GhostFrames.draw(c, clip, f, at, paint)) {   // still being read
            Bitmap b = RobotView.small(getContext(), state.face());
            if (b != null) c.drawBitmap(b, null, at, paint);
        }
        if (open > .35f && state.open()) { c.save(); c.clipRect(shape); sign(c, shape.left + (TALL + (SIGN - 6) / 2f) * dp, cy, t, moves, light, Math.min(1, (open - .35f) / .5f)); c.restore(); }

        if (!on) return;
        boolean settling = k < 1 || ring < 1 || change < 1;
        if (settling) postInvalidateOnAnimation();
        else if (state.face().audible()) postDelayed(frame, LIVELY);   // the voice is information: it is drawn even with less movement
        else if (!moves) return;
        else if (state == GhostState.IDLE) postDelayed(frame, GhostClip.nextBreath(t));
        else if (state == GhostState.THINKING || state == GhostState.EXECUTING || clip.once() && t < clip.ms) postDelayed(frame, LIVELY);
    }

    private void line(int color, float width) { ink.setStyle(Paint.Style.STROKE); ink.setStrokeWidth(width); ink.setColor(color); }

    private void sign(Canvas c, float x, float y, long t, boolean moves, int light, float shown) {
        int alpha = Math.round(255 * shown);
        line(light, 3 * dp); ink.setAlpha(alpha);
        switch (state) {
            case LISTENING: case RESPONDING:
                for (int i = 0; i < 5; i++) {   // flat without sound; a measured level lifts them
                    float wave = moves ? (float) (.72 + .28 * Math.sin(t / 95d + i * 1.7)) : 1, h = Math.max(.4f, 8.5f * level * (1 - .22f * Math.abs(i - 2)) * wave) * dp, at = x + (i - 2) * 5.6f * dp;
                    c.drawLine(at, y - h, at, y + h, ink);
                }
                break;
            case THINKING:
                ink.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 3; i++) {
                    float p = moves ? .5f - .5f * (float) Math.cos(2 * Math.PI * (t / 1100d - i * .18)) : 1;
                    ink.setAlpha(Math.round(alpha * (.35f + .65f * p)));
                    c.drawCircle(x + (i - 1) * 8.5f * dp, y - 2.5f * p * dp, 2.4f * dp, ink);
                }
                break;
            case EXECUTING: {   // nobody measured how much is left: it turns, without a number
                float r = 7.5f * dp;
                at.set(x - r, y - r, x + r, y + r);
                ink.setStrokeWidth(2.6f * dp); ink.setAlpha(Math.round(alpha * .25f)); c.drawCircle(x, y, r, ink);
                ink.setColor(Palette.ORANGE); ink.setAlpha(alpha);
                c.drawArc(at, moves ? t * .36f % 360 : -90, 110, false, ink);
                break;
            }
            case DONE: {
                float p = moves ? Math.min(1, t / 420f) : 1, a = Math.min(1, p * 2.5f), b = Math.max(0, (p - .4f) / .6f);
                c.drawLine(x - 6 * dp, y, x + (-6 + 4 * a) * dp, y + 4 * a * dp, ink);
                if (b > 0) c.drawLine(x - 2 * dp, y + 4 * dp, x + (-2 + 8 * b) * dp, y + (4 - 9 * b) * dp, ink);
                break;
            }
            case ERROR:   // an arrow going round: tap to try again
                at.set(x - 6.5f * dp, y - 6.5f * dp, x + 6.5f * dp, y + 6.5f * dp);
                ink.setStrokeWidth(2.4f * dp);
                c.drawArc(at, 20, 262, false, ink);
                ink.setStyle(Paint.Style.FILL);
                head.rewind(); head.moveTo(x + 6.4f * dp, y - 5.4f * dp); head.lineTo(x + .6f * dp, y - 10 * dp); head.lineTo(x + .4f * dp, y - 2.8f * dp); head.close();
                c.drawPath(head, ink);
                break;
            default:      // a question is waiting
                c.drawLine(x, y - 6.5f * dp, x, y + 1.5f * dp, ink); c.drawPoint(x, y + 6.8f * dp, ink);
        }
    }
}
