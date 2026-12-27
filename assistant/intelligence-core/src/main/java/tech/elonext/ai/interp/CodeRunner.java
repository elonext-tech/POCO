package tech.elonext.ai.interp;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Capability 111: "roda este código: …" / "executa em python: …". Only the code written in the request itself is run,
 * in {@link MiniPy}; nothing a model suggested earlier, nothing downloaded. Code that reaches for the system (import,
 * open, os, subprocess, eval…) is refused with the reason before anything runs.
 */
public final class CodeRunner {
    public enum Kind { RAN, ERROR, REFUSED, EMPTY }

    public static final class Reply {
        public final Kind kind;
        public final String text;
        Reply(Kind kind, String text) { this.kind = kind; this.text = text; }
        @Override public String toString() { return kind + ": " + text; }
    }

    private CodeRunner() {}

    private static final Pattern HEAD = Pattern.compile(
        "(?:por favor,? )?(?:roda|rode|rodar|executa|execute|executar|interpreta|interprete|interpretar|testa|teste|corre)"
            + "(?: (?:este|esse|isto|isso|o|um|meu|aqui|ai|pra|para|mim|no|na|em|de|com|interpretador|isolado|seguinte|codigo|script|programa|trecho|python|por favor))*");
    private static final Pattern CODE_WORD = Pattern.compile("\\b(?:codigo|script|programa|trecho|python)\\b");
    private static final Set<String> SYSTEM = new HashSet<>(Arrays.asList(
        "import", "open", "os", "sys", "subprocess", "socket", "shutil", "pathlib", "eval", "exec", "compile", "__import__",
        "globals", "locals", "vars", "getattr", "setattr", "delattr", "input", "breakpoint", "requests", "urllib", "http"));
    private static final int SHOWN = 4_000;

    /** The code the request carries: null when it is not a request to run code, "" when it asks but brings no code. */
    public static String codeIn(String text) {
        if (text == null) return null;
        String t = text.trim();
        int cut = first(t.indexOf(':'), t.indexOf('\n'), t.indexOf("```"));
        String head = cut < 0 ? t : t.substring(0, cut);
        if (head.length() > 80) return null;
        String h = Normalizer.normalize(head, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
            .replaceAll("[.!?]+$", "").replaceAll("\\s+", " ").trim();
        if (!HEAD.matcher(h).matches() || !CODE_WORD.matcher(h).find()) return null;
        String body = cut < 0 ? "" : t.substring(cut);
        if (body.startsWith(":")) body = body.substring(1);
        return dedent(fences(body));
    }

    public static Reply handle(String text) {
        String code = codeIn(text);
        return code == null ? null : run(code);
    }

    public static Reply run(String code) {
        if (code == null || code.trim().isEmpty())
            return new Reply(Kind.EMPTY, "Mande o código na própria mensagem, por exemplo: \"roda este código: print(2 + 2)\". "
                + "Por segurança, só rodo o que você escreve aqui, no interpretador isolado; nunca código sugerido pelo modelo ou baixado.");
        Set<String> used = new LinkedHashSet<>(MiniPy.identifiers(code));
        used.retainAll(SYSTEM);
        if (!used.isEmpty())
            return new Reply(Kind.REFUSED, "Não executei: o interpretador do ELONEXT é isolado e não acessa o sistema (o código usa " + String.join(", ", used)
                + "). Não há import, arquivos, rede, os nem subprocess; ele roda só a linguagem básica: números, textos, listas, dicionários, if/while/for, funções e print.");
        MiniPy.Result r = MiniPy.run(code);
        StringBuilder sb = new StringBuilder();
        if (!r.ok()) {
            sb.append(r.error);
            if (!r.output.isEmpty()) sb.append("\nSaída até o erro:\n").append(clip(r.output));
            return new Reply(Kind.ERROR, sb.toString());
        }
        if (r.output.isEmpty() && r.value == null) return new Reply(Kind.RAN, "Rodei no interpretador isolado: o código terminou sem saída nem valor final.");
        sb.append("Rodei no interpretador isolado (sem acesso ao sistema).");
        if (!r.output.isEmpty()) sb.append("\nSaída:\n").append(clip(r.output.replaceAll("\\n$", "")));
        if (r.value != null) sb.append("\nValor final: ").append(clip(r.value));
        return new Reply(Kind.RAN, sb.toString());
    }

    private static int first(int... at) {
        int best = -1;
        for (int i : at) if (i >= 0 && (best < 0 || i < best)) best = i;
        return best;
    }

    private static String fences(String body) {
        int a = body.indexOf("```");
        if (a < 0) return body;
        int b = body.indexOf("```", a + 3), nl = body.indexOf('\n', a);
        if (b >= 0 && (nl < 0 || b < nl)) return body.substring(a + 3, b);
        if (nl < 0) return "";
        int close = body.indexOf("```", nl);
        return close < 0 ? body.substring(nl + 1) : body.substring(nl + 1, close);
    }

    private static String dedent(String body) {
        List<String> lines = new ArrayList<>(Arrays.asList(body.replace("\r", "").split("\n", -1)));
        boolean inline = !lines.isEmpty() && !lines.get(0).trim().isEmpty();
        if (inline) lines.set(0, lines.get(0).trim());   // code on the same line as the request: the rest keeps its indentation
        while (!lines.isEmpty() && lines.get(0).trim().isEmpty()) lines.remove(0);
        while (!lines.isEmpty() && lines.get(lines.size() - 1).trim().isEmpty()) lines.remove(lines.size() - 1);
        if (!inline) {
            int min = Integer.MAX_VALUE;
            for (String l : lines) {
                if (l.trim().isEmpty()) continue;
                int n = 0;
                while (n < l.length() && (l.charAt(n) == ' ' || l.charAt(n) == '\t')) n++;
                min = Math.min(min, n);
            }
            if (min != Integer.MAX_VALUE && min > 0)
                for (int i = 0; i < lines.size(); i++) lines.set(i, lines.get(i).length() >= min ? lines.get(i).substring(min) : "");
        }
        return String.join("\n", lines);
    }

    private static String clip(String s) { return s.length() <= SHOWN ? s : s.substring(0, SHOWN) + "… (cortado)"; }
}
