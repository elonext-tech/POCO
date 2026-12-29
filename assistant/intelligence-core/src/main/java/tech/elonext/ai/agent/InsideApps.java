package tech.elonext.ai.agent;

import tech.elonext.ai.agent.DeviceCommands.Command;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.language.Entities;
import java.util.*;
import java.util.regex.*;

/**
 * A place inside an app that its own public address opens: a search, a profile, the messages, a WhatsApp conversation.
 * The app takes the address when it is installed; otherwise the browser does. Nothing is read, tapped or sent there.
 */
public final class InsideApps {
    private InsideApps() {}

    /** One app: its name, packages to try first, and its addresses ({@code %s} is what was asked; null when it has none). */
    private static final class Place {
        final String name, packages, search, profile, inbox;
        Place(String name, String packages, String search, String profile, String inbox) { this.name = name; this.packages = packages; this.search = search; this.profile = profile; this.inbox = inbox; }
    }

    private static final Map<String, Place> PLACES = new LinkedHashMap<>();
    private static void add(String said, Place p) { for (String s : said.split("\\|")) PLACES.put(s, p); }
    static {
        add("instagram|insta", new Place("Instagram", "com.instagram.android", "https://www.instagram.com/explore/search/keyword/?q=%s", "https://www.instagram.com/%s/", "https://www.instagram.com/direct/inbox/"));
        add("tiktok|tik tok", new Place("TikTok", "com.zhiliaoapp.musically,com.ss.android.ugc.trill", "https://www.tiktok.com/search?q=%s", "https://www.tiktok.com/@%s", null));
        add("facebook|face", new Place("Facebook", "com.facebook.katana", "https://www.facebook.com/search/top?q=%s", "https://www.facebook.com/%s", null));
        add("twitter|x", new Place("X", "com.twitter.android", "https://x.com/search?q=%s", "https://x.com/%s", "https://x.com/messages"));
        add("telegram", new Place("Telegram", "org.telegram.messenger,org.telegram.messenger.web", null, "https://t.me/%s", null));
        add("pinterest", new Place("Pinterest", "com.pinterest", "https://www.pinterest.com/search/pins/?q=%s", "https://www.pinterest.com/%s/", null));
        add("linkedin", new Place("LinkedIn", "com.linkedin.android", "https://www.linkedin.com/search/results/all/?keywords=%s", null, "https://www.linkedin.com/messaging/"));
        add("netflix", new Place("Netflix", "com.netflix.mediaclient", "https://www.netflix.com/search?q=%s", null, null));
        add("mercado livre", new Place("Mercado Livre", "com.mercadolibre", "https://lista.mercadolivre.com.br/%s", null, null));
        add("shopee", new Place("Shopee", "com.shopee.br", "https://shopee.com.br/search?keyword=%s", null, null));
        add("amazon", new Place("Amazon", "com.amazon.mShop.android.shopping", "https://www.amazon.com.br/s?k=%s", null, null));
        add("play store|google play|playstore|loja de aplicativos|loja de apps", new Place("Play Store", "com.android.vending", "https://play.google.com/store/search?c=apps&q=%s", null, null));
        add("mapa|google maps|maps", new Place("Mapa", "com.google.android.apps.maps", "https://www.google.com/maps/search/?api=1&query=%s", null, null));
    }

