package tech.elonext.ai.agent;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Pattern;

/** What to say about the notifications on the phone: people and messages first, codes and money never read out. */
public final class Notices {
    private Notices() {}

    public static final class Item {
        public final String key, app, pkg, who, text; public final long at; public final boolean message, canReply;
        public Item(String key, String app, String pkg, String who, String text, long at, boolean message, boolean canReply) {
            this.key = key; this.app = app; this.pkg = pkg; this.who = who == null ? "" : who.trim(); this.text = text == null ? "" : text.trim(); this.at = at; this.message = message; this.canReply = canReply;
        }
    }

    private static final int MAX = 8;
    private static final Pattern CODE = Pattern.compile(".*(?:\\b(?:codigo|code|senha|password|token|otp|pin|verificacao|verification|autenticacao)\\b.*\\d|\\d.*\\b(?:codigo|code|senha|password|token|otp|pin|verificacao|verification|autenticacao)\\b).*");

    /** A code to sign in, a password, or anything from a bank or authenticator: only the app's name is said. */
    public static boolean secret(Item i) { return ScreenAgent.isProtected(i.pkg) || CODE.matcher(Text.fold(i.who + " " + i.text)).matches(); }

    public static String describe(List<Item> all, String app, boolean onlyMessages) {
        List<Item> l = new ArrayList<>();
        String want = app == null ? null : Text.fold(app).trim();
        if (want != null && want.matches("zap|zapzap|whats|wpp")) want = "whatsapp";
        for (Item i : all) if ((!onlyMessages || i.message) && (want == null || Text.fold(i.app).contains(want) || Text.fold(i.who).contains(want))) l.add(i);
        l.sort((a, b) -> Long.compare(b.at, a.at));
        String what = onlyMessages ? "mensagem nova" : "notificação";
        if (l.isEmpty()) return "Nenhuma " + what + (app == null ? "" : " de " + app) + " na barra agora.";
        StringBuilder b = new StringBuilder(l.size() == 1 ? "Uma " + what + ":" : l.size() + (onlyMessages ? " mensagens novas:" : " notificações:"));
        for (Item i : l.subList(0, Math.min(MAX, l.size()))) {
            b.append("\n• ").append(i.app);
            if (secret(i)) b.append(": conteúdo reservado, veja na tela");
            else if (!i.who.isEmpty() || !i.text.isEmpty()) b.append(", ").append(Text.clip(i.who, 60)).append(i.who.isEmpty() || i.text.isEmpty() ? "" : ": ").append(Text.clip(i.text.replaceAll("\\s+", " "), 160));
        }
        if (l.size() > MAX) b.append("\nE mais ").append(l.size() - MAX).append(".");
        return b.toString();
    }

    /** Those of an app or a person, newest first; all when none is named. */
    private static List<Item> of(List<Item> all, String who) {
        String want = who == null ? null : Text.fold(who).trim();
        if (want != null && want.matches("zap|zapzap|whats|wpp")) want = "whatsapp";
        List<Item> l = new ArrayList<>();
        for (Item i : all) if (want == null || Text.fold(i.app).contains(want) || Text.fold(i.who).contains(want)) l.add(i);
        l.sort((a, b) -> Long.compare(b.at, a.at));
        return l;
    }

    public static String count(List<Item> all) {
        int messages = 0;
        for (Item i : all) if (i.message) messages++;
        return all.isEmpty() ? "Nenhuma notificação na barra agora." : (all.size() == 1 ? "É uma notificação" : "São " + all.size() + " notificações") + (messages == 0 ? ", nenhuma de mensagem." : ", " + messages + " de mensagem.");
    }

    public static String count(List<Item> all, String who) { return count(of(all, who)); }

    /** People first: what somebody wrote. Codes and banks are only counted. */
    public static String important(List<Item> all) {
        List<Item> people = new ArrayList<>();
        int kept = 0;
        for (Item i : all) if (secret(i)) kept++; else if (i.message) people.add(i);
        String rest = kept == 0 ? "" : "\nE " + (kept == 1 ? "uma reservada" : kept + " reservadas") + " (código, senha ou banco): veja na tela.";
        return (people.isEmpty() ? "Nenhuma mensagem de pessoa na barra agora." : describe(people, null, true)) + rest;
    }

    /** The newest from this app or person that may be read out; null when there is none. */
    public static Item last(List<Item> all, String who) {
        for (Item i : of(all, who)) if (!secret(i)) return i;
        return null;
    }

    /** The newest conversation that accepts an answer, from this person when one is named; null when none or more than one person fits. */
    public static Item toReply(List<Item> all, String name) {
        Item best = null;
        String want = name == null ? null : Text.fold(name).trim();
        for (Item i : all) {
            if (!i.canReply || !i.message || secret(i) || want != null && !(" " + Text.fold(i.who) + " ").contains(" " + want + " ")) continue;
            if (want != null && best != null && !Text.fold(best.who).equals(Text.fold(i.who))) return null;   // two people called Ana: never guess
            if (best == null || i.at > best.at) best = i;
        }
        return best;
    }
}
