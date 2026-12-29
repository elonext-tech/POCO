package tech.elonext.ai.home;

import tech.elonext.ai.home.HomeDevice.Kind;
import tech.elonext.ai.home.HomeLink.State;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * The house, for the owner only and only with what they allowed one by one (módulo 69). After every order the real state
 * is read again, and "está acesa" is said only when the house says so; otherwise the answer is that it was not confirmed.
 */
public final class HomeControl {
    public static final String SETUP = "Sua casa ainda não está ligada ao ELONEXT: abra Casa inteligente, em Capacidades › Automações, e informe o endereço do Home Assistant ou do MQTT.";

    /** What happened. {@code ask}: the owner has to say which one. {@code detail} is for the diagnostics. */
    public static final class Result {
        public final boolean ok, ask, confirmed; public final String text, detail;
        private Result(boolean ok, boolean ask, boolean confirmed, String text, String detail) { this.ok = ok; this.ask = ask; this.confirmed = confirmed; this.text = text; this.detail = detail; }
    }

    public final HomeStore store;
    private final long confirmMs, settleMs;
    private volatile BooleanSupplier unlocked = () -> true;

    public HomeControl(HomeStore store) { this(store, 4000, 700); }
    /** @param confirmMs how long to wait for the new state; {@code settleMs} how long MQTT may take to tell the present one */
    public HomeControl(HomeStore store, long confirmMs, long settleMs) { this.store = store; this.confirmMs = confirmMs; this.settleMs = settleMs; }

    /** A lock, a gate or an alarm also needs the phone unlocked: a voice saying "confirmo" is not enough by itself. */
    public void setUnlocked(BooleanSupplier s) { unlocked = s; }

    public boolean ready() { return store.ready(); }

    /** The words of a device of this house ("liga a cafeteira"), or null. */
    public Map<String, String> named(String norm) { return ready() ? HomePhrases.named(norm, store.devices()) : null; }

    /** Tests the ways into the house and brings the list of devices; the new ones come without permission. */
    public Result refresh() {
        int n = 0;
        if (store.homeAssistant().isEmpty() && store.mqtt().isEmpty()) return no("Falta o endereço da central da sua casa.", "sem endereço");
        try { for (Map.Entry<String, HomeLink> l : store.links(settleMs).entrySet()) n += store.found(l.getKey(), l.getValue().discover()); }
        catch (HomeException e) { return new Result(false, false, false, e.getMessage(), e.why.name()); }
        catch (IOException e) { return new Result(false, false, false, "Não consegui guardar a casa: " + e.getMessage() + ".", "gravação"); }
        return new Result(true, false, true, n == 0 ? "Conectei, mas a central não mostrou nenhum aparelho que eu saiba usar."
            : "Conectei e encontrei " + n + (n == 1 ? " aparelho." : " aparelhos.") + " Escolha quais eu posso controlar.", "aparelhos: " + n);
    }

    public Result run(Map<String, String> a) {
        if (!ready()) return no(SETUP, "sem casa");
        String op = a.get("op");
        Kind kind = Kind.valueOf(a.get("kind").toUpperCase(Locale.ROOT));
        boolean all = "true".equals(a.get("all"));
        List<HomeDevice> known = match(store.devices(), kind, a.get("noun"), a.get("name"), all), mine = new ArrayList<>();
        for (HomeDevice d : known) if (d.allowed) mine.add(d);
        String what = HomePhrases.describe(a).replaceFirst("^\\S+ ", "");
        if (known.isEmpty()) return new Result(false, false, false, "Não encontrei " + what + " na sua casa. Se for novo, atualize a lista em Casa inteligente.", "sem aparelho");
        if (mine.isEmpty()) return no((known.size() == 1 ? label(known.get(0), true) + " existe, mas você ainda não me autorizou a usar." : "Encontrei, mas você ainda não me autorizou a usar.") + " Libere em Casa inteligente.", "sem autorização");
        if (!all && mine.size() > 1) {
            List<String> names = new ArrayList<>();
            for (HomeDevice d : mine) names.add(d.name);
            return new Result(false, true, false, "Tenho mais de um: " + (names.size() > 6 ? String.join(", ", names.subList(0, 6)) + "…" : String.join(", ", names)) + ". Diga o nome de um deles.", "ambíguo");
        }
        boolean asking = op.equals("state");
        if (all && !asking) mine.removeIf(d -> d.kind.sensitive());   // never swept along with "todas"
        if (mine.isEmpty()) return no("Isso eu só faço um de cada vez, com a sua confirmação.", "sensível");
        if (!asking) for (HomeDevice d : mine) if (d.kind.sensitive()) {
            if (!kind.sensitive()) return no(label(d, true) + " mexe com a segurança da casa. Peça pelo nome certo, por exemplo \"" + (d.kind == Kind.ALARM ? "desarma o alarme" : d.kind == Kind.LOCK ? "tranca a porta" : "fecha o portão") + "\", para eu pedir a sua confirmação.", "sensível");
            if (!unlocked.getAsBoolean()) return no("Desbloqueie o celular para eu mexer na segurança da casa.", "bloqueado");
        }
        try { return asking ? tell(mine, all) : act(mine, op, a.get("value"), all); }
        catch (HomeException e) { return no(e.getMessage(), e.why.name()); }
    }

