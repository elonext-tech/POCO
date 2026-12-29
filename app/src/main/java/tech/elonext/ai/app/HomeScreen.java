package tech.elonext.ai.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.design.Palette;
import tech.elonext.ai.design.RobotState;

/** Início: the robot, what the assistant is really doing, one field, the most used places, three switches and what was done last. */
final class HomeScreen {
    final ScrollView view;
    private final MainActivity a;
    private final LinearLayout hero, copy, assistant, recent;
    private final FrameLayout stage;
    private final TextView hello, state;
    private final View dot;

    HomeScreen(MainActivity a) {
        this.a = a;
        view = new ScrollView(a);
        LinearLayout col = Ui.stack(a);
        int m = Ui.margin(a);
        col.setPadding(m, Ui.dp(a, 14), m, Ui.dp(a, 24));
        view.addView(col);

        // The stage is dark in both themes: its texts have their own colours, which do not follow the page.
        hero = Ui.stack(a);
        hero.setClipChildren(false);
        stage = new FrameLayout(a);
        stage.setClipChildren(false);
        copy = Ui.stack(a);
        LinearLayout pill = Ui.row(a);
        pill.setBackground(Ui.round(a, 0xFF25352E, 18, 0xFF395045));
        pill.setPadding(Ui.dp(a, 11), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
        dot = new View(a);
        pill.addView(dot, new LinearLayout.LayoutParams(Ui.dp(a, 7), Ui.dp(a, 7)));
        state = Ui.text(a, "", 12.5f, 0xFFB8D5C0, false);
        state.setPadding(Ui.dp(a, 8), 0, 0, 0);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        pill.addView(state);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.bottomMargin = Ui.dp(a, 14);
        copy.addView(pill, pp);
        hello = Ui.display(a, "");
        hello.setTextColor(Palette.IVORY);
        copy.addView(hello);
        TextView sub = Ui.text(a, "Seu assistente, suas tarefas e sua rotina. Tudo em um só lugar.", 15, Palette.ASH, false);
        sub.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 8));
        copy.addView(sub);
        Button call = Ui.primary(a, "Chamar IT", v -> a.talk(true)), write = Ui.secondary(a, "Conversar", v -> a.show(Navigation.CHAT));
        call.setTextColor(Palette.ON_ORANGE); call.setBackground(Ui.pressable(a, Palette.ORANGE, 0));
        write.setTextColor(Palette.IVORY); write.setBackground(Ui.pressable(a, 0xFF222D27, 0xFF445149));
        copy.addView(Ui.actions(a, call, write));
        hero.addView(stage); hero.addView(copy);
        col.addView(hero, Ui.full());
        fit();

        LinearLayout.LayoutParams lp = Ui.full();
        lp.topMargin = Ui.dp(a, 14);
        col.addView(new Composer(a, "Escreva ou fale um comando", false, a::askInChat).view, lp);

        LinearLayout head = Ui.row(a);
        head.addView(Ui.section(a, "Acesso rápido"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.tertiary(a, "Ver capacidades", v -> a.show(Navigation.MODULES)));
        col.addView(head);
        Ui.grid(col, place(Navigation.AGENDA, "Agenda", "Compromissos do dia"), place("Ferramentas", "Comandos", "O que posso executar"),
            place(Navigation.MUSIC, "Música", "Controle do que toca"), place(Navigation.MEMORY, "Memória", "O que foi salvo"),
            place(Navigation.TASKS, "Notas e tarefas", "Organize seu dia"), place(Navigation.APPS, "Aplicativos", "Abrir apps instalados"));
        assistant = Ui.group(col, "Seu assistente");
        recent = Ui.group(col, "Atividade recente");
    }

    private View place(String screen, String name, String detail) { return Ui.quick(a, HubScreen.icon(screen), name, detail, v -> a.show(screen)); }

    /** Side by side when there is width for it; the phone upright shows the robot above the words. */
    void fit() {
        Configuration k = a.getResources().getConfiguration();
        boolean wide = k.screenWidthDp >= 600, low = k.screenHeightDp < 480;
        int side = Ui.dp(a, low ? 160 : 208), pad = Ui.dp(a, 22);
        hero.setBackground(sky(a, side, wide));
        hero.setPadding(pad, low ? Ui.dp(a, 12) : pad, pad, pad);
        hero.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sp = wide ? new LinearLayout.LayoutParams(0, side, 1) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, side);
        if (!wide) sp.bottomMargin = Ui.dp(a, 14);
        stage.setLayoutParams(sp);
        copy.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1) : Ui.full());
        if (stage.getChildCount() > 0) stage.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
    }

    private static GradientDrawable sky(Context c, int side, boolean wide) {
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[] {0xFF1E3642, 0xFF182825, 0xFF171E1C});
        g.setGradientRadius(side * 1.35f);
        g.setGradientCenter(wide ? .26f : .5f, wide ? .5f : .3f);
        g.setCornerRadius(Ui.dp(c, 26));
        g.setStroke(Math.max(1, Ui.dp(c, 1)), 0xFF31433B);
        return g;
    }

    void mount(RobotView robot, String owner) {
        Ui.place(robot, stage, new FrameLayout.LayoutParams(1, 1));
        fit();
        hello.setText(owner == null || owner.trim().isEmpty() ? "Olá." : "Olá, " + owner.trim() + ".");
        assistant.removeAllViews();
        HubScreen.voice(a, assistant); HubScreen.background(a, assistant); HubScreen.ghost(a, assistant);
        List<String[]> done = a.activity(3);
        recent.removeAllViews();
        for (String[] d : done) recent.addView(Ui.listRow(a, R.drawable.ic_history, d[1], d[0], (View) null, null));
        if (done.isEmpty()) recent.addView(Ui.listRow(a, R.drawable.ic_history, "Nada executado ainda", "O que eu fizer por você aparece aqui.", (View) null, null));
        else recent.addView(Ui.listRow(a, 0, "Ver todas as ações", "", v -> a.show("Execuções")));
    }

    /** At rest and with nothing written yet: the first words appear at once, the measured ones a moment later. */
    boolean idle() { return state.length() == 0; }

    void status(RobotState s, String text) {
        if (!text.contentEquals(state.getText())) state.setText(text);
        dot.setBackground(Ui.round(a, GhostCapsule.light(s), 4, 0));
    }
}
