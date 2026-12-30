package tech.elonext.ai.agent;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Carries out a few taps on the app in front, one at a time: finds the element by its words, acts, and reads the screen
 * again before saying what happened. Every step has a number of tries and the whole request has a deadline, so it can
 * neither loop nor go on alone. It never touches password fields nor the apps in {@link #PROTECTED}.
 */
public final class ScreenAgent {
    public static final int MAX_STEPS = 6, TRIES = 4;
    public static final long LIMIT_MS = 25_000L;

    /** One element of the screen, as accessibility describes it. */
    public static final class Node {
        public final String text; public final boolean clickable, editable, password, scrollable; public final Object ref;
        public Node(String text, boolean clickable, boolean editable, boolean password, boolean scrollable, Object ref) {
            this.text = text == null ? "" : text; this.clickable = clickable; this.editable = editable; this.password = password; this.scrollable = scrollable; this.ref = ref;
        }
    }

    /** The phone's screen; implemented by the app with the accessibility service the owner turned on. */
    public interface Screen {
        /** Package in front, or null when nothing can be read. */
        String app();
        List<Node> nodes();
        boolean click(Node n);
        boolean type(Node n, String text);
        boolean scroll(Node n, boolean down);
        /** back, home, recents, shade or quick. */
        boolean global(String action);
        /** Why this app is left alone (a game), or null. */
        default String refuse(String app) { return null; }
        void pause(long ms) throws InterruptedException;
        long now();
    }

    /** Money, passwords and codes: read nothing, touch nothing. */
    private static final String[] PROTECTED = {"bank", "banco", "nubank", "nu.production", "itau", "bradesco", "santander", "caixa", "picpay", "mercadopago", "paypal", "wallet", "pay.", ".pay", "inter.", "c6", "sicredi", "sicoob", "com.bb.", ".neon", "banrisul", "btg", "bmg", "recargapay", "pagseguro",
        "authenticator", "1password", "bitwarden", "lastpass", "keepass", "gov.meugovbr", "binance", "permissioncontroller", "packageinstaller"};

    public static boolean isProtected(String pkg) {
        if (pkg == null) return true;
        String p = pkg.toLowerCase(Locale.ROOT);
        for (String s : PROTECTED) if (p.contains(s)) return true;
        return false;
    }

    /** The request in words, for the confirmation and the audit. */
    public static String describe(String app, String steps) {
        List<String> l = new ArrayList<>();
        if (app != null) l.add("abrir " + app);
        for (String s : steps.split("\n")) {
            String what = s.substring(s.indexOf(':') + 1);
            l.add(s.startsWith("click:") ? "tocar em \"" + what + "\"" : s.startsWith("type:") ? "escrever \"" + what + "\"" : s.startsWith("scroll:") ? "rolar a tela" : s.startsWith("back:") ? "voltar uma tela"
                : s.startsWith("home:") ? "ir para a tela inicial" : s.startsWith("recents:") ? "abrir os recentes" : "abrir as notificações");
        }
        return String.join(" e ", l);
    }

    private final Screen screen;
    private final BooleanSupplier cancelled;
    private final long end;
    private final List<String> done = new ArrayList<>();

    public ScreenAgent(Screen screen, BooleanSupplier cancelled) { this.screen = screen; this.cancelled = cancelled; end = screen.now() + LIMIT_MS; }

    /** {@code app}: the package that has to come to the front first, or null for the one already there. */
    public DeviceCommands.Result run(String app, String self, List<String> steps) throws InterruptedException {
        if (steps.isEmpty() || steps.size() > MAX_STEPS) return new DeviceCommands.Result(false, "São passos demais para um pedido só.");
        if (app != null && !await(() -> app.equals(screen.app()))) return new DeviceCommands.Result(false, "O aplicativo não abriu a tempo, então não toquei em nada.");
        for (String s : steps) {
            String kind = s.substring(0, s.indexOf(':')), what = s.substring(s.indexOf(':') + 1), front = screen.app();
            boolean system = kind.equals("back") || kind.equals("home") || kind.equals("recents") || kind.equals("shade") || kind.equals("quick");
            if (!system) {
                if (front == null) return stopped("não consegui ler a tela");
                if (front.equals(self)) return stopped("quem está na frente sou eu. Abra o aplicativo e me chame por voz, ou diga tudo junto: \"abre o YouTube e clica em buscar\"");
                if (isProtected(front)) return stopped("em banco, pagamento, senha e permissão eu não toco. Essa parte é com você");
                if (screen.refuse(front) != null) return stopped(screen.refuse(front));
            }
            String fail = system ? global(kind) : kind.equals("click") ? click(what) : kind.equals("type") ? type(what) : scroll(what.equals("down"));
            if (fail != null) return stopped(fail);
        }
        return new DeviceCommands.Result(true, sentence(String.join(", ", done)) + ".", true);
    }

    private DeviceCommands.Result stopped(String why) {
        return new DeviceCommands.Result(false, done.isEmpty() ? sentence(why) + "." : sentence(String.join(", ", done)) + ", mas parei: " + why + ".");
    }

    private String click(String label) throws InterruptedException {
        boolean scrolled = false;
        for (int i = 0; i < TRIES && alive(); i++) {
            List<Node> now = screen.nodes(), found = find(label, now);
            if (found.size() > 1) return "encontrei mais de um \"" + label + "\" na tela. Diga o nome completo";
            if (found.size() == 1) {
                Node n = found.get(0);
                if (n.password) return "esse campo é de senha";
                if (n.text.length() <= 60 && PhoneWords.risky(n.text) && !PhoneWords.risky(label)) return "o botão é \"" + n.text + "\". Se for esse mesmo, peça pelo nome inteiro";
                String before = print(now), app = screen.app();
                if (!screen.click(n)) return "o aplicativo não aceitou o toque em \"" + label + "\"";
                boolean changed = await(() -> !String.valueOf(screen.app()).equals(String.valueOf(app)) || !print(screen.nodes()).equals(before), 2_500);
                done.add("toquei em " + label + (changed ? "" : ", e a tela não mudou"));
                return null;
            }
            Node list = i < TRIES - 1 ? scrollable(now) : null;
            if (list != null && screen.scroll(list, true)) scrolled = true;
            screen.pause(500);
        }
        return cancelled.getAsBoolean() ? "você cancelou" : "não encontrei \"" + label + "\" na tela" + (scrolled ? ", nem rolando" : "");
    }

    private String type(String text) throws InterruptedException {
        for (int i = 0; i < TRIES && alive(); i++) {
            List<Node> fields = new ArrayList<>();
            for (Node n : screen.nodes()) if (n.editable) fields.add(n);
            for (Node n : fields) if (n.password) return "tem um campo de senha na tela, e nele eu não escrevo";
            if (fields.size() > 1) return "tem mais de um campo na tela. Toque no campo certo e peça de novo";
            if (fields.size() == 1) {
                if (!screen.type(fields.get(0), text)) return "o campo não aceitou o texto";
                boolean there = await(() -> { for (Node n : screen.nodes()) if (n.editable && n.text.contains(text)) return true; return false; }, 1_500);
                if (!there) return "escrevi, mas o texto não apareceu no campo";
                done.add("escrevi \"" + text + "\"");
                return null;
            }
            screen.pause(500);
        }
        return cancelled.getAsBoolean() ? "você cancelou" : "não encontrei um campo de texto na tela";
    }

    private String scroll(boolean down) throws InterruptedException {
        List<Node> now = screen.nodes();
        Node list = scrollable(now);
        if (list == null) return "essa tela não rola";
        String before = print(now);
        if (!screen.scroll(list, down) || !await(() -> !print(screen.nodes()).equals(before), 1_500)) return "a tela já está no " + (down ? "fim" : "começo");
        done.add("rolei para " + (down ? "baixo" : "cima"));
        return null;
    }

    private String global(String action) throws InterruptedException {
        if (!screen.global(action)) return "o Android não aceitou esse gesto";
        screen.pause(300);
        done.add(action.equals("back") ? "voltei uma tela" : action.equals("home") ? "fui para a tela inicial" : action.equals("recents") ? "abri os aplicativos recentes" : action.equals("shade") ? "abri as notificações" : "abri os ajustes rápidos");
        return null;
    }

    /** Elements with exactly these words, else starting with them, else containing them; the same words twice count once. */
    static List<Node> find(String label, List<Node> nodes) {
        String want = Text.fold(label);
        List<List<Node>> tiers = Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Node n : nodes) {
            String t = Text.fold(n.text);
            if (t.isEmpty() || !n.clickable && !n.editable) continue;
            int tier = t.equals(want) ? 0 : t.startsWith(want + " ") ? 1 : (" " + t + " ").contains(" " + want + " ") ? 2 : -1;
            if (tier < 0) continue;
            boolean same = false;   // the label inside a button and the button itself are one element
            for (Node o : tiers.get(tier)) same |= o.ref != null && o.ref.equals(n.ref);
            if (!same) tiers.get(tier).add(n);
        }
        for (List<Node> l : tiers) if (!l.isEmpty()) return l;
        return Collections.emptyList();
    }

    private static Node scrollable(List<Node> nodes) { for (Node n : nodes) if (n.scrollable) return n; return null; }

    /** What the screen shows, to notice that it changed; what is typed in a password field never enters. */
    private static String print(List<Node> nodes) {
        StringBuilder b = new StringBuilder();
        for (Node n : nodes) if (!n.password) b.append(n.text).append('|');
        return b.toString();
    }

    private boolean alive() { return !cancelled.getAsBoolean() && screen.now() < end; }
    private boolean await(BooleanSupplier ok) throws InterruptedException { return await(ok, 8_000); }

    private boolean await(BooleanSupplier ok, long ms) throws InterruptedException {
        long until = Math.min(end, screen.now() + ms);
        while (true) {
            if (ok.getAsBoolean()) return true;
            if (cancelled.getAsBoolean() || screen.now() >= until) return false;
            screen.pause(200);
        }
    }

    private static String sentence(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
