package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.Canvas;
import android.animation.ValueAnimator;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import tech.elonext.ai.governor.VisualPolicy.Effects;

/**
 * The living core (§17): a ring that moves only with real events, never on a timer.
 * <ul>
 *   <li>IDLE: still ring, nothing redraws;</li>
 *   <li>LISTENING: radius follows the measured microphone level (dBFS from AudioCapture), brighter while speech is detected;</li>
 *   <li>THINKING: an arc that advances one step per real pipeline event (a stage such as "lembrando" or "pensando",
 *       or a generated token); when nothing arrives, the arc stops, it does not pretend to work;</li>
 *   <li>SPEAKING: filled ring while the voice is actually playing;</li>
 *   <li>ERROR: red ring until the next state.</li>
 * </ul>
 * The current state is also exposed as text for accessibility, so the meaning does not depend on color or motion.
 * <p>How rich each redraw is comes from {@link tech.elonext.ai.governor.VisualPolicy}: FULL draws the abstract
 * "holographic" core (three rings at different depths, a soft glow, counter-rotating arcs while thinking, and one
 * 220 ms transition per state change); REDUCED keeps the rings without glow or transition; STILL is a single flat
 * ring. Nothing here runs on a timer: the only animator is the one-shot transition, which Android itself shortens
 * or skips when the owner reduced animations.</p>
 */
final class CoreView extends View {
    enum State { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private State state = State.IDLE;
    private float level;          // 0..1 from the microphone
    private boolean speech;
    private int events;           // real pipeline events since THINKING started
    private Effects effects = Effects.REDUCED;
    private float mix = 1f;       // 0→1 during the one-shot transition after a state change (FULL only)
    private ValueAnimator transition;
    private RadialGradient glow;
    private int glowColor, glowW, glowH;

    CoreView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(3 * d);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(5 * d); arc.setStrokeCap(Paint.Cap.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setMinimumHeight((int) (120 * d));
        describe();
    }

    void set(State s) {
        if (s == state) return;
        state = s;
        if (s == State.THINKING) events = 0;
        if (s != State.LISTENING) { level = 0; speech = false; }
        describe();
        if (transition != null) transition.cancel();
        if (effects == Effects.FULL && isAttachedToWindow()) {
            transition = ValueAnimator.ofFloat(0f, 1f).setDuration(220);
            transition.addUpdateListener(a -> { mix = (float) a.getAnimatedValue(); invalidate(); });
            transition.start();
        } else { mix = 1f; invalidate(); }
    }

    /** Visual richness chosen by VisualPolicy from the measured device state. */
    void effects(Effects e) {
        if (e == null || e == effects) return;
        effects = e;
        if (e != Effects.FULL && transition != null) { transition.cancel(); mix = 1f; }
        invalidate();
    }

    Effects effects() { return effects; }

    @Override protected void onDetachedFromWindow() {
        if (transition != null) transition.cancel();
        super.onDetachedFromWindow();
    }

    /** A measured microphone level; only used while listening. */
    void level(double dbfs, boolean speechDetected) {
        if (state != State.LISTENING) return;
        level = (float) Math.max(0, Math.min(1, (dbfs + 70) / 60));
        speech = speechDetected;
        invalidate();
    }

    /** One real pipeline event (stage change or generated token) while thinking. */
    void event() {
        if (state != State.THINKING) return;
        events++;
        invalidate();
    }

    State state() { return state; }

    private void describe() {
        switch (state) {
            case LISTENING: setContentDescription("Núcleo: ouvindo"); break;
            case THINKING: setContentDescription("Núcleo: processando o pedido"); break;
            case SPEAKING: setContentDescription("Núcleo: falando"); break;
            case ERROR: setContentDescription("Núcleo: erro"); break;
            default: setContentDescription("Núcleo: em repouso"); break;
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (effects == Effects.STILL) { drawStill(c); return; }
        float cx = getWidth() / 2f, cy = getHeight() / 2f, base = Math.min(getWidth(), getHeight()) * 0.30f;
        int color = state == State.ERROR ? Ui.DANGER : state == State.IDLE ? Ui.MUTED : Ui.ACCENT;
        boolean full = effects == Effects.FULL;
        float ease = full ? 1f - (1f - mix) * (1f - mix) : 1f;              // ease-out of the one-shot transition
        float r = base * (0.92f + 0.08f * ease);
        if (state == State.LISTENING) r *= 0.85f + 0.35f * level;
        if (full && state != State.IDLE) {
            if (glow == null || glowColor != color || glowW != getWidth() || glowH != getHeight()) {
                glow = new RadialGradient(cx, cy, base * 1.6f, (color & 0x00FFFFFF) | 0x50000000, color & 0x00FFFFFF, Shader.TileMode.CLAMP);
                glowColor = color; glowW = getWidth(); glowH = getHeight();
            }
            fill.setShader(glow);
            fill.setAlpha((int) (255 * ease * (state == State.LISTENING ? 0.6f + 0.4f * level : 1f)));
            c.drawCircle(cx, cy, base * 1.6f, fill);
            fill.setShader(null);
            fill.setAlpha(255);
        }
        if (state == State.LISTENING || state == State.SPEAKING) {
            fill.setColor((color & 0x00FFFFFF) | (state == State.SPEAKING ? 0x44000000 : speech ? 0x55000000 : 0x22000000));
            c.drawCircle(cx, cy, r * 0.78f, fill);
        }
        // Three rings at different depths: the inner one follows the voice more, the outer one less (parallax).
        float inner = state == State.LISTENING ? r * (0.70f + 0.12f * level) : r * 0.78f;
        float outer = state == State.LISTENING ? r * (1.12f + 0.04f * level) : r * 1.18f;
        ring.setColor(color); ring.setAlpha(255); c.drawCircle(cx, cy, r, ring);
        ring.setAlpha(140); c.drawCircle(cx, cy, inner, ring);
        ring.setAlpha((int) (70 * ease)); c.drawCircle(cx, cy, outer, ring);
        ring.setAlpha(255);
        if (state == State.THINKING) {
            arc.setColor(color);
            box.set(cx - outer, cy - outer, cx + outer, cy + outer);
            c.drawArc(box, -90 + (events * 23) % 360, 70, false, arc);      // advances only per real event
            box.set(cx - inner, cy - inner, cx + inner, cy + inner);
            arc.setAlpha(160);
            c.drawArc(box, 90 - (events * 37) % 360, 50, false, arc);       // counter-rotating, same events
            arc.setAlpha(255);
        }
    }

    /** STILL: the original single ring, cheapest to draw. */
    private void drawStill(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, base = Math.min(getWidth(), getHeight()) * 0.30f;
        int color = state == State.ERROR ? Ui.DANGER : state == State.IDLE ? Ui.MUTED : Ui.ACCENT;
        ring.setColor(color);
        arc.setColor(color);
        float r = base;
        if (state == State.LISTENING) {
            r = base * (0.85f + 0.35f * level);
            fill.setColor((speech ? 0x553DDC97 : 0x223DDC97));
            c.drawCircle(cx, cy, r, fill);
        } else if (state == State.SPEAKING) {
            fill.setColor(0x443DDC97);
            c.drawCircle(cx, cy, r, fill);
        }
        c.drawCircle(cx, cy, r, ring);
        if (state == State.THINKING) {
            box.set(cx - r - 10, cy - r - 10, cx + r + 10, cy + r + 10);
            c.drawArc(box, -90 + (events * 23) % 360, 70, false, arc);   // advances only per real event
        }
    }
}
