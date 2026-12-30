package tech.elonext.ai.agent;

import tech.elonext.ai.core.EventBus;
import tech.elonext.ai.language.Entities;
import tech.elonext.ai.storage.Db;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Routines (objectives 46 and 48, T26): exact device commands the owner ties to a trigger, in words.
 *
 * <ul>
 *   <li>Time: "todo dia às 7h …", "de segunda a sexta às 7:30 …", "toda segunda às 8h30 …".</li>
 *   <li>Battery: "quando a bateria ficar abaixo de 20% …" (fires once on the way down, re-armed at +5 points or on
 *       the charger).</li>
 *   <li>Charger, Wi-Fi, Bluetooth audio, game: "quando eu ligar o carregador …", "quando conectar no wi-fi …",
 *       "quando conectar o fone bluetooth …", "quando eu abrir um jogo …". Each fires on the change, not on the
 *       state; the first reading after start only sets the state, so a headset already connected does not fire.</li>
 *   <li>One app: "quando eu abrir o WhatsApp …", only with the usage access the owner granted in Android.</li>
 *   <li>The ELONEXT's own profile and facts: "quando entrar no modo gamer …", "quando o celular esquentar …".</li>
 *   <li>By hand: "cria a rotina estudo: …", then "roda a rotina estudo"; any routine also runs by its number.</li>
 *   <li>Place (objective 47, T64): "quando eu chegar em casa …", "quando eu sair do trabalho …", for places the owner
 *       named where he stood ("aqui é minha casa", "salva este lugar como trabalho"; radius {@link PlaceTrigger#RADIUS_M}
 *       m). Needs the owner's precise-location permission; without it the routine is kept paused. {@link PlaceTrigger}
 *       decides arrival and departure with hysteresis and a minimum interval.</li>
 * </ul>
 *
 * <p>A step can also be a notice ("me avisa", "me avisa que …"): it only shows text. Every firing leaves a row in
 * {@code routine_runs} with the date, the result and the reason.
 *
 * <p>Rules that do not change with learning: the steps are exact {@link DeviceCommands} commands (or an existing
 * procedure) checked when taught and again when run; calls and messages are refused; a routine fires at most once
 * every {@link #COOLDOWN_MS} and {@link #MAX_PER_DAY} times a day; only official Android signals are used (no SSID,
 * which needs location; place coordinates stay in the local database and are erased with the owner's data, never in
 * audit, events or the run history). A routine
 * never runs because of text from a model or a client app: only the owner's own words create one. Routines live in
 * {@code learned_skills} (kind {@code routine}), so they can be paused, rolled back and erased with the rest.
 */
public final class Routines {
    public static final String KIND = "owner_routine";
    public static final int MAX = 20;
    public static final long COOLDOWN_MS = 10 * 60_000L;
    public static final int MAX_PER_DAY = 12;

    public static final int MAX_HISTORY = 300;
    /** Battery state older than this is not compared with a new reading: the change may have happened hours ago. */
    static final long STATE_FRESH_MS = 45 * 60_000L;

    public enum Type { TIME, BATTERY_BELOW, CHARGER, WIFI, BLUETOOTH, GAME, BATTERY_ABOVE, HEADSET, APP, MODE, EVENT, MANUAL, PLACE }
    /** Places the owner named: {@code key} is the name, {@code payload} "lat,lon,radius". Not in backups. */
    public static final String PLACE_KIND = "owner_place";
    public static final int MAX_PLACES = 10;

    /** Internal facts a routine may use: key → {words when on, words when off}. */
    static final Map<String, String[]> FACTS = new LinkedHashMap<>();
    static {
        FACTS.put("heat", new String[]{"quando o celular esquentar", "quando o celular esfriar"});
        FACTS.put("boot", new String[]{"quando o celular ligar", null});
        FACTS.put("screen", new String[]{"quando a tela acender", "quando a tela apagar"});
        FACTS.put("saver", new String[]{"quando a economia de bateria ligar", "quando a economia de bateria desligar"});
        FACTS.put("online", new String[]{"quando a internet voltar", "quando a internet cair"});
    }

    /** What starts a routine. {@code on} is the edge (connected, plugged, started); {@code days} is Monday-first. */
    public static final class Trigger {
        public final Type type; public final int hour, minute, percent; public final boolean on; public final boolean[] days;
        /** APP: package; MODE: profile name; EVENT: a key of {@link #FACTS}; MANUAL: the routine's name; PLACE: the place's name. */
        public final String arg;
        /** APP: the label the owner sees. */
        public final String label;
        Trigger(Type type, int hour, int minute, int percent, boolean on, boolean[] days) { this(type, hour, minute, percent, on, days, null, null); }
        Trigger(Type type, String arg, String label, boolean on) { this(type, 0, 0, 0, on, null, arg, label); }
        private Trigger(Type type, int hour, int minute, int percent, boolean on, boolean[] days, String arg, String label) {
            this.arg = arg; this.label = label;
            this.type = type; this.hour = hour; this.minute = minute; this.percent = percent; this.on = on; this.days = days;
        }

        String spec() {
            switch (type) {
                case TIME: { StringBuilder d = new StringBuilder(); for (boolean b : days) d.append(b ? '1' : '0'); return String.format(Locale.ROOT, "time:%02d:%02d:%s", hour, minute, d); }
                case BATTERY_BELOW: return "battery:" + percent;
                case BATTERY_ABOVE: return "battery_above:" + percent;
                case MANUAL: return "manual:" + arg;
                case APP: return "app:" + (on ? "on" : "off") + ":" + arg + ":" + label;
                case MODE: case EVENT: case PLACE: return type.name().toLowerCase(Locale.ROOT) + ":" + (on ? "on" : "off") + ":" + arg;
                default: return type.name().toLowerCase(Locale.ROOT) + ":" + (on ? "on" : "off");
            }
        }

        static Trigger parseSpec(String s) {
            String[] p = s.split(":", 4);
            switch (p[0]) {
                case "time": {
                    boolean[] d = new boolean[7];
                    for (int i = 0; i < 7; i++) d[i] = p[3].charAt(i) == '1';
                    return new Trigger(Type.TIME, Integer.parseInt(p[1]), Integer.parseInt(p[2]), 0, true, d);
                }
                case "battery": return new Trigger(Type.BATTERY_BELOW, 0, 0, Integer.parseInt(p[1]), true, null);
                case "battery_above": return new Trigger(Type.BATTERY_ABOVE, 0, 0, Integer.parseInt(p[1]), true, null);
                case "manual": return new Trigger(Type.MANUAL, p[1], null, true);
                default: return new Trigger(Type.valueOf(p[0].toUpperCase(Locale.ROOT)), p.length > 2 ? p[2] : null, p.length > 3 ? p[3] : null, "on".equals(p[1]));
            }
        }

        /** "todo dia às 07:00", "quando a bateria ficar abaixo de 20%", … */
        public String describe() {
            switch (type) {
                case TIME: return days(days) + " às " + String.format(Locale.ROOT, "%02d:%02d", hour, minute);
                case BATTERY_BELOW: return "quando a bateria ficar abaixo de " + percent + "%";
                case BATTERY_ABOVE: return percent >= 100 ? "quando a bateria estiver cheia" : "quando a bateria chegar a " + percent + "%";
                case HEADSET: return on ? "quando conectar um fone" : "quando tirar o fone";
                case APP: return (on ? "quando abrir " : "quando sair de ") + label;
                case MODE: return (on ? "quando entrar no modo " : "quando sair do modo ") + modeLabel(arg);
                case EVENT: return FACTS.containsKey(arg) ? FACTS.get(arg)[on ? 0 : 1] : "num fato que esta versão não conhece";
                case MANUAL: return "quando você pedir \"" + arg + "\"";
                case PLACE: return on ? "quando chegar " + at(arg, true) : "quando sair " + at(arg, false);
                case CHARGER: return on ? "quando o carregador for ligado" : "quando o carregador for tirado";
                case WIFI: return on ? "quando conectar a um Wi-Fi" : "quando sair do Wi-Fi";
                case BLUETOOTH: return on ? "quando conectar um fone Bluetooth" : "quando desconectar o fone Bluetooth";
                default: return on ? "quando um jogo for aberto" : "quando sair do jogo";
            }
        }

        /** How far this trigger reaches when the ELONEXT is closed; said when the routine is created. */
        public String limits() {
            switch (type) {
                case TIME: case MANUAL: case EVENT: if (type != Type.EVENT || "boot".equals(arg)) return null; break;
                case BATTERY_BELOW: case BATTERY_ABOVE: case CHARGER: return "Com o ELONEXT fechado, o Android pode levar alguns minutos para me avisar.";
                case MODE: if (!"GAMER".equals(arg)) return null; break;
                case PLACE: return "Por lugar, só disparo com a escuta do ELONEXT ligada e uma tela dele aberta: com o ELONEXT fechado ou a tela desligada, o Android não me dá a sua posição, porque eu não peço localização em segundo plano.";
                default: break;
            }
            return "Esse gatilho só funciona com o assistente ligado: com o ELONEXT fechado, eu não fico sabendo.";
        }

        /** "em casa" / "de casa", "na escola" / "da escola", "no trabalho" / "do trabalho". */
        static String at(String place, boolean in) {
            if ("casa".equals(place)) return in ? "em casa" : "de casa";
            boolean fem = place.endsWith("a") && !place.endsWith("ia") || place.equals("academia") || place.equals("padaria") || place.equals("faculdade");
            return (in ? (fem ? "na " : "no ") : (fem ? "da " : "do ")) + place;
        }

        private static String modeLabel(String m) {
            for (String w : new String[]{"trabalho", "descanso", "economia", "gamer", "automatico", "avancado", "inteligente"}) {
                DeviceCommands.Command c = DeviceCommands.parse("modo " + w);
                if (c != null && m.equals(c.arg("profile"))) return c.arg("label");
            }
            return m.toLowerCase(Locale.ROOT);
        }

        private static String days(boolean[] d) {
            int n = 0; for (boolean b : d) if (b) n++;
            if (n == 7) return "todo dia";
            if (n == 5 && d[0] && d[1] && d[2] && d[3] && d[4]) return "de segunda a sexta";
            if (n == 2 && d[5] && d[6]) return "no fim de semana";
            String[] names = {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"};
            List<String> out = new ArrayList<>();
            for (int i = 0; i < 7; i++) if (d[i]) out.add(names[i]);
            return (n == 1 ? (d[5] || d[6] ? "todo " : "toda ") : "") + String.join(", ", out);
        }
    }

    /** True when a stored trigger is one this version can write itself (used on imported files). */
    static boolean validSpec(String s) {
        try {
            Trigger t = Trigger.parseSpec(s);
            if (t.type == Type.TIME && (t.hour > 23 || t.hour < 0 || t.minute > 59 || t.minute < 0 || !s.matches(".*1.*"))) return false;
            if ((t.type == Type.BATTERY_BELOW || t.type == Type.BATTERY_ABOVE) && (t.percent < 5 || t.percent > 100)) return false;
            if (t.type == Type.EVENT && !FACTS.containsKey(t.arg)) return false;
            if (t.type == Type.MODE && !Arrays.asList("WORK", "REST", "ECONOMIC", "GAMER", "AUTO", "ADVANCED", "SMART").contains(t.arg)) return false;
            if (t.type == Type.PLACE && (t.arg == null || !t.arg.matches("[a-z0-9][a-z0-9 ]{1,29}"))) return false;
            if (t.type == Type.MANUAL && !t.arg.matches("[a-z][a-z0-9 ]{0,59}") || t.type == Type.APP && (t.label == null || !t.arg.matches("[A-Za-z0-9_.]{3,120}") || t.label.length() > 60)) return false;
            return t.spec().equals(s);
        } catch (RuntimeException e) { return false; }
    }

    public static final class Routine {
        public final long id; public final Trigger trigger; public final List<String> steps; public final String procedure;
        public final boolean active; public final long uses;
        Routine(long id, Trigger t, List<String> steps, String procedure, boolean active, long uses) {
            this.id = id; this.trigger = t; this.steps = Collections.unmodifiableList(steps); this.procedure = procedure; this.active = active; this.uses = uses;
        }
        /** "todo dia às 07:00 → abrir spotify; silenciar o som" */
        public String describe() {
            StringBuilder b = new StringBuilder(trigger.describe()).append(": ");
            if (procedure != null) return b.append("rodar o procedimento \"").append(procedure).append('"').toString();
            for (int i = 0; i < steps.size(); i++) {
                DeviceCommands.Command c = DeviceCommands.parse(steps.get(i));
                b.append(i == 0 ? "" : "; ").append(isNotice(steps.get(i)) ? describeNotice(steps.get(i)) : c == null ? steps.get(i) : c.describe());
            }
            return b.toString();
        }
    }

    /** Outcome of teaching: a stored routine or the reason it was refused (always said to the owner). */
    public static final class Taught {
        public final Routine routine; public final String refusal;
        Taught(Routine r, String refusal) { routine = r; this.refusal = refusal; }
        /** True when a place routine was stored paused because location is not granted. */
        public boolean waitingPermission;
        /** Asked twice: this same routine was already there and nothing was created. */
        public boolean already;
    }

    private final Db db;
    private final LongSupplier clock;
    private final Procedures procedures;
    /** Edge state from the bus; in memory only (a restart re-learns it from the next sticky event). */
    private int battery = -1; private Boolean charging;
    private long batteryAt;
    private final Map<String, Boolean> edges = new HashMap<>();
    private String mode, foreground;
    private final Set<Long> batteryArmed = new HashSet<>();
    private boolean restored;
    /** Whether the charger that is on now was already counted as a change (a first reading alone does not tell). */
    private boolean plugCounted;
    private volatile Function<String, String[]> appFinder = name -> null;
    private volatile BooleanSupplier usageAccess = () -> true;
    private final Map<Long, Long> lastFired = new HashMap<>();
    private final Map<Long, int[]> perDay = new HashMap<>();
    private final PlaceTrigger placeState = new PlaceTrigger();

    public Routines(Db db, LongSupplier clock, Procedures procedures) { this.db = db; this.clock = clock; this.procedures = procedures; }

    /** Finds an installed app by the name the owner said: {package, label}, or null. */
    public void setAppFinder(Function<String, String[]> f) { appFinder = f; }
    /** Whether the owner granted Android's usage access, needed by "quando eu abrir o …". */
    public void setUsageAccess(BooleanSupplier s) { usageAccess = s; }

    // ------------------------------------------------------------------ notices ("me avisa que …")

    static final String NOTICE = "aviso:";
    private static final String TELL = "(?:me )?(?:avisa|avise|avisar|notifica|notifique|alerta|alerte)(?: me)?(?: aqui)?";
    private static final Pattern NOTICE_BARE = Pattern.compile("^" + TELL + "$");
    private static final Pattern NOTICE_TEXT = Pattern.compile("^" + TELL + "(?: que| com a mensagem| dizendo(?: que)?| para| pra| de| do| da) (.{2,120})$");

    /** A step that only shows the owner a text; it never touches the phone. */
    public static boolean isNotice(String step) { return step.startsWith(NOTICE); }

    /** The words of a notice, or the trigger itself when the owner gave none. */
    public static String noticeText(String step, String trigger) {
        String t = step.substring(NOTICE.length()).trim();
        return t.isEmpty() ? "Você pediu para avisar " + trigger + "." : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    static String describeNotice(String step) { return step.length() == NOTICE.length() ? "avisar você" : "avisar \"" + step.substring(NOTICE.length()) + "\""; }

    /** Exact device commands and notices, in order; null when some words are neither. A notice with words takes the rest. */
    static List<String> steps(String[] w, int from, Predicate<DeviceCommands.Command> usable, String spoken) {
        if (from >= w.length) return new ArrayList<>();
        String left = Procedures.LEAD.matcher(String.join(" ", Arrays.copyOfRange(w, from, w.length)).replaceFirst("^[, ]+", "")).replaceFirst("").trim();
        Matcher t = NOTICE_TEXT.matcher(left);
        if (t.matches()) return new ArrayList<>(Collections.singletonList(NOTICE + accented(t.group(1).trim(), spoken)));
        for (int to = from + 1; to <= w.length; to++) {
            String piece = Procedures.LEAD.matcher(String.join(" ", Arrays.copyOfRange(w, from, to))).replaceFirst("").replaceAll("^[, ]+|[, ]+$", "");
            if (piece.isEmpty()) continue;
            boolean notice = NOTICE_BARE.matcher(piece).matches();
            if (notice && to < w.length && (w[to].equals("me") || w[to].equals("aqui"))) continue;
            DeviceCommands.Command c = notice ? null : DeviceCommands.parse(piece);
            if (!notice && (c == null || !usable.test(c))) continue;
            List<String> rest = steps(w, to, usable, spoken);
            if (rest != null) { rest.add(0, notice ? NOTICE : piece); return rest.size() > Procedures.MAX_STEPS ? null : rest; }
        }
        return null;
    }

    /** The same last words as the owner wrote them, with accents, when they can be found. */
    private static String accented(String folded, String spoken) {
        if (spoken == null) return folded;
        String[] w = spoken.trim().split("\\s+");
        int n = folded.split(" ").length;
        for (int k = Math.max(0, w.length - n - 1); k < w.length; k++) {
            String tail = String.join(" ", Arrays.copyOfRange(w, k, w.length));
            if (tech.elonext.ai.util.Text.fold(tail).equals(folded)) return tail.replaceAll("[.\\s]+$", "");
        }
        return folded;
    }

    // ------------------------------------------------------------------ parsing the owner's words

    private static final String WHEN = "(?:quando|sempre que|toda vez que|assim que|na hora que)";

    private static final String HOUR = "(?:as|a|ao|pelas) (\\d{1,2})(?:(?::|h)(\\d{2})|h| horas?)?(?: da (manha|tarde|noite))?";
    private static final Pattern TIME = Pattern.compile("^(?:(todo dia|todos os dias|diariamente)|de segunda a sexta|nos dias (?:uteis|de semana)|(?:no|nos|todo|todos os) (?:fim|fins) de semana|(?:toda|todo|todas as|todos os) (segunda|terca|quarta|quinta|sexta|sabado|domingo)s?(?:[- ]feiras?)?) " + HOUR + "(?:,)? (.+)$");
    private static final Pattern BATTERY = Pattern.compile("^(?:se|" + WHEN + ") (?:a |minha |a minha )?bateria (?:do celular |do aparelho )?(?:ficar|estiver|chegar|cair|baixar|for|tiver|descer|passar)(?: com| para| pra| a| em)? (?:abaixo|menos|embaixo|menor)(?: d[eo]| que| do que)? ?(\\d{1,3}) ?(?:%|porcento|por cento)?(?:,)? (.+)$");
    private static final Pattern BATTERY_UP = Pattern.compile("^(?:se|" + WHEN + ") (?:a |minha |a minha )?bateria (?:do celular |do aparelho )?(?:ficar|estiver|chegar|subir|for|tiver|passar)(?: com| para| pra| a| em)?(?: (?:acima|mais|maior))?(?: d[eo]| que| do que)? ?(\\d{1,3}) ?(?:%|porcento|por cento)?(?:,)? (.+)$");
    private static final Pattern BATTERY_AT = Pattern.compile("^(?:se|" + WHEN + ") (?:a |minha |a minha )?bateria (?:do celular |do aparelho )?(chegar|cair|baixar|descer|estiver|ficar)(?: em| a| ao| aos| nos| com| para| pra)? (\\d{1,3}) ?(?:%|porcento|por cento)?(?:,)? (.+)$");
    private static final Pattern BATTERY_FULL = Pattern.compile("^(?:se|" + WHEN + ") (?:a |minha |a minha )?(?:bateria|celular|o celular) (?:do celular )?(?:estiver cheia|ficar cheia|encher|completar(?: a carga)?|estiver carregad[oa]|terminar de carregar|acabar de carregar|carregar (?:toda|completa|por completo|tudo))(?:,)? (.+)$");
    private static final Pattern CHARGER = Pattern.compile("^" + WHEN + " (?:eu )?(ligar|conectar|colocar|botar|plugar|por|tirar|desligar|desconectar|remover)(?: (?:o|no|do))? (?:carregador|celular (?:no|do) carregador|celular (?:na|da) tomada|celular (?:para|pra) carregar|(?:para|pra) carregar|(?:na|da) tomada|cabo(?: do carregador)?)(?:,)? (.+)$");
    private static final Pattern CHARGER2 = Pattern.compile("^" + WHEN + " o? ?(?:celular|carregador|aparelho) (comecar a carregar|estiver carregando|for conectado|for ligado|conectar|ligar na tomada|parar de carregar|for desconectado|for tirado|sair da tomada|desconectar)(?:,)? (.+)$");
    private static final Pattern WIFI = Pattern.compile("^" + WHEN + " (?:eu )?(?:o celular )?(conectar|ligar|entrar|sair|desconectar|desligar|perder)(?: (?:o|no|do|ao|a|em|um))? (?:wi-?fi|wifi|wi fi|rede wi-?fi)(?:,)? (.+)$");
    private static final Pattern BT = Pattern.compile("^" + WHEN + " (?:eu )?(conectar|ligar|parear|colocar|botar|plugar|desconectar|desligar|tirar|remover)(?: (?:o|um|meu|no|do))? (fone(?: de ouvido)?(?: bluetooth)?|bluetooth|headset(?: bluetooth)?|caixa de som(?: bluetooth)?)(?:,)? (.+)$");
    private static final Pattern BT2 = Pattern.compile("^" + WHEN + " (?:o |a |meu |minha )?(fone(?: de ouvido)?(?: bluetooth)?|bluetooth|headset|caixa de som(?: bluetooth)?) (conectar|for conectad[oa]|ligar|desconectar|for desconectad[oa]|desligar|sair)(?:,)? (.+)$");
    private static final Pattern MODE = Pattern.compile("^" + WHEN + " (?:eu |o elonext |voce )?(entrar|ativar|ligar|mudar|colocar|passar|for|sair|desativar|desligar)(?: (?:o|no|em|do|de|para o|para|pro|pra))? (?:modo|perfil) (trabalho|descanso|economia|economico|gamer|jogo|automatico|inteligente|avancado)(?:,)? (.+)$");
    private static final Pattern MODE2 = Pattern.compile("^" + WHEN + " o (?:modo|perfil) (trabalho|descanso|economia|economico|gamer|jogo|automatico|inteligente|avancado) (ligar|ativar|comecar|for ativado|for ligado|entrar|estiver ligado|estiver ativo|desligar|acabar|terminar|sair|for desativado|for desligado)(?:,)? (.+)$");
    private static final Object[][] FACT_PATTERNS = {
        {"heat", true, Pattern.compile("^" + WHEN + " (?:o |meu )?(?:celular|aparelho|telefone) (?:esquentar|ficar quente|estiver quente|esquentar demais|ficar muito quente)(?:,)? (.+)$")},
        {"heat", false, Pattern.compile("^" + WHEN + " (?:o |meu )?(?:celular|aparelho|telefone) (?:esfriar|parar de esquentar)(?:,)? (.+)$")},
        {"boot", true, Pattern.compile("^" + WHEN + " (?:eu )?(?:o |meu )?(?:(?:celular|aparelho|telefone) (?:ligar|reiniciar|iniciar)|(?:ligar|reiniciar) o (?:celular|aparelho|telefone))(?:,)? (.+)$")},
        {"screen", true, Pattern.compile("^" + WHEN + " (?:eu )?(?:a tela (?:ligar|acender)|(?:ligar|acender) a tela)(?:,)? (.+)$")},
        {"screen", false, Pattern.compile("^" + WHEN + " (?:eu )?(?:a tela (?:desligar|apagar)|(?:desligar|apagar) a tela)(?:,)? (.+)$")},
        {"saver", true, Pattern.compile("^" + WHEN + " (?:eu )?(?:a economia de (?:bateria|energia) (?:ligar|for ligada|ativar)|(?:ligar|ativar) a economia de (?:bateria|energia))(?:,)? (.+)$")},
        {"saver", false, Pattern.compile("^" + WHEN + " (?:eu )?(?:a economia de (?:bateria|energia) (?:desligar|for desligada|desativar)|(?:desligar|desativar) a economia de (?:bateria|energia))(?:,)? (.+)$")},
        {"online", false, Pattern.compile("^" + WHEN + " (?:eu )?(?:a internet cair|ficar sem internet|perder a internet)(?:,)? (.+)$")},
        {"online", true, Pattern.compile("^" + WHEN + " (?:eu )?(?:a internet voltar|tiver internet|a internet conectar)(?:,)? (.+)$")},
    };
    private static final Pattern APP = Pattern.compile("^" + WHEN + " (?:eu )?(abrir|entrar n[oa]|iniciar|sair d[oae]|fechar)(?: o| a)?(?: (?:app|aplicativo))?(?: d[oa])? (.+)$");
    private static final Pattern MANUAL = Pattern.compile("^(?:cria|crie|criar|faz|faca|monta|monte|grava|grave|salva|salve)(?: uma| a| minha)? rotina(?: manual)?(?: chamada| de nome| com o nome)? (.+)$");
    private static final Pattern RUN = Pattern.compile("^(?:roda|rode|rodar|executa|execute|executar|inicia|inicie|faz|faca|dispara|dispare|comeca|comece)(?: a| minha| a minha)? rotina (?:de |do |da )?(.{1,30}?)(?: agora| por favor)?$");
    private static final Pattern EDIT = Pattern.compile("^(?:muda|mude|mudar|altera|altere|alterar|edita|edite|editar|troca|troque|corrige|corrija|atualiza|atualize)(?: o horario da| a hora da| o gatilho da| os passos da| a acao da| a)? rotina (\\d{1,2})(?: para que| para| pra| por)?(?:,|:)? (.+)$");
    private static final Pattern HISTORY = Pattern.compile("^(?:(?:mostra|mostre|abre|ver|veja|qual|quero ver)(?: e)?(?: o)? )?historico (?:das |de |da )?(?:minhas )?rotinas?(?: (\\d{1,2}))?$|^(?:o )?que (?:as |minhas |as minhas )?rotinas (?:fizeram|rodaram|executaram)(?: hoje| ontem)?$|^quais rotinas (?:rodaram|dispararam)(?: hoje| ontem)?$|^(?:a )?rotina (\\d{1,2}) (?:ja )?(?:rodou|funcionou|disparou)$|^por ?que a rotina (\\d{1,2}) nao (?:rodou|funcionou|disparou|executou)$");
    private static final Pattern GAME = Pattern.compile("^" + WHEN + " (?:eu )?(abrir|comecar a jogar|entrar em|iniciar|sair d[eo]|fechar)(?: um| o)? (?:jogo|game|ff|free fire)(?:,)? (.+)$");
    private static final Pattern PLACE = Pattern.compile("^" + WHEN + " (?:eu )?(chegar|sair|estiver)(?: (?:em|de|no|na|do|da|ao|a|pra|pro|para))(?: (?:o|a|minha|meu))? (.+)$");
    /** Words that are places even before the owner saved them, so a sentence about them is asked about, not ignored. */
    private static final Set<String> PLACE_WORDS = new HashSet<>(Arrays.asList("casa", "trabalho", "escola", "faculdade", "academia", "escritorio", "igreja", "mercado"));
    private static final String NAME = "((?:minha |meu |a |o )?[a-z0-9][a-z0-9 ]{1,29})";
    private static final Pattern SAVE_PLACE = Pattern.compile("^(?:aqui (?:e|eh|fica) (?:a |o )?(?:minha|meu) ([a-z0-9][a-z0-9 ]{1,29})"
        + "|(?:salva|salve|salvar|guarda|guarde|guardar|grava|grave|gravar|marca|marque|marcar) (?:este|esse|o|meu) (?:lugar|local)(?: atual| aqui)? como " + NAME + ")$");
    private static final Pattern FORGET_PLACE = Pattern.compile("^(?:esquece|esqueca|apaga|apague|remove|remova) o (?:lugar|local) " + NAME + "$");
    private static final Pattern LIST_PLACES = Pattern.compile("^(?:quais|que) (?:sao )?(?:os )?(?:meus )?lugares(?: (?:salvos|guardados))?$");
    private static final Pattern LIST = Pattern.compile("^(?:(?:quais|que) (?:sao )?(?:as )?(?:minhas )?rotinas(?: (?:voce|vc) (?:tem|conhece|guardou))?|(?:liste|lista|listar|mostre|mostra|mostrar)(?: as)?(?: minhas)? rotinas)$");
    private static final Pattern MANAGE = Pattern.compile("^(pausa|pause|pausar|desativa|desative|desativar|ativa|ative|ativar|retoma|retome|reativa|esquece|esqueca|apaga|apague|apagar|remove|remova|deleta|delete|cancela|cancele|cancelar|exclui|exclua|excluir)(?: a)? rotina (\\d{1,2})$");
    private static final Pattern RUN_PROC = Pattern.compile("^(?:(?:roda|rode|rodar|faz|faca|executa|execute|ativa|ative|inicia|inicie)(?: o)?(?: procedimento)? )?(.{2,60})$");

    public static boolean isList(String norm) { return LIST.matcher(norm).matches(); }
    public static boolean isListPlaces(String norm) { return LIST_PLACES.matcher(norm).matches(); }

    /** "aqui é minha casa", "salva este lugar como trabalho" → "casa", "trabalho"; null otherwise. */
    public static String savePlacePhrase(String norm) {
        Matcher m = SAVE_PLACE.matcher(norm);
        if (!m.matches()) return null;
        return placeName(m.group(1) != null ? m.group(1) : m.group(2));
    }

    /** "esquece o lugar trabalho" → "trabalho"; null otherwise. */
    public static String forgetPlacePhrase(String norm) {
        Matcher m = FORGET_PLACE.matcher(norm);
        return m.matches() ? placeName(m.group(1)) : null;
    }

    private static String placeName(String s) {
        String n = s.trim().replaceFirst("^(?:minha|meu|a|o) ", "").replaceAll(" +", " ");
        return n.length() < 2 || n.split(" ").length > 3 ? null : n;
    }

    /** "pausa a rotina 2" → {"pause", "2"}; null otherwise. Kinds: pause, resume, forget. */
    public static String[] manage(String norm) {
        Matcher m = MANAGE.matcher(norm);
        if (!m.matches()) return null;
        String v = m.group(1);
        String kind = v.startsWith("paus") || v.startsWith("desativ") ? "pause" : v.startsWith("ativ") || v.startsWith("reativ") || v.startsWith("retom") ? "resume" : "forget";
        return new String[]{kind, m.group(2)};
    }

    /** The routine named or numbered in "roda a rotina estudo", as the owner said it; null when it is not that request. */
    public static String runName(String norm) { Matcher m = RUN.matcher(norm); return m.matches() ? m.group(1).trim() : null; }

    /** {number, new words} of "muda a rotina 2 para …"; null otherwise. */
    public static String[] edit(String norm) { Matcher m = EDIT.matcher(norm); return m.matches() ? new String[]{m.group(1), m.group(2).trim()} : null; }

    /** The routine number asked about in a history question, 0 for all of them, -1 when it is not such a question. */
    public static int historyOf(String norm) {
        Matcher m = HISTORY.matcher(norm);
        if (!m.matches()) return -1;
        for (int g = 1; g <= 3; g++) if (m.group(g) != null) return Integer.parseInt(m.group(g));
        return 0;
    }

    /** By its number in the list or by the name of a routine started by hand. */
    public Routine named(String said) {
        if (said.matches("\\d{1,2}")) return byNumber(Integer.parseInt(said));
        for (Routine r : list()) if (r.trigger.type == Type.MANUAL && r.trigger.arg.equals(said)) return r;
        return null;
    }

    private Object[] app(String verb, String words) {
        String[] w = words.split(" ");
        for (int k = Math.min(5, w.length - 1); k > 0; k--) {
            String name = String.join(" ", Arrays.copyOf(w, k)).replaceAll(",$", "");
            String[] app = appFinder.apply(name);
            if (app == null) continue;
            if (!usageAccess.getAsBoolean())
                return new Object[]{null, "Para saber quando você abre " + app[1] + ", preciso do \"Acesso ao uso\", que só você pode ligar nas configurações do Android. Ligue para o ELONEXT e me peça de novo."};
            return new Object[]{new Trigger(Type.APP, app[0], app[1].replace(':', ' '), !(verb.startsWith("sair") || verb.equals("fechar"))), String.join(" ", Arrays.copyOfRange(w, k, w.length))};
        }
        return null;
    }

    private static Object[] mode(String word, boolean on, String rest) {
        DeviceCommands.Command c = DeviceCommands.parse("modo " + word);
        return c == null ? null : new Object[]{new Trigger(Type.MODE, c.arg("profile"), null, on), rest};
    }

    private static boolean leaving(String verb) { return !edge(Type.CHARGER, verb).on; }

    private static Object[] battery(Type t, String percent, String rest) {
        int p = Integer.parseInt(percent);
        if (t == Type.BATTERY_BELOW ? p < 5 || p > 95 : p < 10 || p > 100) return new Object[]{null, "Use um nível de bateria entre 5% e 95%."};
        return new Object[]{new Trigger(t, 0, 0, p, true, null), rest};
    }

    /** The trigger and the words after it, or null when the sentence does not start with a routine trigger. */
    Object[] trigger(String norm) {
        Matcher m = TIME.matcher(norm);
        if (m.matches()) {
            boolean[] d = new boolean[7];
            String head = norm.substring(0, m.start(3));
            if (m.group(1) != null) Arrays.fill(d, true);
            else if (head.startsWith("de segunda a sexta") || head.startsWith("nos dias")) Arrays.fill(d, 0, 5, true);
            else if (head.contains("fim de semana") || head.contains("fins de semana")) { d[5] = true; d[6] = true; }
            else d[Arrays.asList("segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo").indexOf(m.group(2))] = true;
            int h = Integer.parseInt(m.group(3)), min = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            String part = m.group(5);
            if (("tarde".equals(part) || "noite".equals(part)) && h < 12) h += 12;
            if (h > 23 || min > 59) return new Object[]{null, "Esse horário não existe: use de 0h a 23h59."};
            return new Object[]{new Trigger(Type.TIME, h, min, 0, true, d), m.group(6)};
        }
        if ((m = BATTERY.matcher(norm)).matches()) return battery(Type.BATTERY_BELOW, m.group(1), m.group(2));
        if ((m = BATTERY_AT.matcher(norm)).matches()) {   // "chegar em 20" goes down, "chegar em 80" goes up
            String v = m.group(1);
            boolean down = v.equals("cair") || v.equals("baixar") || v.equals("descer") || Integer.parseInt(m.group(2)) <= 50;
            return battery(down ? Type.BATTERY_BELOW : Type.BATTERY_ABOVE, m.group(2), m.group(3));
        }
        if ((m = BATTERY_UP.matcher(norm)).matches()) return battery(Type.BATTERY_ABOVE, m.group(1), m.group(2));
        if ((m = BATTERY_FULL.matcher(norm)).matches()) return battery(Type.BATTERY_ABOVE, "100", m.group(1));
        if ((m = CHARGER2.matcher(norm)).matches())
            return new Object[]{new Trigger(Type.CHARGER, 0, 0, 0, !m.group(1).matches("parar.*|.*(?:desconect|tirad|sair).*"), null), m.group(2)};
        m = CHARGER.matcher(norm);
        if (m.matches()) return new Object[]{edge(Type.CHARGER, m.group(1)), m.group(2)};
        m = WIFI.matcher(norm);
        if (m.matches()) return new Object[]{edge(Type.WIFI, m.group(1)), m.group(2)};
        m = BT.matcher(norm);
        if (m.matches()) return new Object[]{edge(headset(m.group(2)), m.group(1)), m.group(3)};
        if ((m = BT2.matcher(norm)).matches()) return new Object[]{new Trigger(headset(m.group(1)), 0, 0, 0, !m.group(2).matches(".*descon.*|desligar|sair"), null), m.group(3)};
        if ((m = MODE.matcher(norm)).matches()) return mode(m.group(2), !m.group(1).startsWith("desativ") && !leaving(m.group(1)), m.group(3));
        if ((m = MODE2.matcher(norm)).matches()) return mode(m.group(1), !m.group(2).matches("deslig.*|acabar|terminar|sair|for des.*"), m.group(3));
        for (Object[] f : FACT_PATTERNS)
            if ((m = ((Pattern) f[2]).matcher(norm)).matches()) return new Object[]{new Trigger(Type.EVENT, (String) f[0], null, (Boolean) f[1]), m.group(1)};
        m = GAME.matcher(norm);
        if (m.matches()) return new Object[]{edge(Type.GAME, m.group(1)), m.group(2)};
        Object[] place = place(norm, true);
        if (place != null) return place;
        if ((m = APP.matcher(norm)).matches()) { Object[] a = app(m.group(1), m.group(2)); if (a != null) return a; }
        return place(norm, false);
    }

    /**
     * A place trigger and the words after it. With {@code saved}, only a place the owner saved (longest name first);
     * otherwise the first word is asked about, for "chegar"/"estiver" or a word that is clearly a place, so "quando eu
     * sair do <app que não existe>" stays not a routine, as before.
     */
    private Object[] place(String norm, boolean saved) {
        Matcher m = PLACE.matcher(norm);
        if (!m.matches()) return null;
        boolean on = !m.group(1).startsWith("sai");
        String rest = m.group(2).trim();
        if (saved) {
            List<String> names = new ArrayList<>();
            for (PlaceTrigger.Place p : places()) names.add(p.name);
            Collections.sort(names, (a, b) -> b.length() - a.length());
            for (String n : names)
                if (rest.startsWith(n + " ") || rest.startsWith(n + ", "))
                    return new Object[]{new Trigger(Type.PLACE, n, null, on), rest.substring(n.length()).replaceFirst("^,? ", "")};
            return null;
        }
        int sp = rest.indexOf(' ');
        if (sp < 0) return null;
        String guess = rest.substring(0, sp).replace(",", "");
        if (!on && !PLACE_WORDS.contains(guess)) return null;
        return new Object[]{null, "Ainda não sei onde fica \"" + guess + "\". Quando estiver lá, diga \"aqui é " + ("casa".equals(guess) ? "minha casa" : "o meu " + guess)
            + "\" (vou pedir a permissão de localização do Android, se ainda não tiver) e depois repita a rotina."};
    }

    /** "fone bluetooth" means Bluetooth; "fone" alone means any headset, with or without a wire. */
    private static Type headset(String word) { return word.startsWith("fone") && !word.contains("bluetooth") || word.equals("headset") ? Type.HEADSET : Type.BLUETOOTH; }

    private static Trigger edge(Type t, String verb) {
        boolean off = verb.startsWith("tir") || verb.startsWith("deslig") || verb.startsWith("descon") || verb.startsWith("remov")
            || verb.startsWith("sai") || verb.startsWith("perd") || verb.startsWith("fech");
        return new Trigger(t, 0, 0, 0, !off, null);
    }

    /** What the words describe, before anything is stored. */
    private static final class Draft {
        Trigger trigger; List<String> steps; String procedure, refusal;
        Draft refuse(String why) { refusal = why; return this; }
    }

    private static final Pattern MIDDLE = Pattern.compile(" (?=(?:quando|sempre que|toda vez que|assim que|todo dia|todos os dias|de segunda a sexta|toda (?:segunda|terca|quarta|quinta|sexta)|no fim de semana) )");

    /** Spoken numbers as digits; "por cento" first, or its "cento" would read as 100. */
    private static String digits(String words) { return Entities.digits(words.replace(" por cento", " %")); }

    private Draft parse(String words, String spoken, Predicate<DeviceCommands.Command> usable) {
        String norm = digits(words);
        String named = null;
        Matcher mm = MANUAL.matcher(norm);
        if (mm.matches()) { named = mm.group(1).replaceFirst("^(?:para|pra|que|:) ", ""); norm = named; }
        Object[] t = trigger(norm);
        Draft d = new Draft();
        if (t == null) {   // "me avisa quando a bateria ficar abaixo de 20": the condition after the action
            Matcher mid = MIDDLE.matcher(norm);
            while (t == null && mid.find()) {
                String action = norm.substring(0, mid.start()).trim(), when = norm.substring(mid.end()).trim();
                List<String> st = steps(action.split(" +"), 0, usable, null);
                if (st == null) continue;
                Object[] back = trigger(when + " " + action);
                if (back == null || back[0] != null && !action.equals(back[1])) continue;
                // "me avisa todo dia às 8h …" is a reminder, not a routine.
                if (back[0] != null && ((Trigger) back[0]).type == Type.TIME && isNotice(st.get(0))) continue;
                t = back;
            }
        }
        if (t == null && named != null) {   // "cria a rotina estudo: silencia o som": the shortest name whose rest is steps
            String[] w = named.split(" +");
            for (int k = 1; k < Math.min(5, w.length); k++) {
                List<String> st = steps(w, k, usable, spoken);
                if (st == null) continue;
                String name = String.join(" ", Arrays.copyOf(w, k)).replaceAll("[:,]+$", "");
                if (named(name) != null) return d.refuse("Você já tem uma rotina chamada \"" + name + "\". Escolha outro nome ou apague a antiga.");
                if (name.matches("\\d+")) return d.refuse("O nome da rotina não pode ser só um número.");
                d.trigger = new Trigger(Type.MANUAL, name, null, true);
                t = new Object[]{d.trigger, String.join(" ", Arrays.copyOfRange(w, k, w.length))};
                break;
            }
            if (t == null) return d.refuse("Diga quando a rotina roda e o que ela faz. Por exemplo: \"quando eu conectar o carregador, muda para o modo descanso\", ou \"cria a rotina estudo: silencia o som e coloca um timer de 25 minutos\".");
        }
        if (t == null) return null;
        if (t[0] == null) return d.refuse((String) t[1]);
        d.trigger = (Trigger) t[0];
        return action(d, ((String) t[1]).trim(), spoken, usable);
    }

    /** Fills in what the routine does: a known procedure, or exact commands and notices. */
    private Draft action(Draft d, String rest, String spoken, Predicate<DeviceCommands.Command> usable) {
        Matcher pm = RUN_PROC.matcher(rest);
        if (pm.matches() && procedures.find(pm.group(1)) != null) d.procedure = pm.group(1);
        else if (procedures.find(rest) != null) d.procedure = rest;
        d.steps = d.procedure != null ? new ArrayList<>(procedures.find(d.procedure).steps) : steps(rest.split(" +"), 0, usable, spoken);
        if (d.steps == null || d.steps.isEmpty())
            return d.refuse("Entendi o gatilho (" + d.trigger.describe() + "), mas não reconheci todos os passos como comandos do aparelho. Diga, por exemplo: \"todo dia às 7h abre o Spotify e coloca um timer de 10 minutos\".");
        for (String s : d.steps) {
            if (isNotice(s)) continue;
            DeviceCommands.Command c = DeviceCommands.parse(s);
            if (c == null) return d.refuse("\"" + s + "\" não é um comando do aparelho que eu reconheça.");
            if (c.sensitive) return d.refuse("Ligar ou mandar mensagem não entra em rotina: isso eu só faço na hora, com a sua confirmação.");
        }
        return d;
    }

    /**
     * Teaches a routine from the owner's normalized words; null when the sentence is not a routine.
     * @param usable whether a parsed step can run here (the app to open is installed)
     */
    public Taught teach(String norm, String source, Predicate<DeviceCommands.Command> usable) { return teach(norm, null, source, usable); }

    /** @param spoken the same sentence as written, so a notice keeps its accents; may be null. */
    public Taught teach(String norm, String spoken, String source, Predicate<DeviceCommands.Command> usable) { return teach(norm, spoken, source, usable, false); }

    /**
     * As above; a place routine taught while {@code placeAllowed} is false is stored paused and marked as waiting for
     * the permission ({@link Taught#waitingPermission}), so granting it later turns it on.
     */
    public Taught teach(String norm, String spoken, String source, Predicate<DeviceCommands.Command> usable, boolean placeAllowed) {
        Draft d = parse(norm, spoken, usable);
        if (d == null) return null;
        if (d.refusal != null) return new Taught(null, d.refusal);
        Db.Row there = db.first("SELECT id FROM learned_skills WHERE kind = ? AND key = ? AND payload = ? AND status = 'active'", KIND, d.trigger.spec(), payload(d));
        if (there != null) { Taught out = new Taught(byId(there.num("id")), null); out.already = true; return out; }
        if (count() >= MAX) return new Taught(null, "Já guardei " + MAX + " rotinas. Apague alguma antes (\"apaga a rotina 1\").");
        boolean wait = d.trigger.type == Type.PLACE && !placeAllowed;
        long id = db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)",
            KIND, d.trigger.spec(), payload(d), wait ? "paused" : "active", source, clock.getAsLong(), 1.0);
        if (wait) db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", WAIT + id, "1", clock.getAsLong());
        Taught out = new Taught(byId(id), null);
        out.waitingPermission = wait;
        return out;
    }

    private static final String WAIT = "routine_place_wait_";

    // ------------------------------------------------------------------ places

    /** "em casa", "no trabalho": how a reply says arriving at a place. */
    public static String where(String place) { return Trigger.at(place, true); }

    /** Saves or moves a place to these coordinates; false when the limit is reached or the fix is invalid. */
    public boolean savePlace(String name, double lat, double lon) {
        if (!PlaceTrigger.valid(lat, lon)) return false;
        String payload = String.format(Locale.ROOT, "%.6f,%.6f,%.0f", lat, lon, PlaceTrigger.RADIUS_M);
        if (db.update("UPDATE learned_skills SET payload = ? WHERE kind = ? AND key = ?", payload, PLACE_KIND, name) > 0) { placeState.reset(); return true; }
        if (places().size() >= MAX_PLACES) return false;
        db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)",
            PLACE_KIND, name, payload, "active", "usuário", clock.getAsLong(), 1.0);
        return true;
    }

    /** Erases a place for good (the row, not a soft delete, so the coordinates are gone). */
    public boolean forgetPlace(String name) {
        boolean ok = db.update("DELETE FROM learned_skills WHERE kind = ? AND key = ?", PLACE_KIND, name) > 0;
        if (ok) placeState.reset();
        return ok;
    }

    public List<PlaceTrigger.Place> places() {
        List<PlaceTrigger.Place> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT key, payload FROM learned_skills WHERE kind = ? ORDER BY id", PLACE_KIND)) {
            String[] p = r.str("payload").split(",");
            try { out.add(new PlaceTrigger.Place(r.str("key"), Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]))); }
            catch (RuntimeException ignored) { /* a damaged row is skipped, never guessed */ }
        }
        return out;
    }

    /** Whether any active routine waits for a place: the app listens for location only then. */
    public boolean hasActivePlaceRoutine() {
        for (Routine r : active()) if (r.trigger.type == Type.PLACE) return true;
        return false;
    }

    /** After the owner grants location: turns on the place routines that were paused waiting for it; returns how many. */
    public int resumeWaitingForPermission() {
        int n = 0;
        for (Db.Row r : db.query("SELECT key FROM settings WHERE key LIKE ?", WAIT + "%")) {
            long id = Long.parseLong(r.str("key").substring(WAIT.length()));
            if (db.update("UPDATE learned_skills SET status = 'active' WHERE kind = ? AND id = ? AND status = 'paused'", KIND, id) > 0) n++;
            db.exec("DELETE FROM settings WHERE key = ?", r.str("key"));
        }
        return n;
    }

    /** Whether this routine is paused only because location was not granted. */
    public boolean waitingForPermission(long id) { return db.first("SELECT value FROM settings WHERE key = ?", WAIT + id) != null; }

    /** Forgets the in-memory inside/outside state (after erasing the owner's data). */
    public void resetPlaceState() { placeState.reset(); }


    private static String payload(Draft d) { return d.procedure != null ? "proc:" + d.procedure : String.join("\n", d.steps); }

    /**
     * Changes a stored routine: a whole new sentence, only the time or trigger ("para todo dia às 8h", "para 8h30"), or
     * only what it does ("para abre o Spotify"). Checked by the same rules as a new one; nothing changes on refusal.
     */
    public Taught change(Routine old, String words, String spoken, Predicate<DeviceCommands.Command> usable) {
        String w = digits(words).replaceFirst("^(?:que ela |ela )?(?:rode |rodar )?", "");
        if (old.trigger.type == Type.TIME && w.matches("(?:as |a )?\\d{1,2}(?:(?::|h)\\d{2}|h| horas?)?(?: da (?:manha|tarde|noite))?")) {
            Object[] t = trigger("todo dia as " + w.replaceFirst("^(?:as|a) ", "") + " x");
            if (t != null && t[0] == null) return new Taught(null, (String) t[1]);
            if (t != null) { Trigger n = (Trigger) t[0]; return store(old, new Trigger(Type.TIME, n.hour, n.minute, 0, true, old.trigger.days), null); }
        }
        Object[] only = trigger(w + " x");
        if (only != null && only[0] == null) return new Taught(null, (String) only[1]);
        if (only != null && "x".equals(only[1])) return store(old, (Trigger) only[0], null);
        Draft d = trigger(w) != null ? parse(w, spoken, usable) : action(keeping(old), w, spoken, usable);
        if (d == null || d.refusal != null) return new Taught(null, d == null || d.trigger == old.trigger && d.steps == null
            ? "Não entendi a mudança. Diga, por exemplo: \"muda a rotina 1 para todo dia às 8h\" ou \"muda a rotina 1 para abre o Spotify\"." : d.refusal);
        return store(old, d.trigger, payload(d));
    }

    private static Draft keeping(Routine old) { Draft d = new Draft(); d.trigger = old.trigger; return d; }

    private Taught store(Routine old, Trigger t, String payload) {
        if (payload == null) db.update("UPDATE learned_skills SET key = ? WHERE id = ? AND kind = ?", t.spec(), old.id, KIND);
        else db.update("UPDATE learned_skills SET key = ?, payload = ? WHERE id = ? AND kind = ?", t.spec(), payload, old.id, KIND);
        synchronized (this) { batteryArmed.remove(old.id); lastFired.remove(old.id); saveBattery(); }
        return new Taught(byId(old.id), null);
    }

    // ------------------------------------------------------------------ storage

    private Routine row(Db.Row r) {
        String payload = r.str("payload");
        String proc = payload.startsWith("proc:") ? payload.substring(5) : null;
        List<String> steps = proc != null ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(payload.split("\n")));
        return new Routine(r.num("id"), Trigger.parseSpec(r.str("key")), steps, proc, "active".equals(r.str("status")), r.num("uses"));
    }

    /** Active and paused routines, oldest first; the position + 1 is the number the owner says ("rotina 2"). */
    public List<Routine> list() {
        List<Routine> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, key, payload, status, uses FROM learned_skills WHERE kind = ? AND status IN ('active','paused') ORDER BY id", KIND)) out.add(row(r));
        return out;
    }

    public long count() { return db.count("SELECT COUNT(*) FROM learned_skills WHERE kind = ? AND status IN ('active','paused')", KIND); }

    public Routine byNumber(int n) { List<Routine> all = list(); return n >= 1 && n <= all.size() ? all.get(n - 1) : null; }

    public Routine byId(long id) {
        Db.Row r = db.first("SELECT id, key, payload, status, uses FROM learned_skills WHERE kind = ? AND id = ? AND status IN ('active','paused')", KIND, id);
        return r == null ? null : row(r);
    }

    public boolean setActive(long id, boolean on) {
        db.exec("DELETE FROM settings WHERE key = ?", WAIT + id);
        return db.update("UPDATE learned_skills SET status = ? WHERE kind = ? AND id = ? AND status IN ('active','paused')", on ? "active" : "paused", KIND, id) > 0;
    }

    public boolean forget(long id) {
        db.exec("DELETE FROM settings WHERE key = ?", WAIT + id);
        return db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE kind = ? AND id = ? AND status IN ('active','paused')", KIND, id) > 0;
    }

    public void used(Routine r) { db.update("UPDATE learned_skills SET uses = uses + 1 WHERE id = ?", r.id); }

    /** The steps to run now: a procedure is read again, so a forgotten one stops the routine instead of running stale steps. */
    public List<String> stepsOf(Routine r) {
        if (r.procedure == null) return r.steps;
        Procedures.Procedure p = procedures.find(r.procedure);
        return p == null ? Collections.<String>emptyList() : p.steps;
    }

    // ------------------------------------------------------------------ history

    /** One firing of a routine: when, why it started and how it ended. */
    public static final class Run {
        public final long id, routine, at; public final String what, result, reason;
        Run(Db.Row r) { id = r.num("id"); routine = r.num("routine"); at = r.num("at"); what = r.str("what"); result = r.str("result"); reason = r.str("reason"); }
        /** "rodou", "esperando seu toque", "não rodou: …" */
        public String outcome() { return "done".equals(result) ? "rodou" : "waiting".equals(result) ? "avisada, esperando seu toque" : "não rodou" + (reason.contains("; ") ? ": " + reason.substring(reason.indexOf("; ") + 2) : ""); }
        public String cause() { return reason.contains("; ") ? reason.substring(0, reason.indexOf("; ")) : reason; }
    }

    /** The routine started: one row, closed by {@link #finished}. */
    void started(Routine r, String reason) {
        db.insert("INSERT INTO routine_runs(routine, at, what, result, reason) VALUES (?,?,?,?,?)", r.id, clock.getAsLong(), r.describe(), "waiting", reason);
        db.exec("DELETE FROM routine_runs WHERE id <= (SELECT MAX(id) FROM routine_runs) - " + MAX_HISTORY);
    }

    /** Closes the run waiting for this routine, or records one asked by the owner; {@code why} says what stopped it. */
    public void finished(Routine r, boolean ok, String why) {
        Db.Row open = db.first("SELECT id, reason FROM routine_runs WHERE routine = ? AND result = 'waiting' AND at > ? ORDER BY id DESC", r.id, clock.getAsLong() - 86_400_000L);
        if (open == null) { started(r, "você pediu"); open = db.first("SELECT id, reason FROM routine_runs WHERE routine = ? ORDER BY id DESC", r.id); }
        db.update("UPDATE routine_runs SET result = ?, reason = ? WHERE id = ?", ok ? "done" : "failed", open.str("reason") + (ok || why == null ? "" : "; " + why.replace('\n', ' ')), open.num("id"));
    }

    /** Newest first; {@code routine} 0 for all. */
    public List<Run> history(long routine, int limit) {
        List<Run> out = new ArrayList<>();
        for (Db.Row r : routine == 0 ? db.query("SELECT * FROM routine_runs WHERE routine NOT IN (SELECT id FROM learned_skills WHERE kind = ?) ORDER BY id DESC LIMIT ?", Procedures.KIND, limit)
                : db.query("SELECT * FROM routine_runs WHERE routine = ? ORDER BY id DESC LIMIT ?", routine, limit)) out.add(new Run(r));
        return out;
    }

    /** Why a routine that never ran may not have run, in the owner's words. */
    public String whyNot(Routine r) {
        if (!r.active) return "Ela está pausada.";
        if (stepsOf(r).isEmpty()) return "O procedimento que ela usava foi esquecido.";
        if (r.trigger.type == Type.MANUAL) return "Ela só roda quando você pede.";
        if (r.trigger.type == Type.PLACE && waitingForPermission(r.id)) return "Ela espera a permissão de localização precisa, que você ainda não liberou.";
        if (r.trigger.type == Type.APP && !usageAccess.getAsBoolean()) return "O \"Acesso ao uso\" do ELONEXT está desligado no Android.";
        String l = r.trigger.limits();
        return "Ainda não aconteceu o que ela espera (" + r.trigger.describe() + ")." + (l == null ? "" : " " + l);
    }

    // ------------------------------------------------------------------ firing

    /** Battery and charger routines, which Android can check with the app closed. */
    public boolean needsBattery() { return any(Type.BATTERY_BELOW, Type.BATTERY_ABOVE, Type.CHARGER); }
    /** Routines that need to know which app is in front, while the assistant is on. */
    public boolean needsForeground() { return any(Type.APP, Type.GAME) || modeGamer(); }

    private boolean any(Type... types) { for (Routine r : active()) if (Arrays.asList(types).contains(r.trigger.type)) return true; return false; }
    private boolean modeGamer() { for (Routine r : active()) if (r.trigger.type == Type.MODE && "GAMER".equals(r.trigger.arg)) return true; return false; }

    private static final String STATE = "routine_battery";

    /** The last battery reading outlives the process, so a plug or a drop seen by a background job is still a change. */
    private void restore() {
        if (restored) return;
        restored = true;
        Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", STATE);
        if (r == null) return;
        String[] p = r.str("value").split("\\|", -1);
        try {
            for (String id : p[3].split(",")) if (!id.isEmpty()) batteryArmed.add(Long.parseLong(id));
            batteryAt = Long.parseLong(p[2]);
            plugCounted = "1".equals(p[1]);
            if (clock.getAsLong() - batteryAt <= STATE_FRESH_MS) { battery = Integer.parseInt(p[0]); charging = "1".equals(p[1]); }
        } catch (RuntimeException e) { battery = -1; charging = null; batteryArmed.clear(); }
    }

    private void saveBattery() {
        StringBuilder ids = new StringBuilder();
        for (Long id : batteryArmed) ids.append(ids.length() == 0 ? "" : ",").append(id);
        db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", STATE,
            battery + "|" + (Boolean.TRUE.equals(charging) ? "1" : "0") + "|" + clock.getAsLong() + "|" + ids, clock.getAsLong());
    }

    /** What happened, for the history: "bateria em 19%", "carregador ligado". */
    static String reason(Type t, boolean on, int battery) {
        switch (t) {
            case BATTERY_BELOW: case BATTERY_ABOVE: return "bateria em " + battery + "%";
            case CHARGER: return on ? "carregador ligado" : "carregador tirado";
            case WIFI: return on ? "Wi-Fi conectado" : "Wi-Fi desconectado";
            case BLUETOOTH: case HEADSET: return on ? "fone conectado" : "fone desconectado";
            case GAME: return on ? "jogo aberto" : "jogo fechado";
            case APP: return on ? "aplicativo aberto" : "aplicativo fechado";
            case MODE: return on ? "modo ativado" : "modo desativado";
            case PLACE: return on ? "chegou ao lugar" : "saiu do lugar";
            case TIME: return "horário";
            default: return "aconteceu o que ela esperava";
        }
    }

    /** True when this fact changed since the last reading; the first reading only sets the state. */
    private boolean changed(String key, boolean now) { Boolean before = edges.put(key, now); return before != null && before != now; }

    /** The profile in force before this event: kept across restarts, because the app sets the saved profile again when it starts. */
    private String modeNow() {
        if (mode == null) { Db.Row r = db.first("SELECT value FROM settings WHERE key = 'routine_mode'"); mode = r == null ? "AUTO" : r.str("value"); }
        return mode;
    }

    private void mode(String now, List<Object[]> hits) {
        String before = modeNow();
        mode = now;
        if (now == null || before.equals(now)) return;
        hits.add(new Object[]{Type.MODE, before, false});
        hits.add(new Object[]{Type.MODE, now, true});
    }

    /** The app in front now (APP routines); null when it is not known, which changes nothing. */
    public synchronized List<Routine> onForeground(String pkg, ZoneId zone) {
        List<Object[]> hits = new ArrayList<>();
        if (pkg != null && !pkg.equals(foreground)) {
            if (foreground != null) { hits.add(new Object[]{Type.APP, foreground, false}); hits.add(new Object[]{Type.APP, pkg, true}); }
            foreground = pkg;
        }
        return hits(hits, zone);
    }

    private List<Routine> hits(List<Object[]> hits, ZoneId zone) {
        List<Routine> out = new ArrayList<>();
        if (hits.isEmpty()) return out;
        List<Routine> all = active();
        for (Object[] h : hits)
            for (Routine r : all)
                if (r.trigger.type == h[0] && r.trigger.on == (Boolean) h[2] && (h[1] == null || h[1].equals(r.trigger.arg)) && allow(r, zone)) { started(r, reason(r.trigger.type, r.trigger.on, battery)); out.add(r); }
        return out;
    }

    /**
     * Place routines a location fix starts now: crossings from {@link PlaceTrigger} (hysteresis, minimum interval),
     * then the same cooldown, daily limit and history as every routine. The fix is not stored.
     */
    public synchronized List<Routine> onLocation(double lat, double lon, double accuracy, ZoneId zone) {
        Set<String> wanted = new HashSet<>();
        for (Routine r : active()) if (r.trigger.type == Type.PLACE) wanted.add(r.trigger.arg);
        if (wanted.isEmpty()) return new ArrayList<>();
        List<PlaceTrigger.Place> ps = new ArrayList<>();
        for (PlaceTrigger.Place p : places()) if (wanted.contains(p.name)) ps.add(p);
        List<Object[]> hits = new ArrayList<>();
        for (PlaceTrigger.Change c : placeState.update(ps, lat, lon, accuracy, clock.getAsLong())) hits.add(new Object[]{Type.PLACE, c.place, c.arrived});
        return hits(hits, zone);
    }

    /** Routines that an event from the bus starts now (edges only), after cooldown and the daily limit. */
    public synchronized List<Routine> onEvent(EventBus.Event e, ZoneId zone) {
        List<Object[]> hits = new ArrayList<>();   // {type, arg or null, on}
        switch (e.topic) {
            case EventBus.BATTERY_CHANGED: return onBattery((int) e.getLong("level", -1), bool(e.get("charging")), "true".equals(e.get("plugged_now")), zone);
            case EventBus.NETWORK_CHANGED: {
                boolean online = !"false".equals(e.get("online")), now = Boolean.parseBoolean(e.get("wifi")) && online;
                if (changed("wifi", now)) hits.add(new Object[]{Type.WIFI, null, now});
                if (changed("online", online)) hits.add(new Object[]{Type.EVENT, "online", online});
                break;
            }
            case "audio.device_changed": {
                boolean now = Boolean.parseBoolean(e.get("connected"));
                if ("true".equals(e.get("bluetooth")) && changed("bluetooth", now)) hits.add(new Object[]{Type.BLUETOOTH, null, now});
                boolean any = now || Boolean.parseBoolean(e.get("wired"));
                if (changed("headset", any)) hits.add(new Object[]{Type.HEADSET, null, any});
                break;
            }
            case "game.changed": {
                boolean now = Boolean.parseBoolean(e.get("on"));
                boolean known = edges.containsKey("game");
                if (changed("game", now)) hits.add(new Object[]{Type.GAME, null, now});
                // The automatic profile turns itself into gamer while a game is open.
                if ("AUTO".equals(modeNow()) || edges.containsKey("auto_gamer")) {
                    if (now) edges.put("auto_gamer", true); else edges.remove("auto_gamer");
                    if (known) mode(now ? "GAMER" : "AUTO", hits); else mode = now ? "GAMER" : "AUTO";
                }
                break;
            }
            case "governor.profile": {
                edges.remove("auto_gamer");
                mode(e.get("profile"), hits);
                db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES ('routine_mode',?,?)", mode, clock.getAsLong());
                break;
            }
            case EventBus.THERMAL_CHANGED: {
                long st = e.getLong("status", 0);
                if (st == 2) break;   // between warm and hot: no change either way
                if (st >= 3 && !edges.containsKey("heat")) edges.put("heat", false);   // Android only reports a change
                if (changed("heat", st >= 3)) hits.add(new Object[]{Type.EVENT, "heat", st >= 3});
                break;
            }
            case EventBus.DEVICE_BOOTED: hits.add(new Object[]{Type.EVENT, "boot", true}); break;
            case EventBus.SCREEN_CHANGED: hits.add(new Object[]{Type.EVENT, "screen", Boolean.parseBoolean(e.get("on"))}); break;
            case "power.saver_changed": hits.add(new Object[]{Type.EVENT, "saver", Boolean.parseBoolean(e.get("on"))}); break;
            default: return new ArrayList<>();
        }
        return hits(hits, zone);
    }

    /** @param pluggedNow Android just told a background job that charging began: a change even if the last reading is old. */
    private List<Routine> onBattery(int level, Boolean ch, boolean pluggedNow, ZoneId zone) {
        restore();
        List<Routine> out = new ArrayList<>();
        int before = battery;
        if (ch != null && (charging != null && !ch.equals(charging) || ch && pluggedNow && !plugCounted)) {
            out.addAll(hits(Collections.singletonList(new Object[]{Type.CHARGER, null, ch}), zone));
            plugCounted = ch;
        } else if (Boolean.FALSE.equals(ch)) plugCounted = false;
        if (ch != null) charging = ch;
        if (level >= 0) battery = level;
        boolean relevant = false;
        for (Routine r : active()) {
            Type t = r.trigger.type;
            int p = r.trigger.percent;
            relevant |= t == Type.CHARGER || t == Type.BATTERY_BELOW || t == Type.BATTERY_ABOVE;
            if (battery < 0) continue;
            if (t == Type.BATTERY_BELOW) {
                boolean plugged = Boolean.TRUE.equals(charging);
                if (plugged || battery >= p + 5 || before < 0 && battery >= p) batteryArmed.add(r.id);
                else if (battery < p && batteryArmed.remove(r.id) && allow(r, zone)) { started(r, reason(t, true, battery)); out.add(r); }
            } else if (t == Type.BATTERY_ABOVE) {
                if (battery <= p - 5 || before < 0 && battery < p) batteryArmed.add(r.id);
                else if (battery >= p && batteryArmed.remove(r.id) && allow(r, zone)) { started(r, reason(t, true, battery)); out.add(r); }
            }
        }
        if (relevant) saveBattery();
        return out;
    }

    private static Boolean bool(String s) { return s == null ? null : Boolean.valueOf(s); }

    /** Time routines due at {@code now} (within the last {@code windowMs}), each at most once a day. */
    public synchronized List<Routine> dueAt(long now, long windowMs, ZoneId zone) {
        List<Routine> out = new ArrayList<>();
        for (Routine r : active()) {
            if (r.trigger.type != Type.TIME) continue;
            long at = occurrence(r.trigger, now, zone);
            if (at > now || now - at > windowMs) continue;
            String key = "routine_fired_" + r.id;
            Db.Row last = db.first("SELECT value FROM settings WHERE key = ?", key);
            if (last != null && Long.parseLong(last.str("value")) >= at) continue;
            if (!allow(r, zone)) continue;
            db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", key, String.valueOf(at), now);
            started(r, "horário");
            out.add(r);
        }
        return out;
    }

    /** The most recent occurrence of a time trigger at or before {@code now} (or the one today if later). */
    static long occurrence(Trigger t, long now, ZoneId zone) {
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone);
        for (int back = 0; back < 8; back++) {
            LocalDate d = z.toLocalDate().minusDays(back);
            if (!t.days[d.getDayOfWeek().getValue() - 1]) continue;
            long at = d.atTime(t.hour, t.minute).atZone(zone).toInstant().toEpochMilli();
            if (at <= now) return at;
        }
        return Long.MAX_VALUE;
    }

    /** The next time any active time routine is due after {@code now}, for one alarm; {@code Long.MAX_VALUE} if none. */
    public long nextTime(long now, ZoneId zone) {
        long best = Long.MAX_VALUE;
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone);
        for (Routine r : active()) {
            if (r.trigger.type != Type.TIME) continue;
            for (int ahead = 0; ahead < 8; ahead++) {
                LocalDate d = z.toLocalDate().plusDays(ahead);
                DayOfWeek w = d.getDayOfWeek();
                if (!r.trigger.days[w.getValue() - 1]) continue;
                long at = d.atTime(r.trigger.hour, r.trigger.minute).atZone(zone).toInstant().toEpochMilli();
                if (at > now) { best = Math.min(best, at); break; }
            }
        }
        return best;
    }

    private List<Routine> active() {
        List<Routine> out = new ArrayList<>();
        for (Routine r : list()) if (r.active) out.add(r);
        return out;
    }

    /** Cooldown and daily limit: a flapping Wi-Fi or charger cannot run a routine over and over. */
    private boolean allow(Routine r, ZoneId zone) {
        long now = clock.getAsLong();
        Long last = lastFired.get(r.id);
        if (last != null && now - last < COOLDOWN_MS) return false;
        int day = (int) ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone).toLocalDate().toEpochDay();
        int[] c = perDay.get(r.id);
        if (c == null || c[0] != day) { c = new int[]{day, 0}; perDay.put(r.id, c); }
        if (c[1] >= MAX_PER_DAY) return false;
        c[1]++;
        lastFired.put(r.id, now);
        return true;
    }
}
