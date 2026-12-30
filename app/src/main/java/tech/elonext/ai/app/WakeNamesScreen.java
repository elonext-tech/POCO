package tech.elonext.ai.app;

import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import tech.elonext.ai.design.Navigation;
import tech.elonext.ai.voice.WakeWord;
import java.util.List;

/** Ajustes › Voz e personalidade › Voz e fala › Nomes que me chamam: what wakes the assistant today, name by name, and the three recordings of a name of the owner. */
final class WakeNamesScreen {
    private WakeNamesScreen() {}

    static final String SCREEN = Navigation.WAKE_NAMES;
    static final String NEEDS = "Ainda não ouço este nome. Grave 3 vezes para eu aprender.";

    private static List<String> names(Core core) { return WakeWord.names(core.prefs.getString("voice_wake", null)); }

    /** One line for Voz e fala. */
    static String summary(VoiceStack vs) {
        StringBuilder b = new StringBuilder();
        for (String n : WakeWord.names(vs.wakeNames())) if (vs.howCalled(n).isEmpty()) b.append(b.length() == 0 ? "" : ", ").append(n);
        return b.length() == 0 ? vs.wakeNames() : "Falta gravar: " + b;
    }

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.margin(a), 0, Ui.margin(a), Ui.dp(a, 24));
        sv.addView(col);
        TextView step = Ui.label(a, "");
        step.setVisibility(View.GONE);
        step.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.add(col, Ui.card(a, Ui.body(a, "Com o assistente ativado, diga um destes nomes e eu respondo. Nome curto acerta menos; gravar a sua voz ajuda.")));
        col.addView(step);
        for (String n : names(core)) row(a, core, col, step, n);
        col.addView(Ui.section(a, "Outro nome"));
        EditText other = Ui.input(a, "Nome novo", false);
        Ui.add(col, other);
        Ui.add(col, Ui.actions(a, Ui.button(a, "Acrescentar", true, v -> {
            String n = other.getText().toString().replaceAll("[,;\\n]", " ").trim();
            if (tech.elonext.ai.util.Text.words(n).isEmpty()) { other.setError("Escreva o nome."); return; }
            if (n.length() > 40) { other.setError("Use até 40 letras."); return; }
            core.answersTo(n);
            a.refresh();
        })));
        Ui.add(col, Ui.muted(a, "Da gravação fica só uma lista de números, neste celular. O som é descartado. Os números são apagados quando você tira o nome."));
        return sv;
    }

    private static void row(MainActivity a, Core core, LinearLayout col, TextView step, String n) {
        String how = core.voice().howCalled(n);
        boolean mine = LightNames.recorded(core, n);
        View record = !mine && LightNames.isReady(core, n) && !LightNames.small(n) ? null : named(Ui.button(a, mine ? "Gravar de novo" : "Gravar 3 vezes", how.isEmpty(), v -> a.withMic(() -> record(a, core, step, n))), (mine ? "Gravar de novo o nome " : "Gravar 3 vezes o nome ") + n);
        View out = names(core).size() < 2 ? null : named(Ui.tertiary(a, "Tirar", v -> Ui.confirm(a, "Tirar “" + n + "”?", "Deixo de responder a este nome" + (mine ? " e apago a gravação dele." : "."), "Tirar", () -> {
            List<String> left = names(core);
            left.remove(n);
            core.prefs.edit().putString("voice_wake", String.join(", ", left)).apply();
            a.refresh();
        })), "Tirar o nome " + n);
        Ui.add(col, Ui.card(a, Ui.label(a, n), Ui.muted(a, how.isEmpty() ? NEEDS : how), record == null && out == null ? null : Ui.actions(a, record, out)));
    }

    private static View named(View v, String spoken) { v.setContentDescription(spoken); return v; }

    private static void record(MainActivity a, Core core, TextView step, String n) {
        android.view.accessibility.AccessibilityManager am = a.getSystemService(android.view.accessibility.AccessibilityManager.class);
        int prepare = am != null && am.isTouchExplorationEnabled() ? 5_000 : 1_500;     // the reader finishes before the microphone opens
        step.setVisibility(View.VISIBLE);
        core.ioThread.execute(() -> {
            try {
                core.voice().recordName(n, prepare, new VoiceStack.NameStep() {
                    @Override public void onStep(String i, boolean now) { a.runOnUiThread(() -> {
                        step.setAccessibilityLiveRegion(now ? View.ACCESSIBILITY_LIVE_REGION_NONE : View.ACCESSIBILITY_LIVE_REGION_POLITE);     // read aloud, it would enter the recording
                        step.setText(i);
                        if (now) step.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        else step.requestRectangleOnScreen(new android.graphics.Rect(0, 0, step.getWidth(), step.getHeight()));
                    }); }
                    @Override public boolean goesOn() { return a.shows(SCREEN); }
                    @Override public void onDone(String problem) { a.runOnUiThread(() -> {
                        if (!a.shows(SCREEN)) return;
                        a.refresh();
                        Ui.info(a, problem == null ? "Nome gravado" : "Gravar de novo", problem == null ? "Agora diga “" + n + "” para me chamar." : problem);
                    }); }
                });
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
    }
}
