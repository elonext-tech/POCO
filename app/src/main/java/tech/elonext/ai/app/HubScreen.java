package tech.elonext.ai.app;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import tech.elonext.ai.agent.Proactive;
import tech.elonext.ai.design.Navigation;

/**
 * Capacidades, Ajustes and the hubs below them. The rows come from {@link Navigation#SECTIONS}; the switches read and write
 * the same settings as the detailed screens, and say what is missing instead of pretending to be on.
 */
final class HubScreen {
    private HubScreen() {}

    static int icon(String screen) {
        switch (screen) {
            case Navigation.AGENDA: return R.drawable.ic_calendar;
            case Navigation.TASKS: case "Biblioteca": case "Execuções": return R.drawable.ic_note;
            case Navigation.MEMORY: return R.drawable.ic_memory;
            case Navigation.APPS: case "Ferramentas": return R.drawable.ic_modules;
            case Navigation.GHOST: return R.drawable.robot_line;
            case Navigation.MUSIC: return R.drawable.ic_music;
            case Navigation.STORAGE: return R.drawable.ic_model;
            case Navigation.NEXUS: return R.drawable.ic_wifi;
            case "Cópias": return R.drawable.ic_download;
            case "Permissões": return R.drawable.ic_shield;
            case "Assistente": case "Personalidade": return R.drawable.ic_chat;
            case "Conhecimento": return R.drawable.ic_library;
            case "Pesquisa online": return R.drawable.ic_search;
            case "Imagens": return R.drawable.ic_camera;
            case "Automações": case "Rotinas": return R.drawable.ic_repeat;
            case "Casa inteligente": return R.drawable.ic_home;
            case "Identidade": case "Meu rosto": case "Agentes": return R.drawable.ic_person;
            case "Voz": case "Minha voz": case "Assistente do Android": return R.drawable.ic_mic;
            case "Privacidade e dados": case "Privacidade": case "Proteção": return R.drawable.ic_lock;
            case "Avançado": case "Desempenho": return R.drawable.ic_gauge;
            case Updates.SCREEN: return R.drawable.ic_download;
            case PhoneTest.SCREEN: return R.drawable.ic_check;
            case Navigation.ABOUT: case "Diagnóstico": return R.drawable.ic_info;
            case "Integrações": return R.drawable.ic_modules;
            case "Aprendizado": case "Habilidades": return R.drawable.ic_check;
            default: return R.drawable.ic_settings;
        }
    }

