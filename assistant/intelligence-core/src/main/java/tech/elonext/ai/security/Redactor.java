package tech.elonext.ai.security;

import java.util.regex.Pattern;

/** Scrubs secrets and personal identifiers before anything reaches a log or a diagnostics export. */
public final class Redactor {
    private Redactor() {}

    private static final Pattern[] PATTERNS = {
        Pattern.compile("(?i)(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|hf_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16})"),
        Pattern.compile("(?i)(senha|password|token|secret|api[_-]?key)\\s*[:=]\\s*\\S+"),
        // pt-BR phrasing (0.6.0): "minha senha é X", "a senha do wi-fi é X", "o pin é 1234".
        Pattern.compile("(?iu)\\b(senha|password|pin|token|c[oó]digo de acesso)(?:\\s+(?:d[aoe]s?|para|pra)\\s+[\\p{L}\\d-]+){0,3}\\s+(?:é|eh|e|seria|vale)\\s+\\S+"),
        Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
        Pattern.compile("\\b\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}\\b"),               // CPF
        Pattern.compile("\\b(?:\\d[ -]?){13,19}\\b"),                              // card-like numbers
        Pattern.compile("\\+?\\d{2}\\s?\\(?\\d{2}\\)?\\s?9?\\d{4}-?\\d{4}\\b"),     // BR phone
    };

    public static String redact(String s) {
        if (s == null) return "";
        String out = s;
        for (Pattern p : PATTERNS) out = p.matcher(out).replaceAll("[removido]");
        return out;
    }
}