    private static final String APP = "(" + String.join("|", PLACES.keySet()) + ")", FIND = "(?:pesquis[ae]r?|procur[ae]r?|busc[ae]r?|ach[ae]r?|encontr[ae]r?)", OPEN = "(?:abr[ae]|abrir|mostr[ae]|mostrar|ver|entr[ae] n[oa]|vai (?:no|na|para o|pro))",
        ZAP = "(?:whatsapp|zap|zapzap|whats)", SAY = "(?:escrev[ae]|mand[ae]|envi[ae]|diz|diga|fal[ae]|avis[ae])(?: (?:uma )?mensagem)?(?: (?:dizendo|falando))?(?: que)?";
    private static final Pattern SEARCH = Pattern.compile("^" + FIND + "(?: por| sobre| o perfil d[oae]| [oa]s?| uma?)? (.{2,100}?) (?:dentro d[oa]|n[oa]|pel[oa]) " + APP + "$");
    private static final Pattern SEARCH2 = Pattern.compile("^(?:" + OPEN + "(?: [oa])? " + APP + " e " + FIND + "|" + FIND + " n[oa] " + APP + ")(?: por| sobre| [oa]s?| uma?)? (.{2,100})$");
    private static final Pattern PROFILE = Pattern.compile("^" + OPEN + "(?: [oa])? (?:(?:perfil|pagina|conta|canal|usuario)(?: d[oae]s?)? |(?=@))(?:@|arroba )?([a-z0-9._]+(?: [a-z0-9._]+){0,3}) (?:n|d)[oa] " + APP + "$");
    private static final Pattern INBOX = Pattern.compile("^" + OPEN + "(?: as| os| o| a)?(?: minhas?| meus?)? (?:mensagens|directs?|dms?|conversas|caixa de entrada)(?: (?:n|d)[oa] " + APP + ")?$");
    private static final Pattern PLAYLISTS = Pattern.compile("^" + OPEN + "(?: as| a)?(?: minhas?)? (?:playlists?|biblioteca) (?:n|d)o spotify$");
    private static final Pattern NEAR = Pattern.compile("^(?:" + FIND + "|onde tem|tem|mostr[ae])(?: por| [oa]s?| uma?| algum| alguma)? (.{3,60}?) (?:(?:aqui |mais )?(?:perto|proxim[oa]s?)(?: de mim| daqui| de casa| aqui)?|aqui perto|por perto|nas proximidades|na regiao)$");
    private static final String NUMBER = "(\\+?[0-9][0-9 ()-]{8,18}[0-9])";
    private static final Pattern CHAT_NUMBER = Pattern.compile("^(?:(?:abr[ae]|abrir|inici[ae]|comec[ae])(?: uma| a)? conversa|(?:mand[ae]|envi[ae]|escrev[ae])(?: uma)?(?: mensagem)?)(?: n?p?el?o " + ZAP + "| no " + ZAP + ")? (?:com|para|pra)(?: o)?(?: numero)? " + NUMBER
        + "(?: no " + ZAP + ")?(?:(?: e " + SAY + "| dizendo(?: que)?| falando(?: que)?| com o texto) (.{1,300}))?$");
    private static final Pattern CHAT_WITH = Pattern.compile("^(?:abr[ae]|abrir)(?: (?:o )?" + ZAP + " (?:d[aoe]|com)|(?: a| uma)? conversa (?:d[aoe]|com)(?=.* no " + ZAP + "\\b))(?: [oa])?(?: minha| meu)? ([a-z]+(?: [a-z]+){0,2}?)(?: no " + ZAP + ")?(?: e " + SAY + " (.{1,300}))?$");
    private static final Pattern CONTACT = Pattern.compile("^(?:" + FIND + "|" + OPEN + ")(?: o| um)? contato d[aoe] .{2,40}$");
    private static final Pattern DOCUMENT = Pattern.compile("^(?:(?:le|leia|ler)(?: um| o| meu)?|(?:resum[ae]|resumir|analis[ae]) um) (?:documento|pdf|arquivo(?: pdf)?)$");

    /** "tem alguém perto de mim", "procura meu celular no mapa", "vai ter chuva por perto": nothing a map search answers. */
    private static final Pattern NOT_A_PLACE = Pattern.compile("^(?:(?:meu|minha|meus|minhas) .*|algu?em|gente|pessoas?|ninguem|perigo|ladrao|voce|.*\\b(?:chuva|noticias?|wi ?fi|bluetooth)\\b.*)$");
    /** "abre o WhatsApp de novo", "do trabalho", a group: not one person of the contact list. */
    private static final Pattern NOT_A_PERSON = Pattern.compile("^(?:novo|trabalho|negocios?|empresa|web|celular|telefone|aparelho|todos?|mim|(?:um |o )?grupo\\b.*)$");

