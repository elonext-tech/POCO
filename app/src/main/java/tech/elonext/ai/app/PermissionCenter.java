package tech.elonext.ai.app;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import tech.elonext.ai.agent.PhoneMaker;

/**
 * Central › Permissões: every access the assistant can use, one by one, with what it is for, how it is now and how to
 * give or take it back. None is needed to start. Only Android's public screens are opened; the owner does the switching.
 */
final class PermissionCenter {
    private PermissionCenter() {}

    static final String SCREEN = "Permissões";

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 24));
        sv.addView(col);
        Ui.add(col, Ui.body(a, "Nada aqui é obrigatório para começar. Libere só o que for usar; cada acesso pode ser retirado quando quiser."));

        runtime(a, core, col, "Microfone", Manifest.permission.RECORD_AUDIO, "Ouvir seus pedidos. O som é processado no aparelho e não é guardado.", "Voz, palavra de ativação e sons do ambiente");
        if (Build.VERSION.SDK_INT >= 33) runtime(a, core, col, "Avisos do ELONEXT", Manifest.permission.POST_NOTIFICATIONS, "Mostrar lembretes e a escuta ligada.", "Lembretes, downloads e pedidos por voz com a tela em outro lugar");
        else card(a, col, "Avisos do ELONEXT", a.getSystemService(android.app.NotificationManager.class).areNotificationsEnabled(), "Mostrar lembretes e a escuta ligada.", "Lembretes e downloads", "Abrir", v -> open(a, app(a)));
        runtime(a, core, col, "Agenda", Manifest.permission.READ_CALENDAR, "Ler seus compromissos quando você pergunta. Não crio nem apago eventos sozinho.", "\"O que eu tenho na agenda hoje\" e o resumo do dia");
        runtime(a, core, col, "Câmera", Manifest.permission.CAMERA, "Olhar algo quando você pede. A imagem não é guardada.", "\"Olha isso\", ler placas e textos");

        boolean notices = NoticeReader.allowed(a);
        card(a, col, "Ler notificações", notices, "Ler a barra de notificações quando você pergunta. Códigos, senhas e bancos ficam escondidos. Só respondo depois do seu \"confirmo\".",
            "\"Quem me mandou mensagem\", responder e \"que música é essa\"", notices ? "Mudar" : "Liberar", v -> special(a, notices, "Acesso às notificações",
                "O Android vai mostrar a lista de aplicativos com acesso às notificações. Com o acesso ligado, o ELONEXT pode ver o texto dos avisos. Ele só olha quando você pergunta, não guarda e não envia nada.", noticeScreen(a)));

        boolean touch = ScreenTouch.allowed(a);
        card(a, col, "Tocar na tela (acessibilidade)", touch, "Clicar, rolar e escrever em outros aplicativos quando você pede. Não mexo em senha, banco, pagamento nem jogo, e confirmo antes de enviar ou apagar.",
            "\"Abre o YouTube e clica em buscar\", rolar, voltar e abrir recentes", touch ? "Mudar" : "Liberar", v -> special(a, touch, "Acessibilidade",
                "Com a acessibilidade ligada, o ELONEXT consegue ler e tocar na tela dos outros aplicativos. Ele só faz isso durante um pedido seu, não guarda o que lê e não envia nada. Escolha ELONEXT em \"Apps instalados\".",
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        boolean usage = usage(a);
        card(a, col, "Uso de aplicativos", usage, "Saber se um jogo está aberto, para gastar menos memória e calor.", "Modo jogo automático", usage ? "Mudar" : "Liberar", v -> open(a, new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), app(a)));
        card(a, col, "Assistente do celular", assistant(a), "Chamar o ELONEXT pelo gesto ou botão do aparelho, mesmo em outro aplicativo.", "Abrir aplicativos por voz com a tela em outro lugar", "Abrir", v -> a.show("Assistente do Android"));
        runtime(a, core, col, "Localização", Manifest.permission.ACCESS_COARSE_LOCATION, "Rotinas por lugar, como \"quando eu chegar em casa\".", "Só rotinas por lugar");

        PhoneMaker m = PhoneRead.maker();
        boolean free = a.getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(a.getPackageName());
        card(a, col, "Funcionar em segundo plano", free, "Alguns celulares encerram o assistente para economizar bateria. Este usa " + m.system + ". " + m.guide(), "Escuta contínua e lembretes na hora", "Abrir a tela do aplicativo", v -> open(a, app(a)));

        Ui.add(col, Ui.title(a, "O que eu não peço"));
        Ui.add(col, Ui.card(a, Ui.body(a, "Contatos: você escolhe a pessoa na lista do Android.\nChamadas: eu abro o discador; quem liga é você.\nArquivos: você escolhe cada arquivo.\nSobreposição de tela: não uso.")));
        if (Build.VERSION.SDK_INT >= 33) Ui.add(col, Ui.card(a, Ui.label(a, "O Android bloqueou a chave?"), Ui.body(a, "Em aplicativo instalado por arquivo, o Android protege notificações e acessibilidade. Se você confia nesta instalação: tela do aplicativo › menu ⋮ › \"Permitir configurações restritas\". Depois volte aqui."),
            Ui.actions(a, Ui.button(a, "Abrir a tela do aplicativo", false, v -> open(a, app(a))))));
        return sv;
    }

    private static void runtime(MainActivity a, Core core, LinearLayout col, String name, String permission, String why, String uses) {
        boolean on = a.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        // After "não perguntar de novo" Android shows nothing: the app's own page is the way that always works.
        card(a, col, name, on, why, uses, on ? "Retirar" : "Liberar", v -> {
            boolean asked = core.prefs.getBoolean("asked_" + permission, false);
            if (on || asked && !a.shouldShowRequestPermissionRationale(permission)) { open(a, app(a)); return; }
            core.prefs.edit().putBoolean("asked_" + permission, true).apply();
            a.startActivity(AskPermission.of(a, permission));
        });
    }

    private static void card(MainActivity a, LinearLayout col, String name, boolean on, String why, String uses, String button, View.OnClickListener go) {
        View b = Ui.button(a, button, false, go);
        b.setContentDescription(button + ": " + name);
        Ui.add(col, Ui.card(a, Ui.label(a, name + (on ? " · liberado" : " · desligado")), Ui.body(a, why), Ui.muted(a, "Usado em: " + uses), Ui.actions(a, b)));
    }

    /** Says what the access allows before Android's own screen; taking it back needs no warning. */
    private static void special(MainActivity a, boolean on, String title, String what, Intent screen) {
        if (on) open(a, screen, app(a)); else Ui.confirm(a, title, what, "Abrir o Android", () -> open(a, screen, app(a)));
    }

    private static Intent noticeScreen(MainActivity a) {
        return Build.VERSION.SDK_INT >= 30 ? new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NoticeReader.name(a).flattenToString())
            : new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
    }

    static Intent app(android.content.Context c) { return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.getPackageName(), null)); }

    /** The first of these screens that this phone has. */
    private static void open(MainActivity a, Intent... screens) {
        for (Intent i : screens) try { a.startActivity(i); return; } catch (ActivityNotFoundException | SecurityException ignored) { /* the next one */ }
        a.toast("Este celular não abriu essa tela. Procure por ELONEXT nas configurações.");
    }

    private static boolean assistant(MainActivity a) {
        if (Build.VERSION.SDK_INT < 29) return false;
        RoleManager r = a.getSystemService(RoleManager.class);
        return r != null && r.isRoleHeld(RoleManager.ROLE_ASSISTANT);
    }

    @SuppressWarnings("deprecation")
    private static boolean usage(MainActivity a) {
        android.app.AppOpsManager o = a.getSystemService(android.app.AppOpsManager.class);
        return o.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), a.getPackageName()) == android.app.AppOpsManager.MODE_ALLOWED;
    }
}
