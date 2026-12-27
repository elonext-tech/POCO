package tech.elonext.ai.home;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the owner says to the house, as exact forms over the normalized text: op (on, off, state, open, close, lock,
 * unlock, arm, disarm, set), kind, the words that name the device or the room, and whether it is all of them.
 */
public final class HomePhrases {
    private HomePhrases() {}

    private static final String ON = "(?:acend[ae]|acender|lig[ae]|ligue|ligar|ativ[ae]|ativar)", OFF = "(?:apag[ae]|apague|apagar|deslig[ae]|desligue|desligar|desativ[ae]|desativar)";
    private static final String DET = "(?: (?:o|a|os|as))?";
    private static final String NOUN = "(luz|luzes|luzinha|lampadas?|abajur|luminarias?|lustre|fita de led|leds?|tomadas?|interruptor(?:es)?|ventilador(?:es)?|ar[ -]condicionado|ar|climatizador|aquecedor)";
    /** Up to four words after "da/do/na…"; the phone's own light is not the house's. */
    private static final String PLACE = "(?: (d[aeo]s?|n[ao]s?|em) (?!(?:celular|telefone|aparelho|lanterna|camera|tela|teclado|minha tela)\\b)((?:(?!e\\b|que\\b|se\\b|quando\\b|esta\\b|ta\\b|estao\\b|tao\\b|agora\\b|para\\b|pra\\b|por\\b|ai\\b)[a-z0-9]+)(?: (?!e\\b|que\\b|se\\b|quando\\b|esta\\b|ta\\b|estao\\b|tao\\b|agora\\b|para\\b|pra\\b|por\\b|ai\\b)[a-z0-9]+){0,3}))?";
    private static final String END = "(?: ai)?(?: agora| (?:para|pra) mim)?(?:,? por (?:favor|gentileza))?$";

    private static final Pattern ORDER = Pattern.compile("^(?:(" + ON + ")|(" + OFF + "))( todas| todos| tudo)?" + DET + " " + NOUN + PLACE + END);
    private static final Pattern ASK = Pattern.compile("^(?:sera que |ve se |veja se |voce sabe se )?(?:(?:esta|ta|estao|tao) )?(todas |todos )?(?:o |a |os |as )?" + NOUN + PLACE + "(?: ainda)? ?(?:esta|ta|estao|tao|ficou|ficaram)?(?: ainda)?(?: (?:acesas?|acesos?|ligad[ao]s?|apagad[ao]s?|desligad[ao]s?))(?: ainda| agora)?$");
    private static final Pattern ASK_ALL = Pattern.compile("^(?:tem|ficou|deixei|esqueci) (?:alguma|algum) " + NOUN + PLACE + "(?: (?:acesa|aceso|ligad[ao]))?$|^(?:quais|que) (?:sao )?(?:as |os )?" + NOUN + PLACE + " (?:que )?(?:estao|tao|esta|ta) (?:acesas?|acesos?|ligad[ao]s?)$");
    private static final Pattern SCENE = Pattern.compile("^(?:(?:" + ON + "|coloc[ae]|coloque|faz|faca|roda|rode|poe|bota)(?: a| na)? )?cena (?:d[aeo]s? |de )?([a-z0-9]+(?: [a-z0-9]+){0,3})$");
    private static final Pattern CLIMATE = Pattern.compile("^(?:coloc[ae]|coloque|colocar|deix[ae]|deixar|poe|bot[ae]|ajust[ae]|ajustar|mud[ae]|mude|regul[ae]|regule|lig[ae]|ligue)(?: o)? (?:ar[ -]condicionado|ar|climatizador)" + PLACE + " (?:em|para|pra|a|nos|no) (\\d{2})(?: ?graus| ?°c?)?$");
    private static final Pattern DOOR = Pattern.compile("^(?:(abr[ae]|abrir)|(fech[ae]|feche|fechar)|(tranc[ae]|tranque|trancar|trav[ae]|trave)|(destranc[ae]|destranque|destrancar|destrav[ae]|destrave))" + DET + " (portao da garagem|porta da garagem|garagem|portao|portoes|porta|fechadura|tranca)" + PLACE + END);
    private static final Pattern DOOR_ASK = Pattern.compile("^(?:sera que |ve se |veja se |voce sabe se )?(?:(?:esta|ta) )?(?:o |a )?(portao da garagem|porta da garagem|garagem|portao|porta|fechadura)" + PLACE + "(?: ainda)? ?(?:esta|ta|ficou)?(?: ainda)? (?:abert[ao]|fechad[ao]|trancad[ao]|destrancad[ao])(?: ainda| agora)?$");
    /** "alarme" alone is the clock's; the house's says so. */
    private static final Pattern ALARM = Pattern.compile("^(?:(arm[ae]|armar)|(desarm[ae]|desarmar))(?: o)? alarme(?: d[aeo] ([a-z0-9]+(?: [a-z0-9]+){0,2}))?$|^(?:(lig[ae]|ligue|ligar|ativ[ae]|ativar)|(deslig[ae]|desligue|desligar|desativ[ae]|desativar))(?: o)? alarme (?:residencial|d[aeo] (casa|garagem|loja|escritorio|quintal|sitio))$");
    private static final Pattern ALARM_ASK = Pattern.compile("^(?:o )?alarme (?:residencial|d[ae] casa) (?:esta|ta) (?:armado|ligado|ativado|desarmado|desligado|desativado)$");
    /** Said alone it may be the lantern: only taken when the house is set up. */
    private static final Pattern BARE = Pattern.compile("^(?:" + ON + "|" + OFF + ")(?: a)? (?:luz|luzinha)" + END);

