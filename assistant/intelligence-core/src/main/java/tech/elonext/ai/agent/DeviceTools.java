package tech.elonext.ai.agent;

import tech.elonext.ai.agent.DeviceCommands.Command;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.neural.api.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The contract of every device command, in the same terms as the built-in tools (Neural Core {@link ToolSpec}: typed
 * arguments, risk, permission, time limit), and the one place that runs them: arguments checked, executed off the
 * caller's thread with a deadline, cancelled when it passes. {@link #list} is the inventory the "Comandos e
 * ferramentas" screen shows, including what cannot be used right now and why.
 */
public final class DeviceTools {
    private DeviceTools() {}

    /** One line of the inventory. */
    public static final class Entry {
        public final String id, name, description, example, permission, unavailable;
        public final Risk risk;
        public final long timeoutMs;
        Entry(ToolSpec s, String name, String example, String permission, String unavailable) {
            id = s.id; this.name = name; description = s.description; this.example = example; risk = s.risk; timeoutMs = s.timeoutMs;
            this.permission = permission; this.unavailable = unavailable;
        }
        public boolean available() { return unavailable == null; }
        public boolean asksFirst() { return risk.needsConfirmation(); }
        /** "só consulta", "dá para desfazer", "pede sua confirmação", "nunca executa". */
        public String riskLabel() {
            switch (risk) {
                case READ_ONLY: return "só consulta";
                case REVERSIBLE: return "dá para desfazer";
                case SENSITIVE: return "pede sua confirmação";
                default: return "nunca executa";
            }
        }
    }

    private static final class Info {
        final ToolSpec spec; final String name, example, permission; final boolean automatable;
        Info(ToolSpec spec, String name, String example, String permission, boolean automatable) { this.spec = spec; this.name = name; this.example = example; this.permission = permission; this.automatable = automatable; }
    }

    private static final Map<Kind, Info> INFO = new EnumMap<>(Kind.class);

    private static void add(Kind k, String name, Risk risk, String description, String example, String permission, boolean automatable, ArgSpec... args) {
        ToolSpec.Builder b = ToolSpec.builder("device." + k.name().toLowerCase(Locale.ROOT), risk).description(description).timeoutMs(k == Kind.TOUCH ? ScreenAgent.LIMIT_MS + 3_000 : 5000).maxAttempts(1);
        for (ArgSpec a : args) b.arg(a);
        if (k == Kind.VISION) b.permission("android.permission.CAMERA");
        if (k == Kind.ALARM || k == Kind.TIMER) b.permission("com.android.alarm.permission.SET_ALARM");
        INFO.put(k, new Info(b.build(), name, example, permission, automatable));
    }