    private static Result no(String text, String detail) { return new Result(false, false, false, text, detail); }

    /** Devices of the kind whose name and room have every word said; the closest names win when only one was asked for. */
    static List<HomeDevice> match(List<HomeDevice> devices, Kind kind, String noun, String name, boolean all) {
        Set<String> want = HomeDevice.words(name), kindWords = new HashSet<>(Arrays.asList("luz", "luzes", "lampada", "tomada", "interruptor", "ventilador", "ar", "condicionado", "cena", "porta", "portao", "fechadura", "alarme"));
        if (noun != null) want.addAll(HomeDevice.words(noun));
        List<HomeDevice> out = new ArrayList<>();
        int best = Integer.MAX_VALUE;
        for (HomeDevice d : devices) {
            if (!fits(kind, d)) continue;
            Set<String> has = HomeDevice.words(d.name), own = new HashSet<>(has);
            has.addAll(HomeDevice.words(d.area));
            if (!has.containsAll(want)) continue;
            own.removeAll(want); own.removeAll(kindWords); own.removeAll(HomeDevice.words(d.area));
            int extra = all || want.isEmpty() ? 0 : own.size();
            if (extra < best) { best = extra; out.clear(); }
            if (extra == best) out.add(d);
        }
        return out;
    }

    /** A lamp on a smart plug or a wall switch is still "a luz" when its name says so. */
    private static boolean fits(Kind asked, HomeDevice d) {
        if (d.kind == asked) return true;
        Set<String> w = HomeDevice.words(d.name);
        boolean relay = d.kind == Kind.SWITCH || d.kind == Kind.PLUG;
        if (asked == Kind.LIGHT) return relay && (w.contains("luz") || w.contains("luzes") || w.contains("lampada") || w.contains("abajur") || w.contains("light"));
        if (asked == Kind.PLUG || asked == Kind.SWITCH) return relay;
        if (asked == Kind.FAN) return relay && w.contains("ventilador");
        if (asked == Kind.CLIMATE) return relay && (w.contains("aquecedor") || w.contains("ar"));
        return asked == Kind.GARAGE && d.kind == Kind.GATE && w.contains("garagem") || asked == Kind.GATE && d.kind == Kind.GARAGE;
    }

    private interface Work<T> { T with(HomeLink.Session s, List<HomeDevice> own) throws HomeException; }

    private <T> List<T> each(List<HomeDevice> devices, Work<T> w) throws HomeException {
        Map<String, List<HomeDevice>> by = new LinkedHashMap<>();
        for (HomeDevice d : devices) by.computeIfAbsent(d.source, k -> new ArrayList<>()).add(d);
        Map<String, HomeLink> links = store.links(settleMs);
        List<T> out = new ArrayList<>();
        for (Map.Entry<String, List<HomeDevice>> e : by.entrySet()) {
            HomeLink l = links.get(e.getKey());
            if (l == null) throw HomeException.offline();
            try (HomeLink.Session s = l.open(e.getValue())) { out.add(w.with(s, e.getValue())); }
        }
        return out;
    }

    // ------------------------------------------------------------------ reading

