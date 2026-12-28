package tech.elonext.ai.app;

import android.view.View;
import android.widget.LinearLayout;
import tech.elonext.ai.design.Navigation;

/** Módulos, Ajustes and the hubs below them: plain rows, all of them from {@link Navigation#SECTIONS}. */
final class HubScreen {
    private HubScreen() {}

    static int icon(String screen) {
        switch (screen) {
            case Navigation.AGENDA: return R.drawable.ic_calendar;
            case Navigation.TASKS: case "Biblioteca": case "Execuções": return R.drawable.ic_note;
            case Navigation.MEMORY: case "Pacotes": return R.drawable.ic_memory;
            case Navigation.APPS: case "Ferramentas": return R.drawable.ic_modules;
            case Navigation.MUSIC: return R.drawable.ic_music;
            case "Modelos": return R.drawable.ic_model;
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
            case Navigation.ABOUT: case "Diagnóstico": return R.drawable.ic_info;
            case "Integrações": return R.drawable.ic_modules;
            case "Aprendizado": case "Habilidades": return R.drawable.ic_check;
            default: return R.drawable.ic_settings;
        }
    }

    static View build(MainActivity a, Core core, String hub) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        if (Navigation.MODULES.equals(hub)) Ui.intro(col, "Tudo em um lugar.", "Acesse as ferramentas do ELONEXT.");
        if (Navigation.SETTINGS.equals(hub)) Ui.intro(col, "Configurações", "Personalize o seu assistente.");
        for (Navigation.Section s : Navigation.of(hub)) {
            if (!s.name.isEmpty()) col.addView(Ui.section(a, s.name));
            if ("Experiência".equals(s.name)) {
                boolean on = core.voice().spokenAnswers();
                col.addView(Ui.switchRow(a, on ? R.drawable.ic_sound_on : R.drawable.ic_sound_off, "Respostas por voz", yes -> yes ? "Ativadas" : "Desativadas", on, a::sound));
            }
            for (Navigation.Item i : s.items) {
                String detail = i.detail;
                if ("Aparência".equals(i.screen)) {
                    String t = core.prefs.getString("theme", "escuro");
                    detail = "claro".equals(t) ? "Tema claro" : "auto".equals(t) ? "Tema automático" : "Tema escuro";
                }
                col.addView(Ui.listRow(a, icon(i.screen), i.title, detail, v -> a.show(i.screen)));
            }
        }
        return root[0];
    }

    static View about(MainActivity a) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        android.widget.ImageView name = new android.widget.ImageView(a);
        name.setImageResource(Ui.theme.dark ? R.drawable.wordmark : R.drawable.wordmark_light);
        name.setContentDescription("ELONEXT"); name.setAdjustViewBounds(true); name.setPadding(0, Ui.dp(a, 24), 0, Ui.dp(a, 8));
        col.addView(name, new LinearLayout.LayoutParams(Ui.dp(a, 176), LinearLayout.LayoutParams.WRAP_CONTENT));
        col.addView(Ui.muted(a, "Assistente pessoal que funciona neste aparelho."));
        col.addView(Ui.section(a, "Versão"));
        col.addView(Ui.listRow(a, 0, "Aplicativo", null, Ui.technical(a, BuildConfig.VERSION_NAME), null));
        col.addView(Ui.listRow(a, 0, "Código da versão", null, Ui.technical(a, String.valueOf(BuildConfig.VERSION_CODE)), null));
        col.addView(Ui.listRow(a, 0, "Pacote", null, Ui.technical(a, a.getPackageName()), null));
        col.addView(Ui.listRow(a, 0, "Android", null, Ui.technical(a, android.os.Build.VERSION.RELEASE), null));
        if (BuildConfig.DEBUG) Ui.add(col, Ui.muted(a, "Versão de homologação, para teste do proprietário. Não é a versão final."));
        col.addView(Ui.section(a, "Mais informações"));
        col.addView(Ui.listRow(a, R.drawable.ic_info, "Diagnóstico", "Medidas e saúde do aplicativo", v -> a.show("Diagnóstico")));
        col.addView(Ui.listRow(a, R.drawable.ic_person, "Estados do personagem", "O que cada sinal quer dizer", v -> states(a)));
        return root[0];
    }

    /** What each mark means, with the character still. */
    private static void states(MainActivity a) {
        LinearLayout col = Ui.column(a);
        for (tech.elonext.ai.design.RobotState s : tech.elonext.ai.design.RobotState.values()) {
            RobotView r = new RobotView(a, () -> true);
            r.show(s, 1);
            View mark = r.mark();
            mark.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(a, 24)));
            col.addView(Ui.listRow(a, 0, s.label, s.detail, mark, null));
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), 0);
        sv.addView(col);
        Ui.dialog(a).setTitle("Estados do personagem").setView(sv).setPositiveButton("Fechar", null).show();
    }
}