    static {
        ArgSpec number = ArgSpec.text("number", true, 16, "\\+?[0-9]{7,15}");
        ArgSpec dialed = ArgSpec.text("number", true, 16, "\\+?[0-9]{7,15}|1[0-9]{2}");   // 190, 192, 193: only from EmergencyNumbers
        add(Kind.OPEN_APP, "Abrir aplicativo", Risk.REVERSIBLE, "Abre um aplicativo instalado", "abre o WhatsApp", "", true, ArgSpec.text("app", true, 60));
        add(Kind.WEB_SEARCH, "Pesquisar na internet", Risk.REVERSIBLE, "Abre a pesquisa no navegador", "pesquisa bolo de cenoura na internet", "", true, ArgSpec.text("query", true, 160));
        add(Kind.SITE, "Abrir site ou lugar de um aplicativo", Risk.REVERSIBLE, "Abre um endereço, ou uma busca, um perfil e uma conversa no aplicativo", "procura receitas no Instagram", "", true, ArgSpec.text("url", true, 2000, "https://[A-Za-z0-9._/?&%=+#:@*-]+"),
            ArgSpec.text("app", false, 30), ArgSpec.oneOf("view", false, "search", "profile", "inbox", "chat", "draft", "playlists"), ArgSpec.text("query", false, 160));
        add(Kind.MEDIA_SEARCH, "YouTube e Spotify", Risk.REVERSIBLE, "Procura ou pede para tocar no aplicativo", "toca Djavan no Spotify", "", true,
            ArgSpec.oneOf("app", true, "youtube", "youtube_music", "spotify"), ArgSpec.text("query", true, 160), ArgSpec.bool("play", true));
        add(Kind.MEDIA, "Controlar a música", Risk.REVERSIBLE, "Pausa, continua, avança ou volta", "pausa a música", "", true, ArgSpec.oneOf("action", true, "pause", "play", "next", "previous"));
        add(Kind.VOLUME, "Volume", Risk.REVERSIBLE, "Aumenta, diminui, silencia ou coloca num valor", "volume em 50%", "", true,
            ArgSpec.oneOf("direction", true, "up", "down", "mute", "set"), ArgSpec.integer("percent", false, 0, 100));
        add(Kind.TORCH, "Lanterna", Risk.REVERSIBLE, "Liga e desliga a lanterna, sem abrir a câmera", "liga a lanterna", "", true, ArgSpec.oneOf("state", true, "on", "off"));
        add(Kind.CAMERA, "Câmera do celular", Risk.REVERSIBLE, "Abre a câmera do aparelho; o clique é seu", "tira uma foto", "", true);
        add(Kind.NAVIGATE, "Rotas no mapa", Risk.REVERSIBLE, "Abre o mapa com o destino", "me leva pra Praça da Sé", "", true, ArgSpec.text("place", true, 120));
        add(Kind.SHARE, "Compartilhar texto", Risk.REVERSIBLE, "Abre a lista do Android; você escolhe para quem vai", "compartilha o texto chego às 8", "", false, ArgSpec.text("text", true, 4000));
        add(Kind.ALARM, "Alarme", Risk.REVERSIBLE, "Cria um alarme no relógio", "coloca um alarme para as 7", "", true, ArgSpec.integer("hour", true, 0, 23), ArgSpec.integer("minute", true, 0, 59));
        add(Kind.TIMER, "Timer", Risk.REVERSIBLE, "Inicia um timer no relógio", "timer de 10 minutos", "", true, ArgSpec.integer("seconds", true, 1, 86_400));
        add(Kind.EVENT, "Agenda", Risk.SENSITIVE, "Preenche um evento; você salva", "marca uma reunião amanhã às 15h", "", false,
            ArgSpec.text("title", true, 80), ArgSpec.text("when", true, 80), ArgSpec.integer("begin", false, 0, 4_102_444_800_000L), ArgSpec.text("begin_label", false, 40));
        add(Kind.DIAL, "Ligar para um número", Risk.SENSITIVE, "Preenche o discador; você toca em ligar", "liga para 11 98765-4321", "", false, dialed);
        add(Kind.SMS, "Mensagem para um número", Risk.SENSITIVE, "Abre a mensagem; você escreve e envia", "manda mensagem para 11 98765-4321", "", false, number);
        add(Kind.CONTACT, "Ligar ou escrever para um contato", Risk.SENSITIVE, "Você escolhe o contato na lista do Android; o ELONEXT não lê a agenda", "liga para a Ana", "", false,
            ArgSpec.oneOf("action", true, "dial", "sms", "whatsapp"), ArgSpec.text("name", true, 60), ArgSpec.text("text", false, 300));
        add(Kind.SETTINGS, "Ajustes do celular", Risk.REVERSIBLE, "Ajusta o brilho e o Não perturbe, se você autorizou, ou abre a tela de ajustes certa", "aumenta o brilho", "", true, ArgSpec.text("panel", true, 24),
            ArgSpec.oneOf("state", false, "on", "off"), ArgSpec.text("note", false, 200), ArgSpec.text("level", false, 4, "up|down|100|[0-9]{1,2}"));
        add(Kind.STATUS, "Como está o celular", Risk.READ_ONLY, "Bateria, memória, espaço, internet, fone e temperatura", "o celular tá quente?", "", true,
            ArgSpec.oneOf("what", true, "battery", "memory", "storage", "network", "headset", "thermal"));
        add(Kind.VISION, "Olhar pela câmera", Risk.READ_ONLY, "Vê uma imagem por pedido, no aparelho, e não guarda nada", "olha isso", "Câmera, pedida só na hora", false,
            ArgSpec.oneOf("action", true, "look", "read", "switch", "close", "gestures_on", "gestures_off", "presence"), ArgSpec.oneOf("lens", false, "front", "back"), ArgSpec.text("question", false, 200), ArgSpec.bool("vague", false));
        add(Kind.SCREEN_LOOK, "Ler a tela", Risk.READ_ONLY, "Lê a tela uma vez, com o pedido do Android a cada uso", "o que tem na minha tela", "Autorização do Android a cada uso", false, ArgSpec.oneOf("action", true, "look", "read"));
        add(Kind.SOUND, "Sons do ambiente", Risk.READ_ONLY, "Escuta alguns segundos, diz que som é e não guarda nada", "que barulho é esse?", "Microfone, só na hora", false, ArgSpec.text("about", false, 60));
        add(Kind.SCREEN, "Telas do ELONEXT", Risk.REVERSIBLE, "Abre ou fecha uma tela do próprio aplicativo", "abre minhas memórias", "", true, ArgSpec.text("screen", true, 40), ArgSpec.oneOf("whose", false, "either"));
        add(Kind.PROFILE, "Perfil de desempenho", Risk.REVERSIBLE, "Troca o modo do ELONEXT", "modo economia", "", true, ArgSpec.text("profile", true, 16, "[A-Z]+"), ArgSpec.text("label", true, 24));
        add(Kind.HOME, "Casa inteligente", Risk.REVERSIBLE, "Luzes, tomadas, ventilador e cenas que você autorizou; portão, fechadura e alarme pedem confirmação", "acende a luz da sala", "", true,
            ArgSpec.oneOf("op", true, "on", "off", "state", "open", "close", "lock", "unlock", "arm", "disarm", "set"), ArgSpec.text("kind", true, 12, "[a-z]+"), ArgSpec.text("noun", false, 40),
            ArgSpec.text("name", false, 60), ArgSpec.bool("all", false), ArgSpec.integer("value", false, 10, 35));
        add(Kind.CALENDAR, "Ler a agenda", Risk.READ_ONLY, "Diz os compromissos de hoje, de amanhã ou da semana", "o que eu tenho na agenda hoje", "Agenda, pedida só na hora", true, ArgSpec.oneOf("range", true, "today", "tomorrow", "week"));
        add(Kind.NOTICES, "Ler notificações", Risk.READ_ONLY, "Lê os avisos da barra e a música que está tocando; esconde códigos e bancos", "lê minhas notificações", "Acesso às notificações", false,
            ArgSpec.oneOf("action", true, "read", "playing", "count", "important", "last", "open"), ArgSpec.text("app", false, 30), ArgSpec.bool("messages", false));
        add(Kind.REPLY, "Responder mensagem", Risk.SENSITIVE, "Responde pela própria notificação, depois da sua confirmação", "responde a Ana dizendo já estou indo", "Acesso às notificações", false,
            ArgSpec.text("name", false, 60), ArgSpec.text("text", true, 300), ArgSpec.text("key", false, 400), ArgSpec.text("app", false, 60));
        add(Kind.CHAT, "WhatsApp e Telegram", Risk.REVERSIBLE, "Abre o aplicativo com o texto pronto; você escolhe a conversa e envia", "manda no whatsapp dizendo cheguei", "", false,
            ArgSpec.oneOf("app", true, "whatsapp", "telegram"), ArgSpec.text("name", false, 60), ArgSpec.text("text", true, 1000));
        add(Kind.EMAIL, "E-mail", Risk.REVERSIBLE, "Abre o e-mail preenchido; o envio é seu", "escreve um email dizendo segue o relatório", "", false, ArgSpec.text("to", false, 60), ArgSpec.text("text", false, 1000));
        add(Kind.PHONE, "Dados do celular", Risk.READ_ONLY, "Modelo, versão do Android e aplicativos instalados", "qual é o meu celular", "", true, ArgSpec.oneOf("what", true, "model", "android", "apps", "games"));
        add(Kind.TOUCH, "Tocar na tela", Risk.REVERSIBLE, "Clica, rola, volta e escreve no aplicativo da frente; confirma antes de enviar, pagar ou apagar, e não mexe em senha nem banco", "abre o YouTube e clica em buscar", "Acessibilidade, só se você ligar", false,
            ArgSpec.text("app", false, 60), ArgSpec.text("steps", true, 1200));
        add(Kind.EXPLAIN, "Explicar um limite", Risk.READ_ONLY, "Diz o que o Android não permite ou pergunta o que faltou", "tira um print", "", false, ArgSpec.text("text", true, 300), ArgSpec.text("ask", false, 40));
    }

