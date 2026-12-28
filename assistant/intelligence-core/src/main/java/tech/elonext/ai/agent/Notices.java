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
