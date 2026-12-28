package tech.elonext.ai.app;

import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import tech.elonext.ai.agent.OpenTasks;
import tech.elonext.ai.agent.Proactive;
import tech.elonext.ai.agent.Routines;
import tech.elonext.ai.agent.Skills;

/**
 * Módulos › Automações › Comandos ensinados: everything the owner taught in one list, with what each one needs, a trial
 * that carries nothing out, earlier versions and the file to take them elsewhere; below, what was left halfway and the
 * rules for speaking first. The same things can be asked by voice.
 */
final class SkillsScreen {
    private SkillsScreen() {}

    static final String SCREEN = "Habilidades";

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 24));
        sv.addView(col);
        // The database may be busy with an answer: read it off the main thread.
        core.ioThread.execute(() -> {
            List<Skills.Skill> all = core.ai.skills.list();
            List<OpenTasks.Task> half = core.ai.openTasks.unfinished();
            Proactive.Rules rules = core.ai.proactive.rules();
            a.runOnUiThread(() -> { if (!a.isDestroyed()) fill(a, core, col, all, half, rules); });
        });
        return sv;
    }

    private static void fill(MainActivity a, Core core, LinearLayout col, List<Skills.Skill> all, List<OpenTasks.Task> half, Proactive.Rules rules) {
        if (all.isEmpty()) Ui.add(col, Ui.empty(a, "Nada ensinado ainda", "Diga, por exemplo: \"quando eu falar modo jogo, abre o Free Fire e ajusta o volume\". Eu mostro os passos antes de guardar.", null));
        for (Skills.Skill s : all) {
            Switch on = Ui.target(new Switch(a));
            on.setText(s.name);
            on.setTextColor(Ui.TEXT);
            on.setChecked(s.active);
            on.setOnCheckedChangeListener((v, yes) -> change(a, core, () -> { core.ai.skills.setActive(s, yes); return null; }, false));
            LinearLayout card = Ui.card(a, on, Ui.muted(a, s.trigger), Ui.body(a, Skills.words(s.steps)));
            card.addView(Ui.actions(a, Ui.button(a, "Mais", false, v -> more(a, core, s))));
            Ui.add(col, card);
        }
        Ui.add(col, Ui.actions(a, Ui.button(a, "Importar", false, v ->
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), MainActivity.REQ_SKILLS_IN))));

        if (!half.isEmpty()) {
            Ui.add(col, Ui.title(a, "Pela metade"));
            for (OpenTasks.Task t : half) Ui.add(col, Ui.card(a, Ui.body(a, t.describe()), Ui.actions(a, Ui.button(a, "Descartar", false, v ->
                Ui.confirm(a, "Descartar", "O que já foi feito fica como está; o resto não será feito.", "Descartar", () -> change(a, core, () -> { core.ai.openTasks.state(t.id, OpenTasks.CANCELLED); return null; }, true))))));
            Ui.add(col, Ui.muted(a, "Para continuar, diga \"continua o que ficou pela metade\"."));
        }

        Ui.add(col, Ui.title(a, "Avisos por minha conta"));
        Switch speak = Ui.target(new Switch(a));
        speak.setText("Me avisar quando algo precisar de mim");
        speak.setTextColor(Ui.TEXT);
        speak.setChecked(rules.on);
        speak.setOnCheckedChangeListener((v, yes) -> change(a, core, () -> { core.ai.proactive.setRules(new Proactive.Rules(yes, rules.perDay, rules.gapMinutes, rules.quietFrom, rules.quietTo)); return null; }, false));
        Ui.add(col, Ui.card(a, speak, Ui.muted(a, "No máximo " + rules.perDay + " por dia, em silêncio das " + rules.quietFrom + "h às " + rules.quietTo + "h. Nada é feito sem o seu sim."),
            Ui.actions(a, Ui.button(a, "Voltar a avisar o que calei", false, v -> change(a, core, () -> { int n = core.ai.proactive.unmuteAll(); return n == 0 ? "Nenhum aviso estava calado." : "Pronto."; }, false)))));
    }

    private static void more(MainActivity a, Core core, Skills.Skill s) {
        core.ioThread.execute(() -> {
            int versions = core.ai.skills.versions(s.id);
            List<String> needs = core.ai.skills.permissions(s);
            List<String> items = new ArrayList<>(java.util.Arrays.asList("Testar sem executar", "Histórico", "Salvar em arquivo", "Apagar"));
            if (versions > 0) items.add(2, "Voltar à versão anterior");
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                Ui.dialog(a).setTitle(s.name + (needs.isEmpty() ? "" : "\nPrecisa de: " + String.join(", ", needs))).setItems(items.toArray(new String[0]), (d, i) -> {
                    switch (items.get(i)) {
                        case "Testar sem executar": show(a, core, "Teste sem executar", () -> String.join("\n", core.ai.skills.dryRun(s, core.executor))); break;
                        case "Histórico": show(a, core, "Histórico", () -> {
                            StringBuilder b = new StringBuilder();
                            DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Ui.PT);
                            for (Routines.Run r : core.ai.skills.history(s, 20)) b.append(df.format(new Date(r.at))).append(": ").append(r.outcome()).append('\n');
                            return b.length() == 0 ? "Ainda não rodou." : b.toString().trim();
                        }); break;
                        case "Voltar à versão anterior": change(a, core, () -> core.ai.skills.rollback(s) == null ? "Não consegui voltar." : "Voltei à versão anterior.", true); break;
                        case "Salvar em arquivo": core.ioThread.execute(() -> {
                            String json = core.ai.skills.exportJson(Collections.singletonList(s));
                            a.runOnUiThread(() -> a.saveText(json, "habilidade-" + s.name.replaceAll("[^A-Za-z0-9]+", "-") + ".json"));
                        }); break;
                        default: Ui.confirm(a, "Apagar", "\"" + s.name + "\" deixa de funcionar. Os comandos dela continuam disponíveis um a um.", "Apagar", () -> change(a, core, () -> { core.ai.skills.forget(s); return "Apagado."; }, true));
                    }
                }).setNegativeButton("Fechar", null).show();
            });
        });
    }

    private interface Work { String run() throws Exception; }

    private static void show(MainActivity a, Core core, String title, Work w) {
        core.ioThread.execute(() -> {
            String t;
            try { t = w.run(); } catch (Exception e) { t = "Não consegui ler agora."; }
            String text = t;
            a.runOnUiThread(() -> { if (!a.isFinishing()) Ui.info(a, title, text); });
        });
    }

    /** A change made by the owner's own tap; routines are scheduled again after it. */
    static void change(MainActivity a, Core core, Work w, boolean redraw) {
        core.aiThread.execute(() -> {
            String said;
            try { said = w.run(); core.ai.audit.record("skill", "app", "alterado pela Central"); RoutineRunner.schedule(core.context, core); ProactiveJob.schedule(core.context); }
            catch (Exception e) { said = "Não consegui mudar: " + e.getMessage(); }
            String t = said;
            a.runOnUiThread(() -> { if (a.isDestroyed()) return; if (t != null) a.toast(t); if (redraw) a.show(SCREEN); });
        });
    }
}