    private Result tell(List<HomeDevice> devices, boolean all) throws HomeException {
        Map<String, State> now = new HashMap<>();
        for (Map<String, State> m : each(devices, (s, own) -> s.read())) now.putAll(m);
        if (devices.size() == 1) {
            HomeDevice d = devices.get(0);
            State s = now.get(d.key());
            if (s == null || known(s) == null) return no(silent(d, s), "sem estado");
            return new Result(true, false, true, label(d, true) + " está " + adjective(d, s.value) + (s.assumed ? ", pelo que a central supõe: esse aparelho não informa o estado" : "") + ".", "estado: " + s.value);
        }
        List<String> on = new ArrayList<>(), mute = new ArrayList<>();
        for (HomeDevice d : devices) { State s = now.get(d.key()); if (s == null || known(s) == null) mute.add(d.name); else if (active(s.value)) on.add(d.name); }
        if (mute.size() == devices.size()) return no("Nenhum desses aparelhos respondeu agora.", "sem estado");
        boolean light = devices.get(0).kind == Kind.LIGHT;
        String t = on.isEmpty() ? light ? "Nenhuma luz acesa" : "Nada ligado" : (light ? on.size() == 1 ? "Uma luz acesa: " : on.size() + " luzes acesas: " : on.size() == 1 ? "Um ligado: " : on.size() + " ligados: ") + String.join(", ", on);
        return new Result(true, false, mute.isEmpty(), t + "." + (mute.isEmpty() ? "" : " Não respondeu: " + String.join(", ", mute) + "."), "ligados: " + on.size() + "/" + devices.size());
    }

    private static String known(State s) { return s.value.equals("unavailable") || s.value.equals("unknown") ? null : s.value; }
    private static boolean active(String v) { return v.startsWith("on") || v.equals("open") || v.equals("opening") || v.equals("unlocked") || v.equals("armed"); }

    private static String silent(HomeDevice d, State s) {
        return s != null && s.assumed ? label(d, true) + " não informa o estado, então não sei como está."
            : label(d, true) + " não está respondendo. Confira se tem energia e se está na rede da casa.";
    }

    // ------------------------------------------------------------------ acting

    /** Whether the state read is what was ordered. A gate on an ordinary relay reads on and off. */
    static boolean reached(String op, String value, String state, String before) {
        switch (op) {
            case "on": return state.startsWith("on");
            case "off": return state.equals("off");
            case "open": return state.equals("open") || state.equals("on");
            case "close": return state.equals("closed") || state.equals("off");
            case "lock": return state.equals("locked") || state.equals("closed") || state.equals("off");
            case "unlock": return state.equals("unlocked") || state.equals("open") || state.equals("on");
            case "arm": return state.equals("armed") || state.equals("on");
            case "disarm": return state.equals("disarmed") || state.equals("off");
            case "set": return state.equals("on:" + value);
            default: return false;
        }
    }

    private static final class Outcome {
        final Map<String, State> now = new HashMap<>();
        final Set<String> done = new HashSet<>(), already = new HashSet<>();
    }

    private Result act(List<HomeDevice> devices, String op, String value, boolean all) throws HomeException {
        Outcome o = new Outcome();
        each(devices, (s, own) -> { order(s, own, op, value, o); return null; });
        if (devices.size() == 1) return one(devices.get(0), op, value, o);
        List<String> missing = new ArrayList<>();
        for (HomeDevice d : devices) if (!o.done.contains(d.key())) missing.add(d.name);
        int n = devices.size() - missing.size();
        boolean light = devices.get(0).kind == Kind.LIGHT;
        String state = light ? op.equals("on") ? "acesas" : "apagadas" : op.equals("on") ? "ligados" : "desligados";
        String detail = "confirmados: " + n + "/" + devices.size();
        if (missing.isEmpty()) return new Result(true, false, true, light ? "Pronto, as " + n + " luzes estão " + state + "." : "Pronto, os " + n + " aparelhos estão " + state + ".", detail);
        return new Result(n > 0, false, false, "Mandei o pedido, mas não confirmei: " + String.join(", ", missing) + "." + (n == 0 ? "" : light ? " As outras " + n + " estão " + state + "." : " Os outros " + n + " estão " + state + "."), detail);
    }