    public static ToolSpec spec(Kind k) { return INFO.get(k).spec; }

    /** May be a step of a procedure, routine or plan. The camera, the screen and sharing only answer a direct request. */
    public static boolean automatable(Kind k) { return INFO.get(k).automatable; }

    /** What Android asks for this action, in the owner's words; empty when it needs nothing. */
    public static String permission(Kind k) { return INFO.get(k).permission; }

    /** Doing it twice leaves the phone as doing it once (volume at 40%, torch on); a timer or "aumenta" does not. */
    public static boolean repeatable(Command c) {
        switch (c.kind) {
            case VOLUME: return !"up".equals(c.arg("direction")) && !"down".equals(c.arg("direction"));
            case SITE: return !"draft".equals(c.arg("view"));
            case SETTINGS: return !"up".equals(c.arg("level")) && !"down".equals(c.arg("level"));
            case MEDIA: return "pause".equals(c.arg("action")) || "play".equals(c.arg("action"));
            case ALARM: case TIMER: case EVENT: case CONTACT: case DIAL: case SMS: case SHARE: case REPLY: case CHAT: case EMAIL: case TOUCH: return false;
            default: return true;
        }
    }

    /** Free text in it ("procura x e y no youtube") belongs to the command, so the request is not split into steps. */
    public static boolean whole(Kind k) {
        return k == Kind.MEDIA_SEARCH || k == Kind.SITE || k == Kind.SHARE || k == Kind.NAVIGATE || k == Kind.VISION || k == Kind.SCREEN_LOOK || k == Kind.SOUND || k == Kind.EXPLAIN
            || k == Kind.CALENDAR || k == Kind.NOTICES || k == Kind.REPLY || k == Kind.CHAT || k == Kind.EMAIL || k == Kind.PHONE || k == Kind.TOUCH;
    }

