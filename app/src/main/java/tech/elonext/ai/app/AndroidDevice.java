package tech.elonext.ai.app;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.AlarmClock;
import tech.elonext.ai.agent.DeviceCommands;
import java.util.Map;
import java.util.TreeMap;

/**
 * Carries out {@link DeviceCommands} with public intents only (§25): the launcher intent of an installed app, the web
 * search and VIEW intents, AlarmClock's set-alarm and set-timer (the clock app shows them), and ACTION_DIAL, which only
 * fills the number in the dialer. Success means Android accepted the intent and an app resolved it; the reply says so
 * in those words. Calendar, notifications and taps on other apps work only after the owner turns each one on in Android
 * ({@link PermissionCenter}). No call permission, no root.
 */
final class AndroidDevice implements DeviceCommands.Executor {
    private final Context context;

    AndroidDevice(Context c) { context = c.getApplicationContext(); }

    @Override public Map<String, String> launchableApps() {
        PackageManager pm = context.getPackageManager();
        Map<String, String> out = new TreeMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String language = context.getResources().getConfiguration().getLocales().toLanguageTags();
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(context.getPackageName())) continue;
            // T67: reading a label opens that app's resources, for every app, several times per request. The path of the APK
            // changes when the app is updated, so an installed, updated or removed app is always seen.
            String key = r.activityInfo.name + "|" + r.activityInfo.applicationInfo.sourceDir + "|" + language;
            String label = labels.get(key);
            if (label == null) labels.put(key, label = String.valueOf(r.loadLabel(pm)));
            out.put(label, pkg);
        }
        return out;
    }

    private final Map<String, String> labels = new java.util.concurrent.ConcurrentHashMap<>();

    /** What this phone lacks for a kind of command, in one sentence; null when it can run. */
    @Override public String unavailable(DeviceCommands.Kind k) {
        PackageManager pm = context.getPackageManager();
        switch (k) {
            case TORCH: return pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH) ? null : "Este celular não tem lanterna.";
            case CAMERA: return pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) ? null : "Este celular não tem câmera.";
            case VISION: return !pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) ? "Este celular não tem câmera." : missingEyes("look");
            case SCREEN_LOOK: return missingEyes("read");
            case NOTICES: return NoticeReader.PRESENT ? null : NoticeReader.WHY + "Eu abro o aplicativo de mensagens ou de música para você: diga \"abre o WhatsApp\".";
            case REPLY: return NoticeReader.PRESENT ? null : NoticeReader.WHY + "Para responder, diga \"manda no WhatsApp dizendo\" e a mensagem: eu deixo o texto pronto e você envia.";
            case TOUCH: return ScreenTouch.PRESENT ? null : "Esta versão do ELONEXT não toca na tela de outros aplicativos. Eu abro o aplicativo ou procuro nele: diga \"procura receita de bolo no YouTube\".";
            case SOUND: {
                Core core = Core.existing();
                return core == null || core.voice().soundsInstalled() ? null : "Para reconhecer sons, baixe \"Sons do ambiente\" em Ajustes › Dispositivos e atualizações › Armazenamento.";
            }
            case HOME: { Core core = Core.existing(); return core != null && core.ai.home().ready() ? null : tech.elonext.ai.home.HomeControl.SETUP; }
            default: return null;
        }
    }

    @Override public String unavailable(DeviceCommands.Command c) { return home(c) ? null : unavailable(c.kind); }

    /** Leaving to the home screen needs no accessibility: it is a screen any app may open. */
    private static boolean home(DeviceCommands.Command c) { return !ScreenTouch.PRESENT && c.kind == DeviceCommands.Kind.TOUCH && c.arg("app") == null && "home:".equals(c.arg("steps")); }

    /** Null when some reading of images is installed; the exact need of each request is checked when it runs. */
    private static String missingEyes(String action) {
        Core core = Core.existing();
        return core == null || VisionAnswer.missing(core, "read") == null ? null : VisionAnswer.missing(core, action);
    }

    @Override public String missing(DeviceCommands.Kind k) {
        switch (k) {
            case CALENDAR: return PhoneRead.calendar(context) ? null : "Para ler a agenda, preciso da sua permissão. Libere no pedido do Android e peça de novo.";
            case NOTICES: case REPLY: return NoticeReader.allowed(context) ? null : "Para ler as notificações, libere \"Ler notificações\" na tela que abri e peça de novo.";
            case TOUCH: return ScreenTouch.allowed(context) ? null : "Para tocar na tela de outros aplicativos, libere \"Tocar na tela\" na tela que abri e peça de novo.";
            default: return null;
        }
    }

    @Override public String[] replyTarget(String name) {
        java.util.List<tech.elonext.ai.agent.Notices.Item> all = NoticeReader.items(context);
        tech.elonext.ai.agent.Notices.Item i = all == null ? null : tech.elonext.ai.agent.Notices.toReply(all, name);
        return i == null ? null : new String[] {i.key, tech.elonext.ai.util.Text.clip(i.who, 60), tech.elonext.ai.util.Text.clip(i.app, 60)};
    }

    /** Asks for what is missing: Android's own question for the calendar, the explained list for the special accesses. */
    private DeviceCommands.Result askFor(DeviceCommands.Kind k, String why) {
        try {
            start(k == DeviceCommands.Kind.CALENDAR ? AskPermission.of(context, android.Manifest.permission.READ_CALENDAR)
                : new Intent(context, MainActivity.class).putExtra("open", PermissionCenter.SCREEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (ActivityNotFoundException | SecurityException e) { return new DeviceCommands.Result(false, why.replace(" na tela que abri", " em Ajustes › Privacidade e permissões")); }
        return new DeviceCommands.Result(false, why);
    }

    private DeviceCommands.Result notices(DeviceCommands.Command c) {
        if (c.kind == DeviceCommands.Kind.REPLY) return NoticeReader.reply(context, c.arg("key"), c.arg("name"), c.arg("text"));
        if ("playing".equals(c.arg("action"))) return NoticeReader.playing(context);
        java.util.List<tech.elonext.ai.agent.Notices.Item> all = NoticeReader.items(context);
        if (all == null) return new DeviceCommands.Result(false, "O Android está ligando a leitura das notificações. Peça de novo em alguns segundos.");
        String app = c.arg("app"), action = c.arg("action");
        if ("count".equals(action)) return new DeviceCommands.Result(true, tech.elonext.ai.agent.Notices.count(all, app), true);
        if ("important".equals(action)) return new DeviceCommands.Result(true, tech.elonext.ai.agent.Notices.important(all), true);
        if ("last".equals(action) || "open".equals(action)) {
            tech.elonext.ai.agent.Notices.Item one = tech.elonext.ai.agent.Notices.last(all, app);
            if (one == null) return new DeviceCommands.Result(true, "Não há notificação" + (app == null ? "" : " de " + app) + " que eu possa mostrar agora.", true);
            return "open".equals(action) ? NoticeReader.open(context, one.key, one.app) : new DeviceCommands.Result(true, tech.elonext.ai.agent.Notices.describe(java.util.Collections.singletonList(one), null, false), true);
        }
        return new DeviceCommands.Result(true, tech.elonext.ai.agent.Notices.describe(all, app, "true".equals(c.arg("messages"))), true);
    }

    private DeviceCommands.Result touch(DeviceCommands.Command c, String pkg) {
        tech.elonext.ai.agent.ScreenAgent.Screen screen = ScreenTouch.live();
        if (screen == null) return new DeviceCommands.Result(false, "O Android ainda não ligou o toque na tela. Desligue e ligue o ELONEXT em Acessibilidade e peça de novo.");
        if (pkg != null) {
            Intent i = pkg.startsWith("role:") ? null : context.getPackageManager().getLaunchIntentForPackage(pkg);
            for (Intent r : pkg.startsWith("role:") ? intents(pkg.substring(5)) : new Intent[0]) if (i == null && r.resolveActivity(context.getPackageManager()) != null) i = r;
            android.content.ComponentName at = i == null ? null : i.resolveActivity(context.getPackageManager());
            if (at == null || "android".equals(at.getPackageName())) return new DeviceCommands.Result(false, "Não consegui abrir " + c.arg("app") + ". Diga o nome do aplicativo.");   // "android" is the chooser
            pkg = at.getPackageName();
            start(i);
        }
        try { return new tech.elonext.ai.agent.ScreenAgent(screen, () -> Thread.currentThread().isInterrupted()).run(pkg, context.getPackageName(), java.util.Arrays.asList(c.arg("steps").split("\n"))); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return new DeviceCommands.Result(false, "Cancelado."); }
    }

    /** The app each phone uses for this, whatever its maker calls it. */
    private DeviceCommands.Result role(DeviceCommands.Command c, String role) { return first("Abri " + c.arg("app") + ".", c, intents(role)); }

    /** The app this phone opens for a role, or null when there is none or Android would ask which. */
    static String packageFor(Context c, String role) {
        for (Intent i : intents(role)) {
            ResolveInfo r = c.getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (r != null && !"android".equals(r.activityInfo.packageName)) return r.activityInfo.packageName;
        }
        return null;
    }

    private static Intent[] intents(String role) {
        switch (role) {
            case "dialer": return new Intent[] {new Intent(Intent.ACTION_DIAL)};
            case "contacts": return new Intent[] {new Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI), category(Intent.CATEGORY_APP_CONTACTS)};
            case "browser": return new Intent[] {category(Intent.CATEGORY_APP_BROWSER), new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))};
            case "calculator": return new Intent[] {category(Intent.CATEGORY_APP_CALCULATOR)};
            case "calendar": return new Intent[] {category(Intent.CATEGORY_APP_CALENDAR), new Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis()))};
            case "gallery": return new Intent[] {category(Intent.CATEGORY_APP_GALLERY), new Intent(Intent.ACTION_VIEW).setType("image/*")};
            case "messaging": return new Intent[] {category(Intent.CATEGORY_APP_MESSAGING), new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))};
            case "email": return new Intent[] {category(Intent.CATEGORY_APP_EMAIL), new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))};
            case "music": return new Intent[] {category(Intent.CATEGORY_APP_MUSIC)};
            case "maps": return new Intent[] {category(Intent.CATEGORY_APP_MAPS), new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))};
            case "market": return new Intent[] {category(Intent.CATEGORY_APP_MARKET), new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q="))};
            case "files": return new Intent[] {category("android.intent.category.APP_FILES"), new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)};
            case "clock": return new Intent[] {new Intent(AlarmClock.ACTION_SHOW_ALARMS)};
            case "camera": return new Intent[] {new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)};
            case "settings": return new Intent[] {new Intent(android.provider.Settings.ACTION_SETTINGS)};
            default: return new Intent[0];
        }
    }
    private static Intent category(String c) { return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c); }

    private static String address(String said) {
        String a = said.trim().toLowerCase(java.util.Locale.ROOT).replace(" arroba ", "@").replace(" ponto ", ".");
        return a.matches("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}") ? a : null;
    }

    @Override public boolean seeing() { return VisionActivity.open != null; }

    /** Android blocked nothing yet: the app is in the background, so the request waits in a notification. */
    private static final class InBackground extends RuntimeException {
        final boolean notified;
        InBackground(boolean notified) { super("segundo plano", null, false, false); this.notified = notified; }
    }

    /**
     * Android silently ignores screens opened by an app that is not in front, without any error (a running foreground
     * service does not change that). Claiming success there would be false, so the owner gets a notification to tap.
     */
    private boolean inFront() { return Launcher.allowed(context); }

    private void start(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean doubt = Launcher.mayBeDropped(context);
        if (inFront()) {
            context.startActivity(i);
            if (doubt) dropped.set(ask(i, "Não abriu? Toque aqui"));     // this maker may have thrown it away without a word: a tap on the notice always works
            return;
        }
        // A notice for an app that is not installed would do nothing when tapped: the caller tries the next option.
        if (i.getPackage() != null && i.resolveActivity(context.getPackageManager()) == null) throw new ActivityNotFoundException(i.getPackage());
        throw new InBackground(ask(i, "Toque para continuar"));
    }

    /** A notice to tap that opens it; false when notices are off. */
    private boolean ask(Intent i, String title) {
        android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
        boolean can = nm.areNotificationsEnabled();
        if (can) {
            nm.createNotificationChannel(new android.app.NotificationChannel("pedidos", "Pedidos por voz", android.app.NotificationManager.IMPORTANCE_HIGH));
            android.app.PendingIntent tap = android.app.PendingIntent.getActivity(context, 12, i, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(12, new android.app.Notification.Builder(context, "pedidos").setSmallIcon(R.drawable.ic_mark).setContentTitle(title)
                .setContentText("O ELONEXT vai " + asked.get() + ".").setContentIntent(tap).setAutoCancel(true).setTimeoutAfter(120_000).build());
        }
        return can;
    }

    /** Set when a screen was asked for and may not have opened; whether the notice went with it. */
    private final ThreadLocal<Boolean> dropped = new ThreadLocal<>();

    private DeviceCommands.Result honest(DeviceCommands.Command c, DeviceCommands.Result r) {
        Boolean notice = dropped.get();
        if (notice == null) return r;
        String tap = notice ? " Se não abriu, toque no aviso que mandei." : " Se não abriu, abra o ELONEXT e peça de novo.";
        return new DeviceCommands.Result(r.ok, (r.ok ? "Pedi para " + c.describe() + "." : r.text) + tap + Launcher.windows(context));
    }

    /** What the running command does, for the notification text. */
    private final ThreadLocal<String> asked = new ThreadLocal<>();

    @Override public DeviceCommands.Result execute(DeviceCommands.Command said, String pkg) {
        DeviceCommands.Command c = DeviceCommands.where(said, ElxApp.visible);
        asked.set(c.describe());
        try { return honest(c, perform(c, pkg)); }
        catch (InBackground e) {
            return new DeviceCommands.Result(false, e.notified ? "O Android não me deixa abrir telas em segundo plano. Toque no aviso que mandei para eu " + c.describe() + "." + Launcher.how(context)
                : "O Android não me deixa abrir telas em segundo plano. Abra o ELONEXT e peça de novo." + Launcher.how(context));
        } finally { asked.remove(); dropped.remove(); }
    }

    private DeviceCommands.Result perform(DeviceCommands.Command c, String pkg) {
        if (c.kind == DeviceCommands.Kind.NOTICES || c.kind == DeviceCommands.Kind.REPLY || c.kind == DeviceCommands.Kind.TOUCH) {
            if (home(c)) { start(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); return new DeviceCommands.Result(true, "Voltei para a tela inicial."); }
            String no = unavailable(c.kind);
            if (no != null) return new DeviceCommands.Result(false, no);
        }
        // Voice is not authentication (§27): with the screen locked nothing is opened on the owner's behalf.
        // Media keys, volume and status readings open nothing, so they also work with the screen locked.
        switch (c.kind) {
            case MEDIA: return media(c);
            case VOLUME: return volume(c);
            case STATUS: return status(c);
            case TORCH: return torch("on".equals(c.arg("state")));
            case SETTINGS: { DeviceCommands.Result done = own(c); if (done != null) return done; break; }
            case SOUND: {
                Core core = Core.existing();
                if (core == null) return new DeviceCommands.Result(false, "Abra o ELONEXT e peça de novo.");
                if (!VoiceService.mayListen(context)) return new DeviceCommands.Result(false, "Preciso da permissão do microfone para escutar o ambiente.");
                core.ioThread.execute(() -> core.voice().hearAround(c.arg("about")));
                return new DeviceCommands.Result(true, "Vou escutar por " + tech.elonext.ai.voice.AmbientSounds.RECORD_SECONDS + " segundos.");
            }
            case VISION:
                if ("close".equals(c.arg("action"))) {
                    VisionActivity v = VisionActivity.open;
                    if (v != null) v.command("close", null, null);
                    return new DeviceCommands.Result(true, v == null ? "A câmera já está fechada." : "Fechei a câmera.");
                }
                break;
            default: break;
        }
        android.app.KeyguardManager kg = (android.app.KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        if (kg != null && kg.isKeyguardLocked()) return new DeviceCommands.Result(false, "Desbloqueie o aparelho para eu " + c.describe() + ".");
        String lacks = missing(c.kind);
        if (lacks != null) return askFor(c.kind, lacks);
        PackageManager pm = context.getPackageManager();
        Intent i;
        String done;
        switch (c.kind) {
            case CALENDAR: return PhoneRead.agenda(context, c.arg("range"));
            case NOTICES: case REPLY: return notices(c);
            case PHONE: return PhoneRead.about(context, c.arg("what"), launchableApps());
            case TOUCH: return touch(c, pkg);
            case CHAT: {
                boolean telegram = "telegram".equals(c.arg("app"));
                String who = c.arg("name") == null ? "a conversa" : c.arg("name");
                Intent text = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, c.arg("text"));
                DeviceCommands.Result r = first("O texto está pronto no " + (telegram ? "Telegram" : "WhatsApp") + ". Escolha " + who + " e toque em enviar; eu não envio sozinho.", c,
                    new Intent(text).setPackage(telegram ? "org.telegram.messenger" : "com.whatsapp"), new Intent(text).setPackage(telegram ? "org.telegram.messenger.web" : "com.whatsapp.w4b"));
                return r.ok ? r : new DeviceCommands.Result(false, "O " + (telegram ? "Telegram" : "WhatsApp") + " não está instalado neste celular.");
            }
            case EMAIL: {
                String to = c.arg("to") == null ? null : address(c.arg("to"));
                Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + (to == null ? "" : Uri.encode(to, "@"))));
                if (c.arg("text") != null) mail.putExtra(Intent.EXTRA_TEXT, c.arg("text"));
                return first("Abri o e-mail" + (c.arg("to") != null && to == null ? "; escolha o endereço de " + c.arg("to") : "") + ". Confira e toque em enviar; eu não envio sozinho.", c, mail);
            }
            case VISION: return vision(c);
            case SCREEN_LOOK:
                start(new Intent(context, ScreenAsk.class).putExtra("action", c.arg("action")));
                return new DeviceCommands.Result(true, "O Android vai pedir sua autorização. Depois eu leio a tela uma vez.");
            case CAMERA:
                closeEyes();   // the system camera needs the hardware free
                return first("Abri a câmera; o clique é seu.", c, new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
            case NAVIGATE: {
                String place = Uri.encode(c.arg("place"));
                try {
                    start(new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + place)).setPackage("com.google.android.apps.maps"));
                    return new DeviceCommands.Result(true, "Abri o mapa com a rota para " + c.arg("place") + ". Confira se o destino está certo.");
                } catch (ActivityNotFoundException | SecurityException e) {
                    return first("Abri o mapa em " + c.arg("place") + ". Toque em rotas para começar.", c, new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + place)),
                        new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=" + place)));
                }
            }
            case SHARE:
                return first("Escolha para quem vai. Eu não envio nada sozinho.", c,
                    Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, c.arg("text")), "Compartilhar texto"));
            case SITE:
                if (c.arg("app") != null) return inside(c);
                return first("Abri o site no navegador.", c, new Intent(Intent.ACTION_VIEW, Uri.parse(c.arg("url"))).addCategory(Intent.CATEGORY_BROWSABLE));
            case MEDIA_SEARCH: return player(c);
            case SCREEN:   // the ELONEXT's own screens; a locked one still asks for the lock when it opens
                try {
                    boolean home = "Início".equals(c.arg("screen"));
                    if (home) closeEyes();
                    if (!home || MainActivity.visible)
                        start(new Intent(context, MainActivity.class).putExtra("open", c.arg("screen")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    return new DeviceCommands.Result(true, home ? "Fechei." : "Aqui está.");
                } catch (ActivityNotFoundException | SecurityException e) { return new DeviceCommands.Result(false, "O Android não deixou abrir a tela agora."); }
            case OPEN_APP:
                if (pkg != null && pkg.startsWith("role:")) return role(c, pkg.substring(5));
                i = pkg == null ? null : pm.getLaunchIntentForPackage(pkg);
                done = "Pedi ao Android para abrir " + c.arg("app") + ".";
                break;
            case WEB_SEARCH:
                i = new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, c.arg("query"));
                if (i.resolveActivity(pm) == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.arg("query"))));
                done = "Abri a pesquisa por \"" + c.arg("query") + "\" no navegador.";
                break;
            case ALARM:
                i = new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, Integer.parseInt(c.arg("hour")))
                    .putExtra(AlarmClock.EXTRA_MINUTES, Integer.parseInt(c.arg("minute")))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                done = "Pedi ao relógio um alarme para " + c.arg("hour") + ":" + c.arg("minute") + ". Confira na tela do relógio.";
                break;
            case TIMER:
                i = new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, Integer.parseInt(c.arg("seconds")))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                done = "Pedi ao relógio para " + c.describe() + ".";
                break;
            case SMS:
                i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + c.arg("number")));
                done = "Abri a mensagem para " + c.arg("number") + ". Escreva e toque em enviar; eu não envio nada sozinho.";
                break;
            case EVENT:   // T50: the calendar app's own editor, filled in; the owner saves it there
                try {
                    long begin = Long.parseLong(c.arg("begin"));
                    start(new Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                        .putExtra(android.provider.CalendarContract.Events.TITLE, c.arg("title"))
                        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin + 3_600_000L)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return new DeviceCommands.Result(true, "Abri a agenda com o evento \"" + c.arg("title") + "\" " + c.arg("begin_label") + ". Confira e toque em salvar; eu não salvo nada sozinho.");
                } catch (ActivityNotFoundException | SecurityException | NumberFormatException e) {
                    return new DeviceCommands.Result(false, "Nenhum aplicativo de agenda deste aparelho abriu o evento (" + e.getClass().getSimpleName() + ").");
                }
            case CONTACT:   // T50: the system contact picker; the app reads only the one number the owner picked, once
                try {
                    start(new Intent(context, ContactPick.class).putExtra("action", c.arg("action")).putExtra("text", c.arg("text")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return new DeviceCommands.Result(true, "Abri a lista de contatos do Android: escolha " + c.arg("name") + ". Depois " + ("whatsapp".equals(c.arg("action"))
                        ? "a conversa abre no WhatsApp" + (c.arg("text") == null ? "." : " com o texto pronto; confira e toque em enviar.") : "sms".equals(c.arg("action"))
                        ? (c.arg("text") == null ? "a mensagem abre com o número; escreva e toque em enviar." : "a mensagem abre com o número e o texto; confira e toque em enviar.") : "o discador abre com o número; a ligação só começa quando você tocar em ligar.")
                        + " O ELONEXT não lê nem guarda seus contatos.");
                } catch (ActivityNotFoundException | SecurityException e) {
                    return new DeviceCommands.Result(false, "O Android não abriu a lista de contatos (" + e.getClass().getSimpleName() + ").");
                }
            case SETTINGS:
                // Settings screens belong to the system; resolveActivity can miss them under package visibility, so try and catch.
                try {
                    start(new Intent(settingsAction(c.arg("panel"), c.arg("state") != null)));
                    if (c.arg("note") != null) return new DeviceCommands.Result(true, c.arg("note") + ("não perturbe".equals(c.arg("panel")) && !context.getSystemService(android.app.NotificationManager.class).isNotificationPolicyAccessGranted() ? " Para eu mesmo mudar, libere \"Não perturbe\" em Capacidades › Permissões." : ""));   // "liga o wifi": the switch is the owner's tap
                    if ("brilho".equals(c.arg("panel"))) return new DeviceCommands.Result(true, "O brilho é você que ajusta: abri os ajustes da tela." + (android.provider.Settings.System.canWrite(context) ? "" : " Para eu mesmo ajustar, libere \"Ajustar o brilho\" em Capacidades › Permissões."));
                    return new DeviceCommands.Result(true, "Abri " + c.describe().substring("abrir ".length()) + ".");
                } catch (ActivityNotFoundException | SecurityException e) {
                    try {
                        start(new Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        return new DeviceCommands.Result(true, "Este aparelho não tem essa tela de ajustes; abri as configurações gerais.");
                    } catch (ActivityNotFoundException | SecurityException e2) {
                        return new DeviceCommands.Result(false, "O Android não abriu as configurações (" + e2.getClass().getSimpleName() + ").");
                    }
                }
            default:
                i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + c.arg("number")));
                done = "Abri o discador com " + c.arg("number") + ". A ligação só começa quando você tocar em ligar.";
        }
        if (i == null || i.resolveActivity(pm) == null) return new DeviceCommands.Result(false, "Nenhum aplicativo deste aparelho atende ao pedido: " + c.describe() + ".");
        try {
            start(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return new DeviceCommands.Result(true, done);
        } catch (ActivityNotFoundException | SecurityException e) {
            return new DeviceCommands.Result(false, "O Android recusou o pedido (" + e.getClass().getSimpleName() + ").");
        }
    }

    /** Starts the first of these that some app accepts; {@code done} is said only then. */
    private DeviceCommands.Result first(String done, DeviceCommands.Command c, Intent... options) {
        for (Intent i : options) {
            try { start(i); return new DeviceCommands.Result(true, done); }
            catch (ActivityNotFoundException | SecurityException ignored) { /* the next option */ }
        }
        return new DeviceCommands.Result(false, "Nenhum aplicativo deste celular conseguiu " + c.describe() + ".");
    }

    /** YouTube and Spotify: the app's own search or play-from-search; without the app, its page in the browser. */
    private DeviceCommands.Result player(DeviceCommands.Command c) {
        String q = c.arg("query"), app = c.arg("app"), enc = Uri.encode(q);
        boolean play = "true".equals(c.arg("play"));
        String name = "spotify".equals(app) ? "Spotify" : "youtube".equals(app) ? "YouTube" : "YouTube Music";
        String pkg = "spotify".equals(app) ? "com.spotify.music" : "youtube".equals(app) ? "com.google.android.youtube" : "com.google.android.apps.youtube.music";
        if (play && !"youtube".equals(app)) {
            try {
                start(new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg)
                    .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, q));
                return new DeviceCommands.Result(true, "Pedi ao " + name + " para tocar " + q + ".");
            } catch (ActivityNotFoundException | SecurityException ignored) { /* search instead */ }
        }
        String done = "Abri a busca por " + q + " no " + name + "." + (play ? " Toque no que quiser ouvir." : "");
        String web = "spotify".equals(app) ? "https://open.spotify.com/search/" + enc : ("youtube".equals(app) ? "https://www.youtube.com/results?search_query=" : "https://music.youtube.com/search?q=") + enc;
        Intent own = "youtube".equals(app) ? new Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, q)
            : new Intent(Intent.ACTION_VIEW, Uri.parse("spotify".equals(app) ? "spotify:search:" + enc : web)).setPackage(pkg);
        return first(done, c, own, new Intent(Intent.ACTION_VIEW, Uri.parse(web)));
    }

    /** A place of an app by its public address: the app when it is installed and takes it, else the browser. */
    private DeviceCommands.Result inside(DeviceCommands.Command c) {
        String app = c.arg("app"), what = tech.elonext.ai.agent.InsideApps.what(c), after = tech.elonext.ai.agent.InsideApps.after(c);
        Uri at = Uri.parse(c.arg("url"));
        for (String p : tech.elonext.ai.agent.InsideApps.packages(app)) {
            try { start(new Intent(Intent.ACTION_VIEW, at).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(p)); return new DeviceCommands.Result(true, "Pedi para abrir " + what + "." + after); }
            catch (ActivityNotFoundException | SecurityException ignored) { /* another edition of the app, or the browser */ }
        }
        return first("O aplicativo não atendeu, então abri " + what + " pelo navegador." + ("search".equals(c.arg("view")) ? "" : after), c, new Intent(Intent.ACTION_VIEW, at).addCategory(Intent.CATEGORY_BROWSABLE));
    }

    /** Brightness and Não perturbe changed here, only with the access the owner gave in Android; null when the panel is the way. */
    private DeviceCommands.Result own(DeviceCommands.Command c) {
        if ("brilho".equals(c.arg("panel")) && c.arg("level") != null && android.provider.Settings.System.canWrite(context)) return brightness(c.arg("level"));
        if ("não perturbe".equals(c.arg("panel")) && c.arg("state") != null) {
            android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
            if (!nm.isNotificationPolicyAccessGranted()) return null;
            boolean on = "on".equals(c.arg("state"));
            try {
                nm.setInterruptionFilter(on ? android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY : android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
                for (int i = 0; i < 10; i++) {
                    boolean quiet = nm.getCurrentInterruptionFilter() != android.app.NotificationManager.INTERRUPTION_FILTER_ALL;
                    if (quiet == on) return new DeviceCommands.Result(true, on ? "Não perturbe ligado. Alarmes e quem você marcou como prioridade continuam passando." : "Não perturbe desligado.", true);
                    Thread.sleep(100);
                }
            } catch (SecurityException e) { return null; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return new DeviceCommands.Result(false, "Cancelado."); }
            return null;   // another rule of the phone keeps it as it was: the panel shows which
        }
        return null;
    }

    /** Android counts from 0 to 255; automatic brightness is turned off, or it would undo the choice at once. */
    private DeviceCommands.Result brightness(String level) {
        android.content.ContentResolver r = context.getContentResolver();
        String key = android.provider.Settings.System.SCREEN_BRIGHTNESS;
        try {
            int now = Math.round(android.provider.Settings.System.getInt(r, key, 128) / 2.55f);
            int want = Math.max(1, Math.min(100, "up".equals(level) ? now + 20 : "down".equals(level) ? now - 20 : Integer.parseInt(level))), raw = Math.max(3, Math.round(want * 2.55f));
            boolean automatic = android.provider.Settings.System.getInt(r, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
            android.provider.Settings.System.putInt(r, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            android.provider.Settings.System.putInt(r, key, raw);
            if (android.provider.Settings.System.getInt(r, key, -1) != raw) return null;
            return new DeviceCommands.Result(true, "Brilho em " + want + "%." + (automatic ? " Desliguei o brilho automático para valer." : ""), true);
        } catch (SecurityException | IllegalArgumentException e) { return null; }   // the maker refused: its own screen is the way
    }

    private static void closeEyes() { VisionActivity v = VisionActivity.open; if (v != null) v.command("close", null, null); }

    /** Opens the camera session, or hands the request to the one already open. The answer comes from the session itself. */
    private DeviceCommands.Result vision(DeviceCommands.Command c) {
        VisionActivity v = VisionActivity.open;
        String action = c.arg("action"), lens = c.arg("lens");
        if ("switch".equals(action) && v == null) return new DeviceCommands.Result(false, "A câmera está fechada. Diga \"olha isso\" que eu abro.");
        if (action.startsWith("gestures")) {
            boolean on = action.endsWith("on");
            Core core = Core.get(context);
            String lacks = on ? LiveVision.missing(core) : null;
            if (lacks != null) return new DeviceCommands.Result(false, lacks);
            core.prefs.edit().putBoolean("camera_gestures", on).apply();
            if (v != null) v.command(action, null, null);
            return new DeviceCommands.Result(true, on ? "Gestos ligados. Eles só valem com a câmera do ELONEXT aberta." : "Gestos desligados.");
        }
        // Without the vision model the front camera still tells whether someone is there; the back one would have nothing to say.
        String no = "switch".equals(action) || "front".equals(lens) ? null : VisionAnswer.missing(Core.get(context), action);
        if (no != null) return new DeviceCommands.Result(false, no);
        if (v != null) v.command(action, lens, c.arg("question"));
        else start(VisionActivity.intent(context, action, lens, c.arg("question")));
        return new DeviceCommands.Result(true, "switch".equals(action) ? "Trocando de câmera." : "presence".equals(action) ? "Vou conferir." : "read".equals(action) ? "Vou ler." : "Deixa eu ver.");
    }

    /** Torch through CameraManager (no camera opened, no permission), confirmed by the state Android reports back. */
    private DeviceCommands.Result torch(boolean on) {
        android.hardware.camera2.CameraManager m = (android.hardware.camera2.CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        java.util.concurrent.CountDownLatch seen = new java.util.concurrent.CountDownLatch(1);
        android.hardware.camera2.CameraManager.TorchCallback watch = null;
        try {
            String id = null;
            for (String x : m.getCameraIdList()) {
                android.hardware.camera2.CameraCharacteristics k = m.getCameraCharacteristics(x);
                Integer side = k.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(k.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE))
                    && (id == null || side != null && side == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK)) id = x;
            }
            if (id == null) return new DeviceCommands.Result(false, "Este celular não tem lanterna.");
            final String torch = id;
            watch = new android.hardware.camera2.CameraManager.TorchCallback() {
                @Override public void onTorchModeChanged(String x, boolean enabled) { if (x.equals(torch) && enabled == on) seen.countDown(); }
            };
            m.setTorchMode(torch, on);
            m.registerTorchCallback(watch, new android.os.Handler(android.os.Looper.getMainLooper()));   // reports the current state at once
            boolean confirmed = seen.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
            return new DeviceCommands.Result(true, confirmed ? (on ? "Lanterna ligada." : "Lanterna desligada.")
                : "Pedi para " + (on ? "ligar" : "desligar") + " a lanterna, mas o Android ainda não confirmou.", confirmed);
        } catch (android.hardware.camera2.CameraAccessException | IllegalArgumentException e) {
            return new DeviceCommands.Result(false, "A câmera está em uso, então a lanterna não " + (on ? "liga" : "muda") + " agora.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new DeviceCommands.Result(false, "Cancelado.");
        } finally {
            if (watch != null) m.unregisterTorchCallback(watch);
        }
    }

    /** {@code toggle}: "liga o wifi" asks for the switch itself, so Android 10+ shows its quick panel over the current screen. */
    static String settingsAction(String panel, boolean toggle) {
        boolean panels = toggle && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q;
        switch (panel) {
            case "wifi": return panels ? android.provider.Settings.Panel.ACTION_WIFI : android.provider.Settings.ACTION_WIFI_SETTINGS;
            case "internet": return panels ? android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY : android.provider.Settings.ACTION_WIRELESS_SETTINGS;
            case "modo avião": return android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS;
            case "não perturbe": return android.provider.Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS;
            case "bluetooth": return android.provider.Settings.ACTION_BLUETOOTH_SETTINGS;
            case "bateria": return Intent.ACTION_POWER_USAGE_SUMMARY;
            case "som": return android.provider.Settings.ACTION_SOUND_SETTINGS;
            case "brilho":
            case "tela": return android.provider.Settings.ACTION_DISPLAY_SETTINGS;
            case "localização": return android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS;
            case "aplicativos": return android.provider.Settings.ACTION_APPLICATION_SETTINGS;
            case "armazenamento": return android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS;
            case "rede": return android.provider.Settings.ACTION_WIRELESS_SETTINGS;
            case "notificações": return android.provider.Settings.ACTION_SETTINGS;
            case "acessibilidade": return android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS;
            case "segurança": return android.provider.Settings.ACTION_SECURITY_SETTINGS;
            case "teclado": return android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS;
            case "data e hora": return android.provider.Settings.ACTION_DATE_SETTINGS;
            case "nfc": return android.provider.Settings.ACTION_NFC_SETTINGS;
            default: return android.provider.Settings.ACTION_SETTINGS;
        }
    }

    /** Sends a media key to the active player; Android does not report whether a player took it, and the reply says so. */
    private DeviceCommands.Result media(DeviceCommands.Command c) {
        android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return new DeviceCommands.Result(false, "O serviço de áudio não está disponível.");
        int key;
        switch (c.arg("action")) {
            case "pause": key = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "play": key = android.view.KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "next": key = android.view.KeyEvent.KEYCODE_MEDIA_NEXT; break;
            default: key = android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        }
        boolean wasPlaying = AudioPlayer.othersPlaying(am, Core.existing() != null && Core.existing().voice().speaking());
        if (key == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE && !wasPlaying) return new DeviceCommands.Result(true, "Não há nada tocando agora.");
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
        return new DeviceCommands.Result(true, "Mandei o comando para " + c.describe().replace("a música", "o player") + ". Se nenhum app de mídia estiver aberto, nada muda.");
    }

    private DeviceCommands.Result volume(DeviceCommands.Command c) {
        android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return new DeviceCommands.Result(false, "O serviço de áudio não está disponível.");
        String d = c.arg("direction");
        if (am.isVolumeFixed()) return new DeviceCommands.Result(false, "O volume deste aparelho é fixo. Mude no aparelho de som ligado a ele.");
        if (d.equals("set")) return volumeTo(am, Integer.parseInt(c.arg("percent")));
        if (c.arg("percent") != null && !d.equals("mute")) {
            int top = Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
            int is = Math.round(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / top), by = Integer.parseInt(c.arg("percent"));
            return volumeTo(am, Math.max(0, Math.min(100, d.equals("up") ? is + by : is - by)));
        }
        int dir = d.equals("up") ? android.media.AudioManager.ADJUST_RAISE : d.equals("down") ? android.media.AudioManager.ADJUST_LOWER : android.media.AudioManager.ADJUST_MUTE;
        try {
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException e) {
            return new DeviceCommands.Result(false, "O Android não deixou mudar o volume (modo Não perturbe?).");
        }
        int now = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC), max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        if (d.equals("mute")) return am.isStreamMute(android.media.AudioManager.STREAM_MUSIC) || now == 0 ? new DeviceCommands.Result(true, "Som de mídia silenciado.", true)
            : new DeviceCommands.Result(false, "O Android não deixou silenciar o som de mídia.");
        return new DeviceCommands.Result(true, "Volume de mídia em " + now + " de " + max + ".");
    }

    private DeviceCommands.Result volumeTo(android.media.AudioManager am, int percent) {
        int stream = android.media.AudioManager.STREAM_MUSIC, max = am.getStreamMaxVolume(stream);
        int step = percent == 0 ? 0 : Math.max(1, Math.round(max * percent / 100f));
        try { am.setStreamVolume(stream, step, android.media.AudioManager.FLAG_SHOW_UI); }
        catch (SecurityException e) { return new DeviceCommands.Result(false, "O Android não deixou mudar o volume (modo Não perturbe?)."); }
        int now = am.getStreamVolume(stream);
        // Android may hold the level back (safe listening): the level said is the one read back.
        return new DeviceCommands.Result(true, now == step ? "Volume em " + percent + "%." : "O Android deixou o volume em " + Math.round(now * 100f / max) + "%.", now == step);
    }

    private DeviceCommands.Result headset() {
        android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return new DeviceCommands.Result(false, "O serviço de áudio não está disponível.");
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET)
                return new DeviceCommands.Result(true, "Sim, tem um fone com fio conectado.");
            // Bluetooth audio may also be a speaker: its name is said instead of assuming a headset.
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 /* TYPE_BLE_HEADSET, Android 12 */)
                return new DeviceCommands.Result(true, "Tem áudio Bluetooth conectado: " + d.getProductName() + ".");
        }
        return new DeviceCommands.Result(true, "Não tem fone conectado agora.");
    }

    /** Android's own heat status and the battery sensor; nothing is estimated. */
    private DeviceCommands.Result heat() {
        Intent b = context.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int tenths = b == null ? 0 : b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0);
        String battery = tenths <= 0 ? "" : " A bateria está a " + Math.round(tenths / 10f) + " graus.";
        if (android.os.Build.VERSION.SDK_INT < 29) return battery.isEmpty() ? new DeviceCommands.Result(false, "O Android não informou a temperatura.") : new DeviceCommands.Result(true, battery.trim());
        int s = ((android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE)).getCurrentThermalStatus();
        String how = s >= android.os.PowerManager.THERMAL_STATUS_SEVERE ? "Sim, está quente demais. Feche o que estiver pesado e tire da tomada."
            : s == android.os.PowerManager.THERMAL_STATUS_MODERATE ? "Sim, está quente." : s == android.os.PowerManager.THERMAL_STATUS_LIGHT ? "Está começando a esquentar." : "Não, a temperatura está normal.";
        return new DeviceCommands.Result(true, how + battery);
    }

    /** Readings straight from the system services; nothing is estimated. */
    private DeviceCommands.Result status(DeviceCommands.Command c) {
        switch (c.arg("what")) {
            case "headset": return headset();
            case "thermal": return heat();
            case "battery": {
                android.os.BatteryManager bm = (android.os.BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
                int pct = bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (pct < 0 || pct > 100) return new DeviceCommands.Result(false, "O Android não informou a bateria.");
                return new DeviceCommands.Result(true, "Bateria em " + pct + " %" + (bm.isCharging() ? ", carregando." : "."));
            }
            case "memory": {
                android.app.ActivityManager am = (android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return new DeviceCommands.Result(true, String.format(new java.util.Locale("pt", "BR"), "Memória livre agora: %.1f de %.1f GB%s.",
                    mi.availMem / 1e9, mi.totalMem / 1e9, mi.lowMemory ? " (o sistema considera baixa)" : ""));
            }
            case "storage": {
                android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                return new DeviceCommands.Result(true, String.format(new java.util.Locale("pt", "BR"), "Espaço livre: %.1f de %.1f GB.",
                    fs.getAvailableBytes() / 1e9, fs.getTotalBytes() / 1e9));
            }
            default: {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (nc == null) return new DeviceCommands.Result(true, "Sem conexão de rede agora. Eu continuo funcionando offline.");
                String via = nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" : nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ? "dados móveis" : "outra rede";
                boolean ok = nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                return new DeviceCommands.Result(true, "Conectado por " + via + (ok ? ", com internet." : ", mas o Android ainda não confirmou acesso à internet."));
            }
        }
    }
}
