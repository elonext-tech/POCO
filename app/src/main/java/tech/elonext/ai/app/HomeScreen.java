package tech.elonext.ai.app;

import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import tech.elonext.ai.design.AssistantState;
import tech.elonext.ai.design.Palette;

/**
 * The invisible interface: the planet, one short line and one button. The name and the way to the Control Center are in
 * the header; nothing else lives here. Everything shown is the real state of the voice (AssistantState).
 */
final class HomeScreen {
    final LinearLayout view;
    private final MainActivity a;
    private final FrameLayout stage;
    private final TextView state, mode;
    private final Button button;
    private AssistantState shown;

    HomeScreen(MainActivity a) {
        this.a = a;
        view = Ui.column(a);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        stage = new FrameLayout(a);
        view.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        state = Ui.text(a, "", 18, Ui.TEXT, false);
        state.setGravity(Gravity.CENTER);
        state.setPadding(Ui.dp(a, 32), Ui.dp(a, 8), Ui.dp(a, 32), 0);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        view.addView(state, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mode = Ui.muted(a, "");
        mode.setGravity(Gravity.CENTER);
        mode.setVisibility(View.GONE);
        view.addView(mode, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        button = Ui.secondary(a, "", v -> a.homeAction(shown == null ? AssistantState.Action.ACTIVATE : shown.action));
        button.setTextSize(16);
        button.setMinWidth(Ui.dp(a, 232));
        button.setMinHeight(Ui.dp(a, 60));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(a, 28); bp.bottomMargin = Ui.dp(a, 44);
        view.addView(button, bp);
    }

    /** The one planet instance (one GL context at most), or the drawn ring when the owner turned the planet off. */
    void mount(PlanetView planet) {
        View v = planet;
        if (planet == null) { if (stage.getChildCount() > 0) return; CoreView ring = new CoreView(a); v = ring; }
        if (v.getParent() == stage) return;
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMargins(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0);
        stage.addView(v, lp);
    }

    void mode(String text) {
        mode.setText(text);
        mode.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    void show(AssistantState s) {
        if (s == shown) return;
        shown = s;
        state.setText(s.text);
        state.setTextColor(s == AssistantState.ERRO ? Ui.WARN : s == AssistantState.DESATIVADO || s == AssistantState.PAUSADO ? Ui.MUTED : Ui.TEXT);
        button.setText(s.action.label);
        // Off: a solid platinum key, the only bright object on the screen. On: it recedes into carbon.
        boolean invite = s.action == AssistantState.Action.ACTIVATE;
        button.setTextColor(invite ? Ui.BG : Ui.TEXT);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(Palette.alpha(Ui.ACCENT, 0x40)),
            invite ? Ui.round(a, Ui.TEXT, 16, 0) : Ui.round(a, Ui.SURFACE, 16, Ui.LINE), null));
    }
}