    /** {@code t} folded, without "por favor"; null when it is none of these. */
    static Command parse(String t) {
        if (t.length() > 420) return null;
        Matcher m;
        String digits = t.contains("whats") || t.contains("zap") ? Entities.digits(t) : t;
        if (!digits.equals(t) || t.matches(".*\\d.*")) if ((m = CHAT_NUMBER.matcher(digits)).matches() && digits.matches(".*\\b" + ZAP + "\\b.*")) return number(m.group(1), m.group(2));
        if ((m = CHAT_WITH.matcher(t)).matches() && !NOT_A_PERSON.matcher(m.group(1)).matches()) {
            Map<String, String> a = new LinkedHashMap<>();
            a.put("action", "whatsapp"); a.put("name", m.group(1));
            if (m.group(2) != null) a.put("text", m.group(2).trim());
            return new Command(Kind.CONTACT, a, true);
        }
        if (CONTACT.matcher(t).matches()) return DeviceCommands.openApp("contatos");
        if (DOCUMENT.matcher(t).matches()) return DeviceCommands.of(Kind.SCREEN, "screen", "Biblioteca");
        if (PLAYLISTS.matcher(t).matches()) return DeviceCommands.of(Kind.SITE, "url", "https://open.spotify.com/collection/playlists", "app", "Spotify", "view", "playlists");
        if ((m = NEAR.matcher(t)).matches()) return NOT_A_PLACE.matcher(m.group(1)).matches() ? null : at(PLACES.get("mapa"), "search", m.group(1));
        if ((m = INBOX.matcher(t)).matches()) {
            Place p = m.group(1) != null ? PLACES.get(m.group(1)) : t.matches(".*\\bdirects?$") ? PLACES.get("instagram") : null;
            return p == null || p.inbox == null ? null : at(p, "inbox", null);
        }
        if ((m = PROFILE.matcher(t)).matches()) {
            Place p = PLACES.get(m.group(2));
            String who = m.group(1).trim();
            boolean user = !who.contains(" ");
            return user && p.profile != null ? at(p, "profile", who) : p.search != null ? at(p, "search", who) : null;
        }
        if ((m = SEARCH2.matcher(t)).matches()) return search(PLACES.get(m.group(1) != null ? m.group(1) : m.group(2)), m.group(3));
        if ((m = SEARCH.matcher(t)).matches()) return search(PLACES.get(m.group(2)), m.group(1));
        return null;
    }

    private static Command search(Place p, String q) { return p.search == null || p.name.equals("Mapa") && NOT_A_PLACE.matcher(q).matches() ? null : at(p, "search", q); }

    private static Command at(Place p, String view, String q) {
        String url = "search".equals(view) ? p.search : "profile".equals(view) ? p.profile : p.inbox;
        if (q != null) url = url.replace("%s", p.name.equals("Mercado Livre") ? q.trim().replaceAll("[^a-z0-9]+", "-") : encode(q.trim()));
        return DeviceCommands.of(Kind.SITE, "url", url, "app", p.name, "view", view, "query", q == null ? null : q.trim());
    }

    /** wa.me takes the country code; a Brazilian number is usually said without it. */
    private static Command number(String said, String text) {
        String n = said.replaceAll("[^0-9+]", "");
        n = n.startsWith("+") ? n.substring(1) : n.replaceFirst("^0+", "");
        if (n.length() == 10 || n.length() == 11) n = "55" + n;
        if (n.length() < 11 || n.length() > 15) return null;
        return DeviceCommands.of(Kind.SITE, "url", "https://wa.me/" + n + (text == null ? "" : "?text=" + encode(text.trim())), "app", "WhatsApp", "view", text == null ? "chat" : "draft", "query", "+" + n);
    }

    private static String encode(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    /** Packages that may take the address of this app, the usual one first. */
    public static List<String> packages(String app) {
        if ("WhatsApp".equals(app)) return Arrays.asList("com.whatsapp", "com.whatsapp.w4b");
        if ("Spotify".equals(app)) return Collections.singletonList("com.spotify.music");
        for (Place p : PLACES.values()) if (p.name.equals(app)) return Arrays.asList(p.packages.split(","));
        return Collections.emptyList();
    }

    /** What is being opened, in words. */
    public static String what(Command c) {
        String q = c.arg("query"), in = ("Mapa".equals(c.arg("app")) || "X".equals(c.arg("app")) ? " no " : "Play Store".equals(c.arg("app")) || "Netflix".equals(c.arg("app")) || "Shopee".equals(c.arg("app")) || "Amazon".equals(c.arg("app")) ? " na " : " no ")
            + ("Mapa".equals(c.arg("app")) ? "mapa" : c.arg("app"));
        switch (String.valueOf(c.arg("view"))) {
            case "search": return "a busca por " + q + in;
            case "profile": return "o perfil " + q + in;
            case "chat": return "a conversa com " + q + in;
            case "draft": return "a conversa com " + q + in + ", com o texto pronto";
            case "playlists": return "suas playlists" + in;
            default: return "suas mensagens" + in;
        }
    }

    /** What the owner still has to look at; the app does not report what it showed. */
    public static String after(Command c) {
        switch (String.valueOf(c.arg("view"))) {
            case "profile": return " Se não for essa pessoa, diga o nome de usuário dela.";
            case "draft": return " Confira e toque em enviar; eu não envio sozinho.";
            case "search": return "Mapa".equals(c.arg("app")) ? "" : " Se ele abrir na tela inicial, toque na lupa.";
            default: return "";
        }
    }
}
