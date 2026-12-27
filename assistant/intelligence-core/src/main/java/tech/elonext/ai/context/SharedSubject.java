package tech.elonext.ai.context;

import tech.elonext.ai.security.InjectionGuard;
import tech.elonext.ai.security.Redactor;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Objetivo 18 (continuidade entre aplicativos), na arquitetura do próprio ELONEXT: o que o proprietário mandou de
 * outro app, pelo menu "Compartilhar" ou por "Perguntar ao ELONEXT" no texto selecionado (APIs oficiais do Android,
 * sem acessibilidade). Vira o assunto da conversa, com limite de tamanho e segredos redigidos ({@link Redactor}),
 * e vence depois de {@link #TTL_MS} ou quando o proprietário muda de assunto. Fica só na memória do processo:
 * nada disto vai para a memória permanente sem um pedido dele.
 */
public final class SharedSubject {
    /** Até onde o texto recebido é guardado (o resto é cortado). */
    public static final int MAX_CHARS = 1500;
    /** Mesmo prazo das referências da conversa ("isso"): dez minutos. */
    public static final long TTL_MS = Dialogue.WINDOW_MS;

    /** Pedidos que apontam para o assunto ("resume isso", "me lembra disso"); outro pedido é troca de assunto. */
    private static final Pattern POINTS = Pattern.compile("\\b(?:isso|isto|disso|disto|nisso|daquilo|aquilo|esse texto|este texto|essa mensagem|o texto|a mensagem)\\b");

    public final String fromApp, text;
    public final long at;

    private SharedSubject(String fromApp, String text, long at) { this.fromApp = fromApp; this.text = text; this.at = at; }

    /** O assunto pronto para a conversa, ou null quando não chegou texto. */
    public static SharedSubject of(String fromApp, String raw, long at) {
        if (raw == null) return null;
        String t = InjectionGuard.neutralize(Redactor.redact(raw)).replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]", " ").replaceAll("[ \\t]+", " ").trim();
        if (t.isEmpty()) return null;
        String app = fromApp == null ? "" : fromApp.replaceAll("[^A-Za-z0-9._ -]", "").trim();
        return new SharedSubject(app.isEmpty() ? "outro aplicativo" : Text.clip(app, 80), Text.clip(t, MAX_CHARS), at);
    }

    public boolean live(long now) { return now - at >= 0 && now - at <= TTL_MS; }

    /** True when a request of the owner still refers to this subject (normalized text). */
    public static boolean pointsAt(String norm) { return norm != null && POINTS.matcher(norm).find(); }

    /** O assunto em uma linha, para o frame da conversa. */
    public String headline() { return Text.clip(text.replaceAll("\\s+", " "), 200); }

    /** O que um app aprovado com "context.read" recebe: o texto redigido e o prazo, nunca de qual app veio. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", text);
        m.put("at", at);
        m.put("expiresAt", at + TTL_MS);
        return m;
    }
}
