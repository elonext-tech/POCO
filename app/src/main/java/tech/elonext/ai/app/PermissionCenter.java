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
 * Capacidades › Permissões: every access the assistant can use, one by one, with what it is for, how it is now and how to
 * give or take it back. None is needed to start. Only Android's public screens are opened; the owner does the switching.
 */
final class PermissionCenter {
    private PermissionCenter() {}

    static final String SCREEN = "Permissões";

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.margin(a), 0, Ui.margin(a), Ui.dp(a, 24));
        sv.addView(col);
        Ui.intro(col, null, "Para que serve cada acesso e o que falta liberar.");
        col.addView(Ui.section(a, "Acessos configuráveis"));

        runtime(a, core, col, "Microfone", Manifest.permission.RECORD_AUDIO, "Ouvir seus pedidos. O som é processado no aparelho e não é guardado.", "Voz, palavra de ativação e sons do ambiente");
        if (Build.VERSION.SDK_INT >= 33) runtime(a, core, col, "Avisos do ELONEXT", Manifest.permission.POST_NOTIFICATIONS, "Mostrar lembretes e a escuta ligada.", "Lembretes, downloads e pedidos por voz com a tela em outro lugar");
        else card(a, col, "Avisos do ELONEXT", a.getSystemService(android.app.NotificationManager.class).areNotificationsEnabled(), "Mostrar lembretes e a escuta ligada.", "Lembretes e downloads", "Abrir", v -> open(a, app(a)));
        runtime(a, core, col, "Agenda", Manifest.permission.READ_CALENDAR, "Ler seus compromissos quando você pergunta. Não crio nem apago eventos sozinho.", "\"O que eu tenho na agenda hoje\" e o resumo do dia");
        runtime(a, core, col, "Câmera", Manifest.permission.CAMERA, "Olhar algo quando você pede. A imagem não é guardada.", "\"Olha isso\", ler placas e textos");

        boolean notices = NoticeReader.allowed(a);
        if (NoticeReader.PRESENT) card(a, col, "Ler notificações", state(true, notices, !notices || NoticeReader.connected()), notices, "Ler a barra de notificações quando você pergunta. Códigos, senhas e bancos ficam escondidos. Só respondo depois do seu \"confirmo\".",
            "\"Quem me mandou mensagem\", responder e \"que música é essa\"", notices ? "Mudar" : "Liberar", v -> special(a, notices, "Acesso às notificações",
                "O Android vai mostrar a lista de aplicativos com acesso às notificações. Com o acesso ligado, o ELONEXT pode ver o texto dos avisos. Ele só olha quando você pergunta, não guarda e não envia nada.", NoticeReader.screen(a)));

        boolean touch = ScreenTouch.allowed(a);
        if (ScreenTouch.PRESENT) card(a, col, "Tocar na tela (acessibilidade)", state(true, touch, !touch || ScreenTouch.live() != null), touch, "Clicar, rolar e escrever em outros aplicativos quando você pede. Não mexo em senha, banco, pagamento nem jogo, e confirmo antes de enviar ou apagar.",
            "\"Abre o YouTube e clica em buscar\", rolar, voltar e abrir recentes", touch ? "Mudar" : "Liberar", v -> special(a, touch, "Acessibilidade",
                "Com a acessibilidade ligada, o ELONEXT consegue ler e tocar na tela dos outros aplicativos. Ele só faz isso durante um pedido seu, não guarda o que lê e não envia nada. Escolha ELONEXT em \"Apps instalados\".",
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        boolean usage = usage(a);
        card(a, col, "Uso de aplicativos", usage, "Saber se um jogo está aberto, para gastar menos memória e calor.", "Modo jogo automático", usage ? "Mudar" : "Liberar", v -> open(a, new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), app(a)));
        boolean over = GhostOverlay.allowed(a);
        card(a, col, "Sobrepor a outros apps", over, "Mostrar a cápsula pequena do GHOST ONE enquanto a escuta está ligada. Não leio o que está embaixo.", "O robô animado fora do aplicativo", over ? "Mudar" : "Liberar", v -> open(a, GhostOverlay.settings(a), app(a)));
        card(a, col, "Assistente do celular", state(Build.VERSION.SDK_INT >= 29, assistant(a), true), assistant(a), "Chamar o ELONEXT pelo gesto ou botão do aparelho, mesmo em outro aplicativo.", "Abrir aplicativos por voz com a tela em outro lugar", "Abrir", v -> a.show("Assistente do Android"));
        runtime(a, core, col, "Localização", Manifest.permission.ACCESS_FINE_LOCATION, "Rotinas por lugar, como \"quando eu chegar em casa\". Precisa da localização precisa: a aproximada erra por quilômetros.", "Só rotinas por lugar");

        boolean light = Settings.System.canWrite(a);
        card(a, col, "Ajustar o brilho", light, "Mudar o brilho da tela quando você pede. O Android chama este acesso de \"modificar configurações\"; eu só mexo no brilho.", "\"Coloca o brilho em 40%\"", light ? "Mudar" : "Liberar",
            v -> open(a, new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)), app(a)));
        boolean quiet = a.getSystemService(android.app.NotificationManager.class).isNotificationPolicyAccessGranted();
        card(a, col, "Não perturbe", quiet, "Ligar e desligar o Não perturbe quando você pede. Este acesso não deixa ler notificações.", "\"Ativa o não perturbe\"", quiet ? "Mudar" : "Liberar",
            v -> open(a, new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), app(a)));

        PhoneMaker m = PhoneRead.maker();
        boolean free = a.getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(a.getPackageName());
        card(a, col, "Funcionar em segundo plano", free, "Alguns celulares encerram o assistente para economizar bateria. Este usa " + m.system + ". " + m.guide(), "Escuta contínua e lembretes na hora", "Abrir a tela do aplicativo", v -> open(a, app(a)));

        if (!NoticeReader.PRESENT || !ScreenTouch.PRESENT) {
            col.addView(Ui.section(a, "Não disponíveis nesta versão"));
            Ui.add(col, Ui.muted(a, "O Play Protect bloqueia arquivos que pedem estes dois acessos, então eles não estão neste aplicativo. Não falta nada para você liberar."));
            if (!NoticeReader.PRESENT) col.addView(Ui.listRow(a, R.drawable.ic_bell, "Ler notificações de outros apps", "No lugar: \"manda no WhatsApp para a Ana dizendo já vou\" deixa o texto pronto, e selecionar um texto e tocar em ELONEXT traz a mensagem para cá", Ui.muted(a, RESTRICTED), null));
            if (!ScreenTouch.PRESENT) col.addView(Ui.listRow(a, R.drawable.ic_hand, "Toques em outros apps", "No lugar: abro a busca, o perfil ou a conversa dentro do aplicativo, e volto para a tela inicial", Ui.muted(a, RESTRICTED), null));
        }
        col.addView(Ui.section(a, "O que eu não peço"));
        Ui.add(col, Ui.muted(a, "Contatos: você escolhe a pessoa na lista do Android.\nChamadas: eu abro o discador; quem liga é você.\nArquivos: você escolhe cada arquivo.\nSMS: abro a mensagem pronta; quem envia é você."));
        Ui.add(col, Ui.muted(a, "Nenhuma permissão será concedida sem ação sua. O Play Protect permanece ativo."));
        if (NoticeReader.PRESENT && Build.VERSION.SDK_INT >= 33) Ui.add(col, Ui.card(a, Ui.label(a, "O Android bloqueou a chave?"), Ui.body(a, "Em aplicativo instalado por arquivo, o Android protege notificações e acessibilidade. Se você confia nesta instalação: tela do aplicativo › menu ⋮ › \"Permitir configurações restritas\". Depois volte aqui."),
            Ui.actions(a, Ui.button(a, "Abrir a tela do aplicativo", false, v -> open(a, app(a))))));
        return sv;
    }

    private static void runtime(MainActivity a, Core core, LinearLayout col, String name, String permission, String why, String uses) {
        boolean on = a.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        String state = permission.equals(Manifest.permission.CAMERA) && !a.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) ? UNSUPPORTED : !on && !core.prefs.getBoolean("asked_" + permission, false) ? "Disponível" : permission.equals(Manifest.permission.ACCESS_FINE_LOCATION) && PlaceWatcher.approximate(a) ? "Só aproximada" : state(true, on, true);
        card(a, col, name, state, on, why, uses, on ? "Retirar" : "Liberar", v -> { if (on) open(a, app(a)); else ask(a, core, permission); });
    }

    /** Android's own question; after "não perguntar de novo" it shows nothing, and the app's page is the way that always works. */
    static void ask(MainActivity a, Core core, String permission) {
        if (core.prefs.getBoolean("asked_" + permission, false) && !a.shouldShowRequestPermissionRationale(permission)) { open(a, app(a)); return; }
        core.prefs.edit().putBoolean("asked_" + permission, true).apply();
        a.startActivity(AskPermission.of(a, permission));
    }

    private static int icon(String name) {
        switch (name) {
            case "Microfone": return R.drawable.ic_mic;
            case "Agenda": return R.drawable.ic_calendar;
            case "Câmera": return R.drawable.ic_camera;
            case "Ajustar o brilho": return R.drawable.ic_settings;
            case "Sobrepor a outros apps": return R.drawable.robot_line;
            case "Avisos do ELONEXT": case "Ler notificações": return R.drawable.ic_bell;
            case "Localização": return R.drawable.ic_place;
            case "Uso de aplicativos": return R.drawable.ic_modules;
            case "Tocar na tela (acessibilidade)": return R.drawable.ic_hand;
            case "Funcionar em segundo plano": return R.drawable.ic_repeat;
            default: return R.drawable.ic_shield;
        }
    }

    /** One access: what it is for and its state; the row opens the explanation and the way to change it. */
    private static void card(MainActivity a, LinearLayout col, String name, boolean on, String why, String uses, String button, View.OnClickListener go) { card(a, col, name, state(true, on, true), on, why, uses, button, go); }

    static final String RESTRICTED = "Restrita pelo sistema", UNSUPPORTED = "Não suportada";

    /** What Android says now, never what the brand should have. */
    static String state(boolean supported, boolean on, boolean connected) { return !supported ? UNSUPPORTED : !on ? "Não autorizada" : connected ? "Autorizada" : "Serviço desconectado"; }

    private static void card(MainActivity a, LinearLayout col, String name, String now, boolean on, String why, String uses, String button, View.OnClickListener go) {
        View state = Ui.text(a, now, 13, on ? Ui.MUTED : Ui.ACCENT, false);
        col.addView(Ui.listRow(a, icon(name), name, uses, state, v -> Ui.dialog(a).setTitle(name).setMessage(why + "\n\nUsado em: " + uses + ".\n\n" + "Agora: " + now.toLowerCase(java.util.Locale.ROOT) + "." + (now.equals("Serviço desconectado") ? " O Android autorizou, mas ainda não conectou: desligue e ligue de novo." : ""))
            .setPositiveButton(button, (d, w) -> go.onClick(v)).setNegativeButton("Fechar", null).show()));
    }

    /** Says what the access allows before Android's own screen; taking it back needs no warning. */
    private static void special(MainActivity a, boolean on, String title, String what, Intent screen) {
        if (on) open(a, screen, app(a)); else Ui.confirm(a, title, what, "Abrir o Android", () -> open(a, screen, app(a)));
    }

    static Intent app(android.content.Context c) { return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.getPackageName(), null)); }

    /** The first of these screens that this phone has. */
    static void open(MainActivity a, Intent... screens) {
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
