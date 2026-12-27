package tech.elonext.ai.app;

import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.design.Palette;
import java.util.ArrayList;
import java.util.List;

/** The one Control Center: eight categories, all closed at first and never two open at once. */
final class ControlCenter {
    private final MainActivity a;
    private final List<LinearLayout> bodies = new ArrayList<>();
    private final List<ImageView> arrows = new ArrayList<>();
    private final List<View> heads = new ArrayList<>();
    private int open = -1;

    ControlCenter(MainActivity a) { this.a = a; }

    void fill(LinearLayout col, int startOpen) {
        for (int i = 0; i < Navigation.CATEGORIES.size(); i++) {
            final int index = i;
            Navigation.Category c = Navigation.CATEGORIES.get(i);
            LinearLayout head = Ui.row(a);
            head.setMinimumHeight(Ui.dp(a, 64));
            head.setPadding(Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12));
            TextView name = Ui.text(a, c.name, 18, Ui.TEXT, false);
            head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            ImageView arrow = new ImageView(a);
            arrow.setImageResource(R.drawable.ic_chevron);
            arrow.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            head.addView(arrow, new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)));
            head.setBackground(ripple());
            head.setOnClickListener(v -> toggle(index));
            LinearLayout body = Ui.column(a);
            body.setPadding(0, 0, 0, Ui.dp(a, 12));
            body.setVisibility(View.GONE);
            for (Navigation.Item it : c.items) body.addView(line(it));
            View rule = new View(a);
            rule.setBackgroundColor(Ui.LINE);
            col.addView(head); col.addView(body);
            if (i < Navigation.CATEGORIES.size() - 1) col.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(a, 0.5f))));
            heads.add(head); bodies.add(body); arrows.add(arrow);
            describe(i, false);
        }
        if (startOpen >= 0) toggle(startOpen);
    }

    private View line(Navigation.Item it) {
        LinearLayout r = Ui.column(a);
        r.setMinimumHeight(Ui.dp(a, 56));
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        r.addView(Ui.text(a, it.title, 15.5f, Ui.TEXT, false));
        r.addView(Ui.muted(a, it.detail));
        r.setBackground(ripple());
        r.setContentDescription(it.title + ". " + it.detail);
        r.setOnClickListener(v -> a.show(it.screen));
        return r;
    }

    private RippleDrawable ripple() {
        return new RippleDrawable(ColorStateList.valueOf(Palette.alpha(Ui.ACCENT, 0x30)), null, new ColorDrawable(0xFFFFFFFF));
    }

    private void toggle(int i) {
        int was = open;
        open = was == i ? -1 : i;
        if (was >= 0) set(was, false);
        if (open >= 0) set(open, true);
        a.centerOpen = open;
    }

    private void set(int i, boolean on) {
        LinearLayout b = bodies.get(i);
        b.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) { b.setAlpha(0f); b.animate().alpha(1f).setDuration(Motion.PRESS).start(); }
        arrows.get(i).animate().rotation(on ? 90 : 0).setDuration(Motion.PRESS).start();
        describe(i, on);
    }

    private void describe(int i, boolean on) { heads.get(i).setContentDescription(Navigation.CATEGORIES.get(i).name + (on ? ", aberta" : ", fechada")); }
}
