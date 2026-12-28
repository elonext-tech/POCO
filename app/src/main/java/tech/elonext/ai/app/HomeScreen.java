package tech.elonext.ai.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.design.RobotState;

/** Início: the character, a greeting, what the assistant is really doing, one field and the four most used places. */
final class HomeScreen {
    final ScrollView view;
    private final MainActivity a;
    private final FrameLayout stage, markSlot;
    private final TextView hello, state;

    HomeScreen(MainActivity a) {
        this.a = a;
        view = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        int m = Ui.margin(a);
        col.setPadding(m, Ui.dp(a, 12), m, Ui.dp(a, 16));
        view.addView(col);
        stage = new FrameLayout(a);
        col.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.stage(a, 192)));
        hello = Ui.display(a, "");
        hello.setGravity(Gravity.CENTER);
        hello.setPadding(0, Ui.dp(a, 8), 0, 0);
        col.addView(hello, Ui.full());
        TextView ask = Ui.text(a, "O que vamos fazer hoje?", 16, Ui.MUTED, false);
        ask.setGravity(Gravity.CENTER);
        ask.setPadding(0, Ui.dp(a, 6), 0, 0);
        col.addView(ask, Ui.full());
        LinearLayout status = Ui.row(a);
        status.setGravity(Gravity.CENTER);
        markSlot = new FrameLayout(a);
        status.addView(markSlot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 24)));
        state = Ui.muted(a, "");
        state.setPadding(Ui.dp(a, 6), 0, 0, 0);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.addView(state);
        status.setMinimumHeight(Ui.dp(a, 36));
        col.addView(status, Ui.full());
        LinearLayout.LayoutParams lp = Ui.full();
        lp.topMargin = Ui.dp(a, 6);
        col.addView(new Composer(a, "Escreva ou fale um comando", false, a::askInChat).view, lp);
        col.addView(Ui.section(a, "Acesso rápido"));
        String[][] rows = {{Navigation.AGENDA, "Compromissos do dia"}, {Navigation.APPS, "Abrir apps instalados"},
            {Navigation.TASKS, "Organize seu dia"}, {Navigation.MEMORY, "Gerencie o que foi salvo"}};
        for (String[] r : rows) col.addView(Ui.listRow(a, HubScreen.icon(r[0]), Navigation.find(r[0]).title, r[1], v -> a.show(r[0])));
    }

    /** The phone was turned: the character takes the side that fits. */
    void fit() {
        stage.getLayoutParams().height = Ui.stage(a, 192); stage.requestLayout();
        if (stage.getChildCount() == 0) return;
        View robot = stage.getChildAt(0);
        robot.getLayoutParams().width = robot.getLayoutParams().height = Ui.stage(a, 192); robot.requestLayout();
    }

    void mount(RobotView robot, String owner) {
        Ui.place(robot, stage, new FrameLayout.LayoutParams(Ui.stage(a, 192), Ui.stage(a, 192), Gravity.CENTER));
        Ui.place(robot.mark(), markSlot, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        hello.setText(owner == null || owner.trim().isEmpty() ? "Olá." : "Olá, " + owner.trim() + ".");
    }

    void status(RobotState s, String text) {
        if (!text.contentEquals(state.getText())) state.setText(text);
        state.setTextColor(s == RobotState.IDLE || s == RobotState.SILENT ? Ui.MUTED : RobotView.color(s));
    }
}
