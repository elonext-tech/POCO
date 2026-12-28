package tech.elonext.ai.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.design.RobotState;

/** Modo de voz: what the microphone really does, the words as they are recognized and the answer in text. */
final class VoiceScreen {
    final ScrollView view;
    private final MainActivity a;
    private final FrameLayout stage, markSlot;
    private final TextView title, detail, caption, heard, answer, soundText;
    private final ImageView sound, mic;
    private RobotState shown;

    VoiceScreen(MainActivity a) {
        this.a = a;
        view = new ScrollView(a);
        view.setFillViewport(true);
        LinearLayout col = Ui.column(a);
        int m = Ui.margin(a);
        col.setPadding(m, Ui.dp(a, 12), m, Ui.dp(a, 12));
        view.addView(col);
        stage = new FrameLayout(a);
        col.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.stage(a, 220)));
        title = Ui.display(a, "");
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(a, 8), 0, 0);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(title, Ui.full());
        detail = Ui.text(a, "", 16, Ui.MUTED, false);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, Ui.dp(a, 6), 0, 0);
        col.addView(detail, Ui.full());
        markSlot = new FrameLayout(a);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 40));
        mp.topMargin = Ui.dp(a, 14); mp.bottomMargin = Ui.dp(a, 10);
        col.addView(markSlot, mp);
        caption = Ui.muted(a, "Transcrição em tempo real");
        caption.setGravity(Gravity.CENTER);
        col.addView(caption, Ui.full());
        heard = Ui.text(a, "", 17, Ui.TEXT, false);
        heard.setGravity(Gravity.CENTER);
        heard.setPadding(0, Ui.dp(a, 6), 0, 0);
        col.addView(heard, Ui.full());
        answer = Ui.text(a, "", 15, Ui.TEXT, false);
        answer.setPadding(0, Ui.dp(a, 10), 0, 0);
        answer.setTextIsSelectable(true);
        col.addView(answer, Ui.full());
        View space = new View(a);
        col.addView(space, new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout controls = Ui.row(a);
        LinearLayout.LayoutParams cp = Ui.full();
        cp.topMargin = Ui.dp(a, 14); cp.bottomMargin = Ui.dp(a, 12);
        sound = Ui.plainIcon(a, R.drawable.ic_sound_off, "", v -> a.toggleSound());
        soundText = Ui.muted(a, "");
        controls.addView(side(sound, soundText), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mic = Ui.iconButton(a, R.drawable.ic_mic, "Falar", true, v -> a.micTapped());
        mic.setBackground(Ui.round(a, Ui.ACCENT, 36, 0));
        controls.addView(mic, new LinearLayout.LayoutParams(Ui.dp(a, 72), Ui.dp(a, 72)));
        ImageView text = Ui.plainIcon(a, R.drawable.ic_chat, "Continuar por texto", v -> a.show(Navigation.CHAT));
        controls.addView(side(text, Ui.muted(a, "Texto")), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(controls, cp);
        Button end = Ui.secondary(a, "Encerrar", v -> a.endVoice());
        col.addView(end, Ui.full());
        TextView note = Ui.muted(a, "Respostas aparecem apenas em texto quando o som está desligado.");
        note.setPadding(0, Ui.dp(a, 10), 0, 0);
        col.addView(note);
    }

    private View side(ImageView icon, TextView name) {
        LinearLayout c = Ui.column(a);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(icon, new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        name.setGravity(Gravity.CENTER);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);   // the icon already says it
        c.addView(name);
        return c;
    }

    /** The phone was turned: the character takes the side that fits. */
    void fit() {
        stage.getLayoutParams().height = Ui.stage(a, 220); stage.requestLayout();
        if (stage.getChildCount() == 0) return;
        View robot = stage.getChildAt(0);
        robot.getLayoutParams().width = robot.getLayoutParams().height = Ui.stage(a, 216); robot.requestLayout();
    }

    void mount(RobotView robot) {
        shown = null;
        Ui.place(robot, stage, new FrameLayout.LayoutParams(Ui.stage(a, 216), Ui.stage(a, 216), Gravity.CENTER));
        Ui.place(robot.mark(), markSlot, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    void status(RobotState s, boolean muted, String problem) {
        sound.setImageResource(muted ? R.drawable.ic_sound_off : R.drawable.ic_sound_on);
        sound.setContentDescription(muted ? "Som desligado. Tocar para ligar as respostas por voz" : "Som ligado. Tocar para desligar as respostas por voz");
        soundText.setText(muted ? "Som desligado" : "Som ligado");
        String sub;
        switch (s) {
            case LISTENING: sub = "Fale naturalmente."; break;
            case ERROR: sub = problem == null ? "Toque no microfone para tentar de novo." : problem; break;
            case ATTENTION: sub = "Diga \u201cconfirmo\u201d ou responda em Texto."; break;
            case RESPONDING: sub = muted ? "Resposta em texto" : "Apresentando a resposta"; break;
            case IDLE: case SILENT: sub = "Toque no microfone para falar."; break;
            default: sub = s.detail;
        }
        if (!sub.contentEquals(detail.getText())) detail.setText(sub);
        if (s == shown) return;
        shown = s;
        title.setText(s == RobotState.LISTENING ? "Ouvindo" : s == RobotState.IDLE || s == RobotState.SILENT ? "Pronto" : s == RobotState.ERROR ? "Não deu certo" : s.label);
        boolean busy = s == RobotState.LISTENING || s == RobotState.THINKING || s == RobotState.EXECUTING || s == RobotState.RESPONDING;
        mic.setImageResource(busy ? R.drawable.ic_stop : R.drawable.ic_mic);
        mic.setContentDescription(s == RobotState.LISTENING ? "Parar de ouvir" : busy ? "Interromper" : "Falar");
    }

    void words(String said, String reply) {
        caption.setVisibility(said.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        heard.setText(said.isEmpty() ? "" : "\u201c" + said + "\u201d");
        answer.setText(reply);
        answer.setVisibility(reply.isEmpty() ? View.GONE : View.VISIBLE);
    }
}