    static View build(MainActivity a, Core core, String hub) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        if (Navigation.MODULES.equals(hub)) { capabilities(a, core, col); return root[0]; }
        if (Navigation.SETTINGS.equals(hub)) {  preferences(a, core, col); }
        for (Navigation.Section s : Navigation.of(hub)) rows(a, core, Ui.group(col, s.name), s.items);
        return root[0];
    }

    private static void rows(MainActivity a, Core core, LinearLayout to, List<Navigation.Item> items) {
        for (Navigation.Item i : items) {
            if (!AppEdition.shows(i.screen)) continue;
            String detail = i.detail;
            if ("Aparência".equals(i.screen)) {
                String t = core.prefs.getString("theme", "escuro");
                detail = "claro".equals(t) ? "Tema claro" : "auto".equals(t) ? "Tema automático" : "Tema escuro";
            }
            if (Navigation.NEXUS.equals(i.screen)) detail = core.nexus.link().text;
            to.addView(Ui.listRow(a, icon(i.screen), i.title, detail, v -> a.show(i.screen)));
        }
    }

    // ------------------------------------------------------------------ Capacidades

    private static void capabilities(MainActivity a, Core core, LinearLayout col) {
        Ui.intro(col, "Capacidades", "Ative só o que você quer usar.");
        ready(a, core, col);
        LinearLayout list = Ui.group(col, null);
        voice(a, list);
        background(a, list);
        ghost(a, list);
        switchable(a, list, R.drawable.ic_memory, "Memória", core.ai.learning.paused() ? "Aprendizado em pausa" : "Aprendo só o que você ensina", !core.ai.learning.paused(),
            on -> { core.ai.learning.setPaused(!on); core.prefs.edit().putBoolean("learning_paused", !on).apply(); a.refresh(); }, Navigation.MEMORY);
        int able = 0;
        for (tech.elonext.ai.agent.DeviceTools.Entry e : core.ai.commandList()) if (e.available() && AppEdition.lists(e.id)) able++;
        list.addView(Ui.listRow(a, R.drawable.ic_modules, "Comandos", able + " prontos para usar agora", v -> a.show("Ferramentas")));
        list.addView(Ui.listRow(a, R.drawable.ic_calendar, "Agenda", PhoneRead.calendar(a) ? "Lê os compromissos do celular" : "Lembretes prontos; falta permitir a agenda", v -> a.show(Navigation.AGENDA)));
        list.addView(Ui.listRow(a, R.drawable.ic_music, "Música", "Controla o tocador do celular", v -> a.show(Navigation.MUSIC)));
        list.addView(Ui.listRow(a, R.drawable.ic_repeat, "NEXUS", core.nexus.link().text, v -> a.show(Navigation.NEXUS)));
        switchable(a, list, R.drawable.ic_search, "Pesquisa online", core.ai.onlineSearch() ? "Se a NEXUS não souber, pergunto antes de pesquisar" : "Desligada", core.ai.onlineSearch(),
            on -> core.ioThread.execute(() -> { core.ai.setOnlineSearch(on); a.refresh(); }), "Pesquisa online");

        col.addView(Ui.section(a, "Suas ferramentas"));
        List<String> above = Arrays.asList(Navigation.MEMORY, Navigation.AGENDA, Navigation.MUSIC);
        List<View> cells = new ArrayList<>();
        cells.add(Ui.quick(a, icon("Rotinas"), "Rotinas", "Sequências que você ensinou", v -> a.show("Rotinas")));
        cells.add(Ui.quick(a, icon(SkillsScreen.SCREEN), "Comandos ensinados", "Testar, mudar e levar", v -> a.show(SkillsScreen.SCREEN)));
        for (Navigation.Section s : Navigation.of(Navigation.MODULES)) for (Navigation.Item i : s.items)
            if (!above.contains(i.screen)) cells.add(Ui.quick(a, icon(i.screen), i.title, i.detail, v -> a.show(i.screen)));
        Ui.grid(col, cells.toArray(new View[0]));
    }

    /** What came with the app and what still has to be fetched, from what is really on the phone. */
    private static void ready(MainActivity a, Core core, LinearLayout col) {
        List<tech.elonext.ai.models.ModelSpec> missing = a.voiceParts();
        LinearLayout box = Ui.card(a);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            Ui.theme.dark ? new int[] {0xFF1D322B, 0xFF151C19} : new int[] {Ui.SURFACE, Ui.SURFACE_2});
        g.setCornerRadius(Ui.dp(a, 20)); g.setStroke(Ui.dp(a, 1), Ui.theme.dark ? 0xFF3A5548 : Ui.LINE);
        box.setBackground(g);
        LinearLayout line = Ui.row(a), words = Ui.stack(a);
        line.addView(Ui.tile(a, missing.isEmpty() ? R.drawable.ic_check : R.drawable.ic_download));
        boolean busy = core.factory.busy(), moved = core.prefs.getBoolean(Core.PACKS_MOVED, false);
        words.addView(Ui.label(a, busy ? "Preparando o que veio no aplicativo" : missing.isEmpty() ? "Pronto para ativar" : moved ? "A voz virou um pacote opcional" : "Pronto para usar"));
        words.addView(Ui.muted(a, busy ? "Só na primeira vez, sem internet: " + core.factory.percent() + "% pronto." : missing.isEmpty() ? "As capacidades deste celular já estão instaladas. Você escolhe o que ligar."
            : (moved ? "O aplicativo ficou bem menor. Suas memórias, conversas e ajustes continuam aqui. " : "") + "Ouço e respondo com o que o seu celular oferece. Para entender os pedidos sem internet e ter as vozes próprias, instale os pacotes (" + Ui.size(MainActivity.downloads(missing)) + ")."));
        line.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(line);
        if (!missing.isEmpty()) box.addView(Ui.actions(a, Ui.primary(a, "Ver os pacotes", v -> a.show(Navigation.STORAGE)), moved ? Ui.tertiary(a, "Agora não", v -> { core.prefs.edit().remove(Core.PACKS_MOVED).apply(); a.refresh(); }) : null));
        Ui.add(col, box);
        if (!busy) a.freeSpace(col);
    }

    static void voice(MainActivity a, LinearLayout to) {
        VoiceStack v = Core.get(a).voice();
        boolean on = v.spokenAnswers();
        String how = !v.canHear() && !v.phoneCanHelp() ? "Falta o pacote Voz sem internet" : !a.hasMic() ? "Falta permitir o microfone" : on ? "Ouço e respondo falando" : "Ouço e respondo em texto";
        switchable(a, to, R.drawable.ic_mic, "Respostas por voz", how, on, yes -> { a.sound(yes); a.refresh(); }, "Voz");
    }

    static void background(MainActivity a, LinearLayout to) {
        VoiceStack v = Core.get(a).voice();
        boolean on = v.handsFree() && !v.pausedByOwner();
        switchable(a, to, R.drawable.ic_bell, "Segundo plano", on ? "Esperando você chamar" : v.pausedByOwner() ? "Em pausa" : "Só ouço quando você toca", on, yes -> {
            if (yes) a.activate();
            else a.startService(new Intent(a, VoiceService.class).setAction(VoiceService.STOP));
            a.later(a::refresh, 700);   // what the service really did, not what was asked
        }, "Voz");
    }

    static void ghost(MainActivity a, LinearLayout to) {
        Core core = Core.get(a);
        boolean on = core.prefs.getBoolean(GhostScreen.PREF, true);
        switchable(a, to, R.drawable.robot_line, "GHOST ONE", on ? "Cápsula com o que estou fazendo" : "Cápsula escondida", on,
            yes -> { core.prefs.edit().putBoolean(GhostScreen.PREF, yes).apply(); a.refresh(); }, Navigation.GHOST);
    }

    /** The row opens the detailed screen; the switch at its end is a target of its own. */
    private static void switchable(MainActivity a, LinearLayout to, int icon, String title, String detail, boolean on, Consumer<Boolean> change, String opens) {
        Switch sw = Ui.target(new Switch(a));
        sw.setChecked(on);
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener((b, yes) -> change.accept(yes));
        to.addView(Ui.listRow(a, icon, title, detail, sw, v -> a.show(opens)));
    }

    // ------------------------------------------------------------------ Ajustes

    private static void preferences(MainActivity a, Core core, LinearLayout col) {
        LinearLayout box = Ui.group(col, "Preferências");
        box.addView(Ui.switchRow(a, R.drawable.ic_sound_off, "Modo silencioso", on -> on ? "Respondo só em texto" : "Falo quando você usa a voz", !core.voice().spokenAnswers(), on -> a.sound(!on)));
        game(a, core, box);
        calm(a, core, box);
        core.ioThread.execute(() -> {   // the rules live in the database
            Proactive.Rules r = core.ai.proactive.rules();
            a.runOnUiThread(() -> { if (!a.isDestroyed()) box.addView(Ui.switchRow(a, R.drawable.ic_bell, "Avisos por minha conta",
                on -> on ? "Até " + r.perDay + " por dia, em silêncio das " + r.quietFrom + "h às " + r.quietTo + "h" : "Só falo quando você chama", r.on,
                on -> SkillsScreen.change(a, core, () -> { core.ai.proactive.setRules(new Proactive.Rules(on, r.perDay, r.gapMinutes, r.quietFrom, r.quietTo)); return null; }, false))); });
        });
    }

    static void game(MainActivity a, Core core, LinearLayout box) {
        GameWatcher games = core.device.games;
        box.addView(Ui.switchRow(a, R.drawable.ic_gauge, "Modo jogo", on -> !on ? "Não muda nada quando você joga" : games.allowed() ? "Recolho e poupo o celular quando um jogo abre"
            : "Falta liberar o Acesso ao uso em Desempenho", games.enabled(), on -> core.prefs.edit().putBoolean("game_detect", on).apply()));
    }

    static void calm(MainActivity a, Core core, LinearLayout box) {
        box.addView(Ui.switchRow(a, R.drawable.ic_repeat, "Movimento reduzido", on -> on ? "Sem animações no ELONEXT" : "Animações ligadas", core.prefs.getBoolean(MainActivity.CALM, false),
            on -> { core.prefs.edit().putBoolean(MainActivity.CALM, on).apply(); a.motionChanged(); }));
    }

    static View about(MainActivity a) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        android.widget.ImageView name = new android.widget.ImageView(a);
        name.setImageResource(Ui.theme.dark ? R.drawable.wordmark : R.drawable.wordmark_light);
        name.setContentDescription("ELONEXT"); name.setAdjustViewBounds(true); name.setPadding(0, Ui.dp(a, 24), 0, Ui.dp(a, 8));
        col.addView(name, new LinearLayout.LayoutParams(Ui.dp(a, 176), LinearLayout.LayoutParams.WRAP_CONTENT));
        col.addView(Ui.muted(a, "Assistente pessoal que funciona neste aparelho."));
        LinearLayout version = Ui.group(col, "Versão");
        version.addView(Ui.listRow(a, 0, "Aplicativo", null, Ui.technical(a, BuildConfig.VERSION_NAME), null));
        if (AppEdition.test()) {
            version.addView(Ui.listRow(a, 0, "Código da versão", null, Ui.technical(a, String.valueOf(BuildConfig.VERSION_CODE)), null));
            version.addView(Ui.listRow(a, 0, "Pacote", a.getPackageName(), null, null));
        }
        version.addView(Ui.listRow(a, 0, "Android", null, Ui.technical(a, android.os.Build.VERSION.RELEASE), null));
        if (AppEdition.test()) Ui.add(col, Ui.muted(a, "Edição de teste, instalada ao lado da oficial. Não é a versão final."));
        version.addView(Ui.listRow(a, R.drawable.ic_download, "Atualizações", "Versões novas do ELONEXT", v -> a.show(Updates.SCREEN)));
        LinearLayout more = Ui.group(col, "Mais informações");
        more.addView(Ui.listRow(a, R.drawable.ic_chat, "Ajuda", "O que fazer quando algo não funciona", v -> help(a)));
        more.addView(Ui.listRow(a, R.drawable.ic_check, PhoneTest.SCREEN, "Três minutos, falando comigo", v -> a.show(PhoneTest.SCREEN)));
        more.addView(Ui.listRow(a, R.drawable.ic_info, "Diagnóstico", "Como estou e o que fazer", v -> a.show("Diagnóstico")));
        more.addView(Ui.listRow(a, R.drawable.robot_line, "Estados do GHOST ONE", "O que cada sinal quer dizer", v -> a.show(Navigation.GHOST)));
        more.addView(Ui.listRow(a, R.drawable.ic_info, "Licenças", "Vozes, modelos e letras de terceiros", v -> licences(a)));
        return root[0];
    }

    /** The usual problems, each with the screen that solves it. */
    private static void help(MainActivity a) {
        String[][] all = {
            {"Não respondo quando você chama", "Confira se o microfone está liberado e se o assistente está ativado. Nomes longos funcionam melhor.", "Voz"},
            {"Não falo as respostas", "Ligue as respostas por voz e ouça a amostra da voz escolhida.", "Voz"},
            {"Paro de ouvir com a tela apagada", "Alguns celulares fecham aplicativos em segundo plano. Veja o que falta liberar.", "Permissões"},
            {"O aplicativo fechou sozinho", "Depois de falhas seguidas eu abro em modo seguro. O motivo fica registrado no aparelho.", "Diagnóstico"},
            {"Quero levar tudo para outro celular", "Faça uma cópia protegida por senha e restaure no celular novo.", "Cópias"},
            {"Quero apagar meus dados", "Apague memórias, histórico ou tudo o que guardei.", "Privacidade"},
            {"O que posso pedir", "Veja os comandos disponíveis neste celular.", "Ferramentas"}};
        LinearLayout body = Ui.stack(a);
        android.app.Dialog[] d = new android.app.Dialog[1];
        for (String[] h : all) body.addView(Ui.listRow(a, 0, h[0], h[1], v -> { d[0].dismiss(); a.show(h[2]); }));
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(body);
        d[0] = Ui.sheet(a, "Ajuda", scroll);
    }

    /** Who made each model, under which licence, and the texts that must travel with the app. */
    private static void licences(MainActivity a) {
        StringBuilder b = new StringBuilder();
        for (tech.elonext.ai.models.ModelSpec s : Core.get(a).fullCatalog) b.append(s.name).append('\n').append(s.license).append('\n').append(s.source.replaceAll("@.*", "")).append("\n\n");
        LinearLayout body = Ui.stack(a);
        try {
            for (String f : a.getAssets().list("licenses")) body.addView(Ui.listRow(a, 0, f.replace(".txt", "").replace('-', ' '), "Texto completo", v -> {
                try (java.util.Scanner in = new java.util.Scanner(a.getAssets().open("licenses/" + f), "UTF-8").useDelimiter("\\A")) { Ui.info(a, f.replace(".txt", ""), in.hasNext() ? in.next() : ""); }
                catch (java.io.IOException e) { a.toast("Não consegui abrir este texto."); }
            }));
        } catch (java.io.IOException e) { /* the list below still says each licence */ }
        body.addView(Ui.body(a, b.toString().trim()));
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(body);
        Ui.sheet(a, "Licenças", scroll);
    }
}