    private static final ExecutorService RUNNER = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "elx-device"); t.setDaemon(true); return t; });

    /** Validates and runs one command; a refusal, an error or a passed deadline is a failed result, never an exception. */
    public static DeviceCommands.Result run(DeviceCommands.Executor dx, Command c, String pkg) { return run(dx, c, pkg, spec(c.kind).timeoutMs); }

    static DeviceCommands.Result run(DeviceCommands.Executor dx, Command c, String pkg, long timeoutMs) {
        if (!spec(c.kind).validate(c.args).isEmpty()) return new DeviceCommands.Result(false, "Não entendi direito o pedido de " + c.describe() + ". Pode repetir?");
        String why = dx.unavailable(c);
        if (why != null && !("close".equals(c.arg("action")))) return new DeviceCommands.Result(false, why);
        Future<DeviceCommands.Result> f = RUNNER.submit(() -> dx.execute(c, pkg));
        try {
            DeviceCommands.Result r = f.get(timeoutMs, TimeUnit.MILLISECONDS);
            return r == null ? new DeviceCommands.Result(false, "O Android não respondeu ao pedido.") : r;
        } catch (TimeoutException e) {
            f.cancel(true);
            return new DeviceCommands.Result(false, "O Android demorou demais para " + c.describe() + ", então parei de esperar. Confira se aconteceu antes de repetir.");
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            return new DeviceCommands.Result(false, "Cancelado.");
        } catch (ExecutionException e) {
            return new DeviceCommands.Result(false, "O Android recusou o pedido: " + tech.elonext.ai.util.Text.clip(String.valueOf(e.getCause().getMessage()), 120));
        }
    }

    /** Everything the owner can ask for: device commands first, then the built-in tools; {@code dx} may be null. */
    public static List<Entry> list(DeviceCommands.Executor dx, Collection<ToolSpec> builtin) {
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<Kind, Info> e : INFO.entrySet()) {
            if (e.getKey() == Kind.EXPLAIN) continue;
            Info i = e.getValue();
            String why = e.getKey() == Kind.PROFILE ? null : dx == null ? "O aplicativo não está ligado ao aparelho agora." : dx.unavailable(e.getKey());
            out.add(new Entry(i.spec, i.name, i.example, i.permission, why));
        }
        for (ToolSpec s : builtin) out.add(new Entry(s, s.description, BuiltinTools.example(s.id), "", null));
        return out;
    }
}
