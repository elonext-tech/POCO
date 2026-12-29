package tech.elonext.ai.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import tech.elonext.ai.models.ModelPacks;
import tech.elonext.ai.models.ModelSpec;
import java.util.List;

/**
 * Short first-run setup, shown once: voice, wake word, assistant of the phone, spoken answers, parts to download and an
 * optional identity. One question per step, every step can be skipped, and each permission is asked where it is needed.
 */
final class SetupFlow {
    private static final int STEPS = 5;
    private final MainActivity a;
    private final Core core;
    private final LinearLayout box;
    private final ScrollView scroll;
    private int step;

    SetupFlow(MainActivity a) {
        this.a = a;
        core = Core.get(a);
        step = Math.min(STEPS - 1, core.prefs.getInt("setup_step", 0));
        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        box = Ui.column(a);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Ui.dp(a, 28), Ui.dp(a, 16), Ui.dp(a, 28), Ui.dp(a, 32));
        scroll.addView(box);
        draw();
    }

    View view() { return scroll; }

    private void go(int to) {
        step = to;
        if (step >= STEPS) { core.prefs.edit().putBoolean("setup_done", true).remove("setup_step").apply(); a.show(tech.elonext.ai.design.Navigation.HOME); return; }
        core.prefs.edit().putInt("setup_step", step).apply();
        draw();
    }

    private void question(String title, String why) {
        TextView t = Ui.display(a, title);
        Ui.heading(t);
        box.addView(t);
        TextView w = Ui.text(a, why, 16, Ui.MUTED, false);
        w.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 24));
        box.addView(w);
    }

    private void draw() {
        box.removeAllViews();
        scroll.scrollTo(0, 0);
        TextView n = Ui.muted(a, "Passo " + (step + 1) + " de " + STEPS);
        n.setPadding(0, 0, 0, Ui.dp(a, 12));
        box.addView(n);
        Runnable save = null;
        String next = "Continuar";
        switch (step) {
            case 0: {
                List<ModelSpec> missing = a.voiceParts();
                if (missing.isEmpty()) question("Sua voz é o controle", "A voz já está instalada. Falta só você liberar o microfone; o som fica no aparelho.");
                else {
                    question("Sua voz é o controle", "Para ouvir e falar sem internet, baixo as partes de voz uma vez (" + Ui.size(ModelPacks.bytes(missing)) + ").");
                    Ui.add(box, Ui.button(a, "Baixar a voz", true, v -> { a.installAll(missing, "Voz"); a.toast("Baixando. Pode continuar a configuração."); }));
                }
                Ui.add(box, Ui.muted(a, "Este celular: " + PhoneRead.about(a, "model", java.util.Collections.emptyMap()).text));
                if (!a.hasMic()) Ui.add(box, Ui.button(a, "Liberar o microfone", missing.isEmpty(), v -> a.withMic(this::draw)));
                break;
            }
            case 1: {
                question("Como você quer me chamar?", "Diga uma destas palavras para eu começar a ouvir. Separe com vírgula.");
                EditText wake = Ui.input(a, "Palavras de ativação", false);
                wake.setText(core.voice().wakeNames());
                Ui.add(box, wake); Ui.add(box, Ui.muted(a, VoiceStack.NAMES_HINT));
                save = () -> { String w = wake.getText().toString().trim(); if (!w.isEmpty()) core.prefs.edit().putString("voice_wake", w).apply(); };
                break;
            }
            case 2: {
                question("Respondo em voz alta?", "Começo só por texto. Se você ligar, eu falo as respostas quando usar a voz.");
                Switch speak = Ui.target(new Switch(a));
                speak.setText("Respostas faladas"); speak.setTextColor(Ui.TEXT); speak.setTextSize(16);
                speak.setChecked(core.prefs.getBoolean("voice_speak", false));
                Ui.add(box, speak);
                save = () -> core.prefs.edit().putBoolean("voice_speak", speak.isChecked()).apply();
                break;
            }
            case 3: {
                question("Assistente do celular", "Escolha o ELONEXT como assistente digital para abrir aplicativos por voz com a tela em outro lugar.");
                Ui.add(box, Ui.button(a, "Escolher assistente", true, v -> a.show("Assistente do Android")));
                Ui.add(box, Ui.button(a, "Ver permissões", false, v -> a.show(PermissionCenter.SCREEN)));
                break;
            }
            default: {
                List<ModelSpec> missing = a.recommendedParts();
                if (missing.isEmpty()) question("Tudo pronto", "Os componentes recomendados para este celular já estão instalados.");
                else {
                    question("Conversa sem internet", "Eu já respondo muita coisa. Para conversar livremente, baixo o conjunto certo para este celular (" + Ui.size(ModelPacks.bytes(missing)) + ").");
                    Ui.add(box, Ui.button(a, "Baixar agora", true, v -> a.installAll(missing, "Componentes essenciais")));
                }
                EditText name = Ui.input(a, "Como devo te chamar? (opcional)", false);
                name.setText(core.ai.personality().ownerTreatment);
                Ui.add(box, name);
                save = () -> {
                    tech.elonext.ai.context.Personality p = tech.elonext.ai.context.Personality.fromMap(core.ai.personality().toMap());
                    p.ownerTreatment = tech.elonext.ai.util.Text.clip(name.getText().toString().trim(), 40);
                    core.ai.setPersonality(p);
                };
                next = "Concluir";
            }
        }
        final Runnable keep = save;
        LinearLayout nav = Ui.actions(a, Ui.button(a, next, false, v -> { if (keep != null) keep.run(); go(step + 1); }),
            step == 0 ? null : Ui.tertiary(a, "Voltar", v -> go(step - 1)),
            Ui.tertiary(a, "Pular tudo", v -> go(STEPS)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(a, 24);
        box.addView(nav, lp);
    }
}