    public static boolean bare(String t) { return BARE.matcher(t).matches(); }

    /** The request as arguments, or null. {@code ready}: the house is set up, so "acende a luz" and "abre a porta" are about it too. */
    public static Map<String, String> parse(String t, boolean ready) {
        if (t == null || t.isEmpty() || t.length() > 100) return null;
        t = t.replaceAll("[?!.,]+$", "").trim();
        Matcher m;
        if ((m = ORDER.matcher(t)).matches()) {
            if (!ready && m.group(6) == null && m.group(3) == null && bare(t)) return null;
            boolean many = m.group(3) != null || m.group(4).matches("luzes|lampadas|luminarias|leds|tomadas|interruptores|ventiladores");
            String name = m.group(6);
            if (many && "casa".equals(name)) name = null;
            return of(m.group(1) != null ? "on" : "off", kind(m.group(4)), m.group(4), name, many);
        }
        if ((m = CLIMATE.matcher(t)).matches()) { Map<String, String> a = of("set", "climate", "ar", m.group(2), false); a.put("value", m.group(3)); return a; }
        if ((m = SCENE.matcher(t)).matches()) return of("on", "scene", "cena", m.group(1), false);
        if ((m = DOOR.matcher(t)).matches()) {
            if (!ready && m.group(5).equals("porta") && m.group(7) == null) return null;
            String n = m.group(5), k = n.contains("garagem") ? "garage" : n.startsWith("porta") && !n.equals("porta") ? "gate" : "lock";
            boolean lock = k.equals("lock"), opens = m.group(1) != null || m.group(4) != null;
            return of(lock ? opens ? "unlock" : "lock" : opens ? "open" : "close", k, n, m.group(7), false);
        }
        if ((m = DOOR_ASK.matcher(t)).matches() && (ready || !m.group(1).equals("porta") || m.group(3) != null)) { String n = m.group(1); return of("state", n.contains("garagem") ? "garage" : n.equals("portao") ? "gate" : "lock", n, m.group(3), false); }
        if ((m = ALARM.matcher(t)).matches()) return of(m.group(1) != null || m.group(4) != null ? "arm" : "disarm", "alarm", "alarme", null, false);
        if (ALARM_ASK.matcher(t).matches()) return of("state", "alarm", "alarme", null, false);
        if ((m = ASK_ALL.matcher(t)).matches()) { String n = m.group(1) != null ? m.group(1) : m.group(4), p = m.group(1) != null ? m.group(3) : m.group(6); return of("state", kind(n), n, "casa".equals(p) ? null : p, true); }
        if ((m = ASK.matcher(t)).matches()) return of("state", kind(m.group(2)), m.group(2), m.group(4), m.group(1) != null || m.group(2).matches("luzes|lampadas|tomadas|ventiladores"));
        return null;
    }

