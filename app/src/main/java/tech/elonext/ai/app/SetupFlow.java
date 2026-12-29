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
import tech.elonext.ai.voice.VoiceProfile;
import java.util.List;

/**
 * Short first-run setup, shown once: microphone, names and wake word, voice, way of answering, what to turn on and the
 * optional extras. Every step really changes the app, can be skipped and has its place in Ajustes afterwards.
 */
final class SetupFlow {
    private static final int STEPS = 6;
    private final MainActivity a;
    private final Core core;
    private LinearLayout box;
    private final ScrollView scroll;
    private int step;

    SetupFlow(MainActivity a) {
        this.a = a;
        core = Core.get(a);
        step = Math.min(STEPS - 1, core.prefs.getInt("setup_step", 0));
        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        box = Ui.stack(a);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Ui.dp(a, 28), Ui.dp(a, 16), Ui.dp(a, 28), Ui.dp(a, 32));
        scroll.addView(box);
        draw();
    }

    View view() { return scroll; }

    /** What was typed in this step is never lost, whichever way the person leaves it. */
    private Runnable keep;

    private void keep() { if (keep != null) keep.run(); }

    /** To a screen of the app and back: the setup reopens in this same step. */
    private void leave(String screen) { keep(); a.show(screen); }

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

    private static String text(EditText e) { return tech.elonext.ai.util.Text.clip(e.getText().toString().trim(), 40); }

    /** The hint disappears when the field is filled; the name above it stays. */
    private void named(String name, EditText field) {
        TextView t = Ui.muted(a, name);
        if (field.getId() == View.NO_ID) field.setId(View.generateViewId());
        t.setLabelFor(field.getId());
        Ui.add(box, t); Ui.add(box, field);
    }

    private void pick(String title, String[] items, int now, java.util.function.IntConsumer change) {
        Ui.add(box, Ui.muted(a, title));
        android.widget.FrameLayout slot = new android.widget.FrameLayout(a);
        choices(slot, items, items[Math.max(0, Math.min(items.length - 1, now))], change);
        Ui.add(box, slot);
    }

    /** Each detail, only for who chose "do meu jeito": the ready manners already set them. */
    private void fine(android.widget.FrameLayout slot, tech.elonext.ai.context.Personality now) {
        slot.removeAllViews();
        if (now.profile != tech.elonext.ai.context.Personality.Profile.CUSTOM) return;
        LinearLayout all = box, mine = Ui.column(a);
        box = mine;
        pick("Tom", new String[] {"Descontraído", "Natural", "Formal"}, now.formality, i -> now.formality = i);
        pick("Tamanho das respostas", new String[] {"Curto", "Médio", "Detalhado"}, now.length, i -> now.length = i);
        pick("Humor", new String[] {"Nenhum", "Discreto", "Leve"}, now.humor, i -> now.humor = i);
        box = all;
        slot.addView(mine);
    }

    private void choices(android.widget.FrameLayout slot, String[] items, String chosen, java.util.function.IntConsumer change) {
        slot.removeAllViews();
        slot.addView(Ui.segmented(a, items, chosen, n -> { change.accept(java.util.Arrays.asList(items).indexOf(n)); choices(slot, items, n, change); }));
    }

    /** What came in the app is being put in place: the real count, and the step is drawn again when it ends. */
    private void progress(TextView t) {
        if (a.isDestroyed() || step != 0) return;
        if (!core.factory.busy()) { if (t.getParent() != null) draw(); return; }
        t.setText("Preparando: " + core.factory.percent() + "%");
        t.postDelayed(() -> { if (t.isAttachedToWindow()) progress(t); }, 700);
    }

    private void draw() {
        box.removeAllViews();
        scroll.scrollTo(0, 0);
        TextView n = Ui.muted(a, "Passo " + (step + 1) + " de " + STEPS);
        n.setPadding(0, 0, 0, Ui.dp(a, 12));
        box.addView(n);
        Runnable save = null;
        String next = "Continuar";
        tech.elonext.ai.context.Personality now = tech.elonext.ai.context.Personality.fromMap(core.ai.personality().toMap());
        switch (step) {
            case 0: {
                List<ModelSpec> missing = a.voiceParts();
                if (core.factory.busy()) {
                    question("Ouvir e falar", "As vozes e o reconhecimento já vieram no aplicativo. Estou colocando tudo no lugar, sem internet, e você pode seguir a configuração.");
                    TextView done = Ui.muted(a, "");
                    Ui.add(box, done);
                    progress(done);
                } else if (missing.isEmpty()) question("Ouvir e falar", "A voz já está instalada. Falta só você liberar o microfone; o som fica no aparelho.");
                else {
                    question("Ouvir e falar", "Para ouvir e falar sem internet, baixo as partes de voz uma vez (" + Ui.size(ModelPacks.bytes(missing)) + ").");
                    Ui.add(box, Ui.button(a, "Baixar a voz", true, v -> { a.installAll(missing, "Voz"); a.toast("Baixando. Pode continuar a configuração."); }));
                }
                if (!a.hasMic()) Ui.add(box, Ui.button(a, "Liberar o microfone", missing.isEmpty(), v -> a.withMic(this::draw)));
                break;
            }
            case 1: {
                question("Vamos nos apresentar", "Tudo aqui fica neste celular e pode mudar depois em Ajustes.");
                EditText owner = Ui.input(a, "Como devo te chamar? (opcional)", false), mine = Ui.input(a, "Que nome você me dá?", false), wake = Ui.input(a, "Palavras de ativação, separadas por vírgula", false), ways = Ui.input(a, "senhor, senhora, meu rei, princesa…", false);
                owner.setText(now.ownerTreatment); mine.setText(now.assistantName); wake.setText(core.voice().wakeNames());
                ways.setText(String.join(", ", now.treatments));
                named("Seu nome", owner); named("Como gosta de ser tratado ou tratada (opcional)", ways);
                Ui.add(box, Ui.muted(a, "Escreva o que quiser, separado por vírgula. Em branco, uso só o seu nome."));
                named("Nome do assistente", mine); named("Palavras de ativação", wake);
                Ui.add(box, Ui.muted(a, "As palavras de ativação são o que você diz para eu começar a ouvir. O nome que você me der já entra nelas. " + VoiceStack.NAMES_HINT));
                save = () -> {
                    now.ownerTreatment = text(owner);
                    now.treatments = tech.elonext.ai.context.Personality.list(ways.getText().toString(), 8, 40);
                    now.assistantName = text(mine).isEmpty() ? "ELONEXT" : text(mine);
                    String before = core.ai.personality().assistantName;
                    core.ai.setPersonality(now);
                    if (!text(wake).isEmpty()) core.prefs.edit().putString("voice_wake", wake.getText().toString().trim()).apply();
                    if (!now.assistantName.equals(before)) core.answersTo(now.assistantName);
                };
                break;
            }
            case 2: {
                question("Escolha a minha voz", "TITAN é grave e firme. NOVA é clara e acolhedora. As duas falam sem internet.");
                VoiceProfile[] chosen = {core.voice().profile()};
                float[] speed = {core.prefs.getFloat("voice_speed", 1f)};
                TextView about = Ui.muted(a, chosen[0].detail);
                String[] names = new String[VoiceProfile.values().length];
                for (int i = 0; i < names.length; i++) names[i] = VoiceProfile.values()[i].name();
                pick("Voz", names, chosen[0].ordinal(), i -> { chosen[0] = VoiceProfile.values()[i]; about.setText(chosen[0].detail); });
                Ui.add(box, about);
                pick("Velocidade", new String[] {"Lenta", "Normal", "Rápida"}, speed[0] < 0.95f ? 0 : speed[0] > 1.05f ? 2 : 1, i -> speed[0] = MainActivity.SPEEDS[i]);
                Ui.add(box, Ui.button(a, "Ouvir esta voz", false, v -> a.hear(chosen[0], speed[0])));
                Switch speak = Ui.target(new Switch(a));
                speak.setText("Responder em voz alta quando eu usar a voz"); speak.setTextColor(Ui.TEXT); speak.setTextSize(16);
                speak.setChecked(core.voice().spokenAnswers());
                Ui.add(box, speak);
                Ui.add(box, Ui.muted(a, "Desligado, respondo só por texto. Por enquanto a voz e os comandos funcionam em português do Brasil."));
                save = () -> { core.voice().setProfile(chosen[0]); core.prefs.edit().putFloat("voice_speed", speed[0]).putBoolean("voice_speak", speak.isChecked()).apply(); };
                break;
            }
            case 3: {
                question("Meu jeito de responder", "Você também muda isso falando, como em \u201cresponda mais curto\u201d.");
                tech.elonext.ai.context.Personality.Profile[] all = tech.elonext.ai.context.Personality.Profile.values();
                String[] labels = new String[all.length];
                for (int i = 0; i < all.length; i++) labels[i] = all[i].label;
                TextView manner = Ui.muted(a, now.profile.about);
                android.widget.FrameLayout fine = new android.widget.FrameLayout(a);
                pick("Personalidade", labels, now.profile.ordinal(), i -> { now.apply(all[i]); manner.setText(all[i].about); fine(fine, now); });
                Ui.add(box, manner);
                fine(fine, now);
                Ui.add(box, fine);
                Switch learn = Ui.target(new Switch(a));
                learn.setText("Aprender com o que você me ensina"); learn.setTextColor(Ui.TEXT); learn.setTextSize(16);
                learn.setChecked(!core.prefs.getBoolean("learning_paused", false));
                Ui.add(box, learn);
                Ui.add(box, Ui.muted(a, "O que aprendo fica só neste celular. Você vê, corrige e apaga em Memória."));
                save = () -> {
                    core.ai.setPersonality(now);
                    core.ai.learning.setPaused(!learn.isChecked());
                    core.prefs.edit().putBoolean("learning_paused", !learn.isChecked()).apply();
                };
                break;
            }
            case 4: {
                question("O que posso fazer por você", "Ligue só o que quiser usar. Cada permissão é pedida na hora do uso.");
                LinearLayout looks = Ui.card(a);
                boolean ghost = core.prefs.getBoolean(GhostScreen.PREF, true);
                looks.addView(Ui.switchRow(a, R.drawable.robot_line, "GHOST ONE", on -> on ? "Cápsula com o que estou fazendo" : "Cápsula escondida", ghost, on -> core.prefs.edit().putBoolean(GhostScreen.PREF, on).apply()));
                HubScreen.calm(a, core, looks);
                Ui.add(box, looks);
                EditText city = Ui.input(a, "Sua cidade (opcional)", false);
                city.setText(core.ai.day.city());
                Switch web = Ui.target(new Switch(a));
                web.setText("Clima e notícias no \"Bom dia\""); web.setTextColor(Ui.TEXT); web.setTextSize(16);
                web.setChecked(core.ai.day.online());
                Ui.add(box, web); named("Cidade para o clima", city);
                Ui.add(box, Ui.muted(a, "Vêm da internet: Agência Brasil, ONU News e MET Norway. Só a posição aproximada da cidade sai do celular."));
                save = () -> { core.ai.day.setOnline(web.isChecked()); core.ai.day.setCity(text(city)); };
                Ui.add(box, Ui.button(a, "Escolher como assistente do celular", true, v -> leave("Assistente do Android")));
                if (!GhostOverlay.allowed(a)) {
                    Ui.add(box, Ui.button(a, "Permitir abrir aplicativos por voz", false, v -> { keep(); PermissionCenter.open(a, GhostOverlay.settings(a), PermissionCenter.app(a)); }));
                    Ui.add(box, Ui.muted(a, "Sem ser o assistente do celular nem ter \"Sobrepor a outros apps\", ouço fora do aplicativo, mas o Android não me deixa abrir nada."));
                }
                Ui.add(box, Ui.button(a, "Ver permissões", false, v -> leave(PermissionCenter.SCREEN)));
                break;
            }
            default: {
                List<ModelSpec> missing = a.recommendedParts();
                if (core.factory.complete()) question("Tudo pronto", "Ouvir, falar, comandos, memória e leitura já vieram no aplicativo. Nada precisa ser baixado." + (core.factory.busy() ? " Ainda estou colocando as últimas partes no lugar, sem internet." : ""));
                else if (missing.isEmpty()) question("Tudo pronto", "O que este celular precisa já está instalado.");
                else {
                    question("Tudo pronto para começar", (a.voiceParts().isEmpty() && !core.factory.busy() ? "Comandos, agenda, memória e voz já funcionam." : "Comandos, agenda e memória já funcionam.") + " Para conversar livremente sem internet existe um conjunto maior, opcional (" + Ui.size(ModelPacks.bytes(missing)) + ").");
                    Ui.add(box, Ui.button(a, "Baixar a conversa livre", false, v -> a.installAll(missing, "Conversa livre")));
                }
                Ui.add(box, Ui.button(a, "Conectar à internet (opcional)", false, v -> leave("Pesquisa online")));
                Ui.add(box, Ui.muted(a, "A central do ELONEXT responde o que o celular não sabe e pode sincronizar suas notas e lembretes. Tudo aqui funciona sem ela."));
                next = "Concluir";
            }
        }
        keep = save;
        LinearLayout nav = Ui.actions(a, Ui.button(a, next, false, v -> { keep(); go(step + 1); }),
            step == 0 ? null : Ui.tertiary(a, "Voltar", v -> { keep(); go(step - 1); }),
            Ui.tertiary(a, "Pular tudo", v -> { keep(); go(STEPS); }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(a, 24);
        box.addView(nav, lp);
    }
}