    private void order(HomeLink.Session s, List<HomeDevice> own, String op, String value, Outcome o) throws HomeException {
        Map<String, State> before = s.read();
        o.now.putAll(before);
        boolean todo = false;
        for (HomeDevice d : own) {
            State b = before.get(d.key());
            if (d.kind != Kind.SCENE && b != null && !b.assumed && reached(op, value, b.value, null)) { o.done.add(d.key()); o.already.add(d.key()); }
            else todo = true;
        }
        if (!todo) return;
        s.send(op, value);
        long end = System.nanoTime() + confirmMs * 1_000_000L, wait = 100;
        while (true) {
            boolean pending = false;
            for (Map.Entry<String, State> e : s.read().entrySet()) o.now.put(e.getKey(), e.getValue());
            for (HomeDevice d : own) {
                State b = before.get(d.key()), n = o.now.get(d.key());
                boolean ok = n != null && !n.assumed && (d.kind == Kind.SCENE ? b != null && !n.value.equals(b.value) && known(n) != null : reached(op, value, n.value, null));
                if (ok) o.done.add(d.key()); else { o.done.remove(d.key()); if (n == null || !n.assumed) pending = true; }
            }
            if (!pending || System.nanoTime() >= end) return;
            try { Thread.sleep(Math.min(wait, Math.max(1, (end - System.nanoTime()) / 1_000_000L))); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            wait = Math.min(600, wait * 2);
        }
    }

    private Result one(HomeDevice d, String op, String value, Outcome o) {
        State s = o.now.get(d.key());
        String detail = "estado: " + (s == null ? "nenhum" : s.value);
        if (o.done.contains(d.key())) {
            if (d.kind == Kind.SCENE) return new Result(true, false, true, label(d, true) + " foi ativada.", detail);
            return new Result(true, false, true, label(d, true) + (o.already.contains(d.key()) ? " já está " : " está ") + adjective(d, s.value) + ".", detail);
        }
        if (s != null && s.assumed) return new Result(true, false, false, "Mandei o pedido, mas " + label(d, false) + " não informa o estado, então não confirmei.", detail);
        if (s != null && (s.value.equals("opening") || s.value.equals("closing") || s.value.equals("locking") || s.value.equals("unlocking") || s.value.equals("arming")))
            return new Result(true, false, false, label(d, true) + " está " + adjective(d, s.value) + ". Ainda não terminou.", detail);
        if (s == null || known(s) == null && d.kind != Kind.SCENE) return no("Mandei o pedido, mas " + label(d, false) + " não está respondendo, então não confirmei.", detail);
        return no("Mandei o pedido, mas não confirmei: " + (d.kind == Kind.SCENE ? label(d, false) + " não mostrou que rodou." : label(d, false) + " continua " + adjective(d, s.value) + "."), detail);
    }

    // ------------------------------------------------------------------ words

    private static boolean feminine(HomeDevice d) {
        String w = tech.elonext.ai.util.Text.fold(d.name).split("[^a-z0-9]+")[0];
        return w.equals("luz") || w.equals("luzes") || w.equals("tv") || w.endsWith("a") && !w.equals("sistema") || w.endsWith("gem");
    }

    static String label(HomeDevice d, boolean first) {
        String n = d.name;
        // "Luz da sala" reads as a sentence; a brand or an acronym keeps its capitals.
        if (n.length() > 1 && Character.isUpperCase(n.charAt(0)) && Character.isLowerCase(n.charAt(1))) n = Character.toLowerCase(n.charAt(0)) + n.substring(1);
        if (d.kind == Kind.SCENE) return (first ? "A cena " : "a cena ") + n.replaceFirst("(?i)^cena (?:d[aeo] )?", "");
        return (feminine(d) ? first ? "A " : "a " : first ? "O " : "o ") + n;
    }

    static String adjective(HomeDevice d, String v) {
        String e = feminine(d) ? "a" : "o";
        if (v.startsWith("on:")) return "ligad" + e + " em " + v.substring(3) + " graus";
        switch (v) {
            case "on": return d.kind == Kind.LIGHT || HomeDevice.words(d.name).contains("luz") ? "aces" + e : d.kind == Kind.ALARM ? "ativad" + e : d.kind.sensitive() ? "acionad" + e : "ligad" + e;
            case "off": return d.kind == Kind.LIGHT || HomeDevice.words(d.name).contains("luz") ? "apagad" + e : d.kind.sensitive() ? "desativad" + e : "desligad" + e;
            case "open": return "abert" + e;
            case "closed": return "fechad" + e;
            case "locked": return "trancad" + e;
            case "unlocked": return "destrancad" + e;
            case "opening": return "abrindo";
            case "closing": return "fechando";
            case "locking": return "trancando";
            case "unlocking": return "destrancando";
            case "arming": return "sendo ativado";
            case "armed": return "ativad" + e;
            case "disarmed": return "desativad" + e;
            case "jammed": return "emperrad" + e;
            case "triggered": return "disparad" + e;
            default: return "em \"" + tech.elonext.ai.util.Text.clip(v, 30) + "\"";
        }
    }
}
