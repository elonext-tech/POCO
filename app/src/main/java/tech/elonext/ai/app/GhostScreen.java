package tech.elonext.ai.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import tech.elonext.ai.design.GhostState;
import tech.elonext.ai.design.Motion;
import tech.elonext.ai.design.Navigation;

/** GHOST ONE: what each expression means, tried by touch and always called a demonstration, and how the capsule behaves. */
final class GhostScreen {
    private GhostScreen() {}

    /** Shows or hides the capsule. It changes nothing of the voice, the background listening or the commands. */
    static final String PREF = "ghost_capsule";

    static View build(MainActivity a, Core core) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        Ui.intro(col, "GHOST ONE", "Mostra em um olhar o que estou fazendo.");

        FrameLayout frame = new FrameLayout(a);
        frame.setBackground(Ui.round(a, 0xFF121917, 22, 0xFF2B3431));
        LinearLayout big = Ui.row(a), words = Ui.stack(a);
        big.setMinimumHeight(Ui.dp(a, 72));
        RobotFace bot = new RobotFace(a, a::still);
        big.addView(bot, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.dp(a, 56)));
        TextView name = Ui.text(a, "", 16, 0xFFF2F4F1, true), detail = Ui.text(a, "", 13, 0xFFA3AFA9, false);
        words.addView(name); words.addView(detail);
        words.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 6), 0);
        big.addView(words);
        frame.addView(big, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 150));
        fp.topMargin = Ui.dp(a, 14);
        col.addView(frame, fp);
        TextView which = Ui.muted(a, "");
        which.setPadding(0, Ui.dp(a, 10), 0, 0);
        which.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(which);

        int[] event = {0};
        java.util.function.BiConsumer<GhostState, Boolean> put = (s, real) -> {
            if (big.isLaidOut() && !a.still()) {
                android.transition.TransitionManager.beginDelayedTransition(frame, new android.transition.ChangeBounds().setDuration(Motion.CAPSULE).setInterpolator(Ui.ease()));
            }
            bot.show(s.face(), ++event[0]);
            big.setBackground(GhostCapsule.shell(a, s, s == GhostState.CONFIRM ? 22 : 36));
            big.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
            big.setAlpha(s == GhostState.GAME ? .72f : 1f);
            boolean open = s != GhostState.IDLE && s != GhostState.GAME;
            words.setVisibility(open ? View.VISIBLE : View.GONE);
            name.setText(s.label); detail.setText(s.detail);
            which.setText(real ? "Agora: " + s.detail.toLowerCase(Ui.PT) + "." : "Demonstração de “" + s.label.replace("…", "") + "”. Nada está sendo executado.");
        };
        put.accept(a.ghost(), true);

        col.addView(Ui.section(a, "Veja cada estado"));
        GhostState[] all = GhostState.values();
        View[] chips = new View[all.length];
        for (int i = 0; i < all.length; i++) {
            GhostState s = all[i];
            chips[i] = Ui.chip(a, s == GhostState.IDLE ? "Em repouso" : s.label.replace("…", ""), v -> put.accept(s, false));
        }
        col.addView(Ui.actions(a, chips));

        LinearLayout box = Ui.group(col, "Comportamento");
        HubScreen.ghost(a, box);
        HubScreen.game(a, core, box);
        HubScreen.calm(a, core, box);
        LinearLayout over = Ui.group(col, "Sobre outros aplicativos");
        GhostIsland.Support how = GhostIsland.support(a);
        over.addView(Ui.switchRow(a, R.drawable.robot_line, "No topo do celular", on -> !on ? "Só o aviso comum da escuta"
                : how == GhostIsland.Support.CHIP ? "Aparece durante a conversa e sai sozinho" : how == GhostIsland.Support.BLOCKED ? "O Android está bloqueando: toque em Permitir" : "Este Android mostra na área de avisos",
            core.prefs.getBoolean(GhostIsland.PREF, true), on -> core.prefs.edit().putBoolean(GhostIsland.PREF, on).apply()));
        if (how == GhostIsland.Support.BLOCKED) Ui.add(over, Ui.button(a, "Permitir no topo", false, v -> {
            try { a.startActivity(GhostIsland.settings(a)); } catch (android.content.ActivityNotFoundException e) { a.toast("Este celular não tem essa opção. O aviso compacto continua."); }
        }));
        boolean held = AssistantRole.held(a);
        over.addView(Ui.listRow(a, R.drawable.ic_modules, held ? "Pronto para aparecer" : "Falta escolher o ELONEXT como assistente",
            held ? "Use o gesto de assistente do Android em qualquer aplicativo" : "Assim o Android o mostra sem permissão de sobreposição", v -> a.show("Assistente do Android")));
        TextView why = Ui.muted(a, "O topo do celular pertence ao Android: ele escolhe o lugar e dá a vez à música e a outros avisos. O que você diz e as respostas não aparecem ali. Não uso a permissão de sobrepor aplicativos.");
        why.setPadding(0, Ui.dp(a, 10), 0, 0);
        col.addView(why);
        return root[0];
    }
}
