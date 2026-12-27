package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Audio wave component: the last 40 measured microphone levels as thin bars. It redraws only when a real level
 * arrives (no timer), so silence and a stopped microphone look still.
 */
final class WaveView extends View {
    private final float[] levels = new float[40];
    private final boolean[] speech = new boolean[40];
    private int head;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();

    WaveView(Context c) {
        super(c);
        setMinimumHeight(Ui.dp(c, 40));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the dBFS text next to it is what TalkBack reads
    }

    void level(double dbfs, boolean isSpeech) {
        levels[head] = (float) Math.max(0, Math.min(1, (dbfs + 70) / 60));
        speech[head] = isSpeech;
        head = (head + 1) % levels.length;
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), w), Ui.dp(getContext(), 40));
    }

    @Override protected void onDraw(Canvas c) {
        int n = levels.length;
        float slot = getWidth() / (float) n, w = Math.max(2f, slot * 0.45f), mid = getHeight() / 2f, r = w / 2f;
        for (int i = 0; i < n; i++) {
            int k = (head + i) % n;
            float half = Math.max(r, levels[k] * mid * 0.95f);
            paint.setColor(speech[k] ? (Ui.theme.dark ? Ui.ACCENT_ACTIVE : Ui.ACCENT) : Ui.LINE);
            float x = i * slot + (slot - w) / 2f;
            bar.set(x, mid - half, x + w, mid + half);
            c.drawRoundRect(bar, r, r, paint);
        }
    }
}
