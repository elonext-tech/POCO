package tech.elonext.ai.app;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

/**
 * Lays children side by side and continues on the next line when the next one does not fit. No child is ever
 * narrower than its text asks for, so a button never breaks a word in the middle (large fonts, small screens).
 */
final class Flow {
    private Flow() {}

    static final class Row extends LinearLayout {
        Row(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { int[] s = size(this, w); setMeasuredDimension(resolveSize(s[0], w), resolveSize(s[1], h)); }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) { place(this, r - l, getGravity()); }
    }

    static final class Radios extends RadioGroup {
        Radios(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { int[] s = size(this, w); setMeasuredDimension(resolveSize(s[0], w), resolveSize(s[1], h)); }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) { place(this, r - l, getGravity()); }
    }

    private static int[] size(ViewGroup g, int widthSpec) {
        int pad = g.getPaddingLeft() + g.getPaddingRight();
        int max = View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE / 2 : View.MeasureSpec.getSize(widthSpec) - pad;
        int x = 0, y = 0, line = 0, widest = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v.getVisibility() == View.GONE) continue;
            v.measure(View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (v instanceof TextView) {   // some fonts draw past the width they report, and the last letter was cut
                int room = Math.min(max, v.getMeasuredWidth() + Ui.dp(g.getContext(), 4));
                v.measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            }
            ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            if (x > 0 && x + v.getMeasuredWidth() > max) { y += line; x = 0; line = 0; }
            widest = Math.max(widest, x + v.getMeasuredWidth());
            x += v.getMeasuredWidth() + p.getMarginEnd();
            line = Math.max(line, p.topMargin + v.getMeasuredHeight() + p.bottomMargin);
        }
        return new int[] {widest + pad, y + line + g.getPaddingTop() + g.getPaddingBottom()};
    }

    private static void place(ViewGroup g, int width, int gravity) {
        int max = width - g.getPaddingLeft() - g.getPaddingRight(), y = g.getPaddingTop(), n = g.getChildCount();
        boolean center = (gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.CENTER_HORIZONTAL;
        for (int first = 0; first < n; ) {
            int x = 0, used = 0, line = 0, end = first;
            for (; end < n; end++) {
                View v = g.getChildAt(end);
                if (v.getVisibility() == View.GONE) continue;
                if (x > 0 && x + v.getMeasuredWidth() > max) break;
                ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                used = x + v.getMeasuredWidth();
                x += v.getMeasuredWidth() + p.getMarginEnd();
                line = Math.max(line, p.topMargin + v.getMeasuredHeight() + p.bottomMargin);
            }
            int at = g.getPaddingLeft() + (center ? Math.max(0, (max - used) / 2) : 0);
            for (int i = first; i < end; i++) {
                View v = g.getChildAt(i);
                if (v.getVisibility() == View.GONE) continue;
                ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                v.layout(at, y + p.topMargin, at + v.getMeasuredWidth(), y + p.topMargin + v.getMeasuredHeight());
                at += v.getMeasuredWidth() + p.getMarginEnd();
            }
            y += line; first = end;
        }
    }
}