    private static final Pattern NAMED = Pattern.compile("^(?:(" + ON + ")|(" + OFF + "))(?: o| a| os| as)? (.{2,40}?)" + END), NAMED_ASK = Pattern.compile("^(?:o |a |os |as )?(.{2,40}?) (?:esta|ta) (?:ligad[ao]|desligad[ao]|aces[ao]|apagad[ao])$");

    /** "liga a cafeteira", "o abajur tá ligado?": only when the words are the name of a device the owner has. */
    static Map<String, String> named(String t, Collection<HomeDevice> devices) {
        if (t == null || t.length() > 80 || devices.isEmpty()) return null;
        t = t.replaceAll("[?!.,]+$", "").trim();
        Matcher m = NAMED.matcher(t), q = NAMED_ASK.matcher(t);
        boolean order = m.matches();
        if (!order && !q.matches()) return null;
        String said = order ? m.group(3) : q.group(1);
        Set<String> words = HomeDevice.words(said);
        if (words.isEmpty()) return null;
        for (HomeDevice d : devices) if (HomeDevice.words(d.name).equals(words)) {
            boolean on = order && m.group(1) != null;
            String op = !order ? "state" : d.kind == HomeDevice.Kind.LOCK ? on ? "unlock" : "lock" : d.kind == HomeDevice.Kind.ALARM ? on ? "arm" : "disarm"
                : d.kind.sensitive() ? on ? "open" : "close" : on ? "on" : "off";
            return of(op, d.kind.name().toLowerCase(Locale.ROOT), "", said, false);
        }
        return null;
    }

    private static String kind(String noun) {
        return noun.startsWith("tomada") ? "plug" : noun.startsWith("interruptor") ? "switch" : noun.startsWith("ventilador") ? "fan"
            : noun.startsWith("ar") || noun.equals("climatizador") || noun.equals("aquecedor") ? "climate" : "light";
    }

    private static Map<String, String> of(String op, String kind, String noun, String name, boolean all) {
        Map<String, String> a = new LinkedHashMap<>();
        a.put("op", op); a.put("kind", kind);
        // "abajur", "lustre": part of the name, not only of the kind.
        if (noun.matches("abajur|luminarias?|lustre|fita de led|leds?|aquecedor|climatizador|luzinha")) a.put("noun", noun);
        if (name != null) a.put("name", name);
        if (all) a.put("all", "true");
        return a;
    }

    /** Opens the house or leaves it unprotected: the owner confirms every time. */
    public static boolean sensitive(Map<String, String> a) {
        return !"state".equals(a.get("op")) && HomeDevice.Kind.valueOf(a.get("kind").toUpperCase(Locale.ROOT)).sensitive();
    }

    /** "apagar a luz da sala", for the confirmation and the audit. */
    public static String describe(Map<String, String> a) {
        String op = a.get("op"), name = a.get("name");
        HomeDevice.Kind k = HomeDevice.Kind.valueOf(a.get("kind").toUpperCase(Locale.ROOT));
        boolean light = k == HomeDevice.Kind.LIGHT, all = "true".equals(a.get("all")), fem = light || k == HomeDevice.Kind.PLUG || k == HomeDevice.Kind.SCENE || k == HomeDevice.Kind.LOCK || k == HomeDevice.Kind.GARAGE;
        String verb = op.equals("state") ? "ver" : op.equals("on") ? k == HomeDevice.Kind.SCENE ? "ativar" : light ? "acender" : "ligar" : op.equals("off") ? light ? "apagar" : "desligar" : op.equals("open") ? "abrir" : op.equals("close") ? "fechar"
            : op.equals("lock") ? "trancar" : op.equals("unlock") ? "destrancar" : op.equals("arm") ? "ativar" : op.equals("disarm") ? "desativar" : "ajustar";
        String what = all ? (fem ? "todas as " : "todos os ") + (light ? "luzes" : k == HomeDevice.Kind.PLUG ? "tomadas" : k.label + (k.label.endsWith("r") ? "es" : "s")) : (fem ? "a " : "o ") + k.label;
        return verb + " " + what + (name == null ? "" : " (" + name + ")") + (a.get("value") == null ? "" : " em " + a.get("value") + " graus");
    }
}
