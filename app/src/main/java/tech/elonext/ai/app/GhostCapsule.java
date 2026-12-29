package tech.elonext.ai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.design.Motion;

/**
 * GHOST ONE at the top of the app: the robot, two words and, while the microphone hears, a wave with its measured level.
 * It opens when something happens and closes by itself; it never covers the screen and never shows a percentage.
 */
final class GhostCapsule extends LinearLayout {
    private final RobotFace robot;
    private final TextView words;
    private final Wave wave;
    private final BooleanSupplier still;
    private GhostState state;
    private boolean compact;

    GhostCapsule(Context c, BooleanSupplier still) {
        super(c);
        this.still = still;
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Ui.dp(c, 48));
        robot = new RobotFace(c, still);
        addView(robot, new LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32)));
        words = Ui.text(c, "", 12, 0xFFD8E3DE, false);
        words.setSingleLine(true); words.setMaxWidth(Ui.dp(c, 128));
        words.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the capsule says it
        LayoutParams wp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        wp.setMarginStart(Ui.dp(c, 6));
        addView(words, wp);
        wave = new Wave(c);
        LayoutParams vp = new LayoutParams(Ui.dp(c, 16), Ui.dp(c, 14));
        vp.setMarginStart(Ui.dp(c, 6));
        addView(wave, vp);
        setStateListAnimator(Ui.press(this));
    }

    /** The capsule itself: a dark drop in both themes, with the border of the state. */
    static GradientDrawable shell(Context c, GhostState s, float radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {0xFF293632, 0xFF151C1B, 0xFF101615});
        g.setCornerRadius(Ui.dp(c, radius));
        g.setStroke(Math.max(1, Ui.dp(c, 1)), border(s));
        return g;
    }

    static int border(GhostState s) {
        switch (s) {
            case EXECUTING: return 0xFFBC774A;
            case CONFIRM: return 0xFFCD9B6A;
            case DONE: return 0xFF6C997D;
            case ERROR: return 0xFFCD7666;
            default: return 0xFF45524E;
        }
    }

    /** The light of a state on the capsule, dark in both themes. */
    static int light(tech.elonext.ai.design.RobotState s) {
        switch (s) {
            case LISTENING: case THINKING: case EXECUTING: return tech.elonext.ai.design.Palette.ORBITAL;
            case RESPONDING: case ATTENTION: return tech.elonext.ai.design.Palette.ORANGE;
            case ERROR: return tech.elonext.ai.design.Palette.ROSE;
            case SILENT: return tech.elonext.ai.design.Palette.ASH;
            default: return tech.elonext.ai.design.Palette.SAGE;
        }
    }

    /** @param inner another screen has its own title: at rest only the robot stays. */
    void show(GhostState next, int event, boolean inner) {
        robot.show(next.face(), event);
        if (next == state && inner == compact) return;
        boolean words = next.open() || !inner;
        if (state != null && isLaidOut() && getParent() instanceof ViewGroup && ValueAnimator.areAnimatorsEnabled() && !still.getAsBoolean()) {
            TransitionSet t = new TransitionSet().addTransition(new ChangeBounds()).addTransition(new Fade());
            t.setDuration(Motion.CAPSULE).setInterpolator(new PathInterpolator(.15f, .8f, .25f, 1));
            TransitionManager.beginDelayedTransition((ViewGroup) getParent(), t);
        }
        state = next; compact = inner;
        this.words.setText(next.label);
        this.words.setVisibility(words ? VISIBLE : GONE);
        wave.setVisibility(next == GhostState.LISTENING ? VISIBLE : GONE);
        int v = Ui.dp(getContext(), 4);
        setBackground(new InsetDrawable(shell(getContext(), next, 28), 0, v, 0, v));
        setPadding(Ui.dp(getContext(), 6), v, Ui.dp(getContext(), words ? 12 : 6), v);
        setAlpha(next == GhostState.GAME ? .72f : 1f);
        setContentDescription("GHOST ONE. " + next.label.replace("…", "") + ". " + next.detail);
    }

    void level(float rms) { if (state == GhostState.LISTENING || state == GhostState.RESPONDING) { robot.level(rms); wave.level(rms); } }

    void restart() { robot.restart(); }
    void close() { robot.close(); }

    /** Bars as high as the voice just measured; flat when there is no sound. */
    static final class Wave extends View {
        private static final float[] SHAPE = {.55f, 1, .8f, .45f};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float level;
        Wave(Context c) { super(c); p.setColor(tech.elonext.ai.design.Palette.ORBITAL); p.setStrokeCap(Paint.Cap.ROUND); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void level(float v) {
            if (Float.isNaN(v) || Float.isInfinite(v)) return;
            level = .5f * level + .5f * Math.max(0, Math.min(1, v));
            postInvalidateOnAnimation();
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth() / 8f, h = getHeight();
            p.setStrokeWidth(w);
            for (int i = 0; i < 4; i++) {
                float half = Math.max(.01f, (h - w) / 2 * SHAPE[i] * level), x = w * (1 + 2 * i);
                c.drawLine(x, h / 2 - half, x, h / 2 + half, p);
            }
        }
    }
}
