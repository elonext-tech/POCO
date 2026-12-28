package tech.elonext.ai.reasoning;

import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Deterministic programming helpers (T44, objective 60): JSON check and formatting, Base64, hashes, regex test and a
 * static explanation of a code snippet. Nothing here runs code: the explanation reads the text only, and a regex runs
 * over the owner's sample with a time budget, so a pathological pattern stops instead of freezing the app.
 */
public final class DevTools {
    private DevTools() {}

    public static final int MAX_INPUT = 20_000, MAX_PATTERN = 300, REGEX_BUDGET_MS = 200;

    // Commands are read from the raw text (punctuation and case matter in code), with a folded prefix.
    private static final Pattern JSON_CMD = Pattern.compile("(?is)^\\s*(?:formata|formate|formatar|valida|valide|validar|confere|confira|arruma|arrume|organiza|organize)(?: (?:esse|este|o|meu|um))? json\\s*:?\\s*(.+)$");
    private static final Pattern B64_ENC = Pattern.compile("(?is)^\\s*(?:codifica|codifique|codificar|converte|converta|transforma|passa)(?: (?:isso|isto|o texto|esse texto))?(?: em| para| pra)? base ?64\\s*:?\\s*(.+)$");
    private static final Pattern B64_DEC = Pattern.compile("(?is)^\\s*(?:decodifica|decodifique|decodificar|decifra|traduz)(?: (?:esse|este|o))?(?: base ?64| do base ?64)\\s*:?\\s*(.+)$");
    private static final Pattern HASH = Pattern.compile("(?is)^\\s*(?:(?:calcula|calcule|gera|gere|qual (?:é|e) )\\s*(?:o )?)?(?:hash )?(sha-?256|sha-?1|sha-?512|md5)(?: hash)?(?: de| do texto| da frase)?\\s*:?\\s*(.+)$");
    private static final Pattern REGEX = Pattern.compile("(?is)^\\s*(?:testa|teste|testar|confere|confira|roda|aplica)(?: a| essa| esta)? (?:regex|express[aã]o regular)\\s*(?:/(.+?)/([imsx]*)|`(.+?)`)\\s*(?:em|no|na|sobre|contra)(?: o)?(?: texto)?\\s*:?\\s*(.+)$");
    private static final Pattern EXPLAIN = Pattern.compile("(?is)^\\s*(?:explica|explique|explicar|o que faz|oq faz|me explica|analisa|analise)(?: (?:esse|este|o|meu|um))?(?: trecho de)? c[oó]digo\\s*:?\\s*(.+)$");

    /** A reply for a programming request, or null when the text is not one. */
    public static String answer(String raw) {
        if (raw == null) return null;
        if (raw.length() > MAX_INPUT + 200) return looksLikeCommand(raw) ? "O texto passa de " + MAX_INPUT + " caracteres; mande um trecho menor." : null;
        Matcher m;
        if ((m = JSON_CMD.matcher(raw)).matches()) return json(m.group(1));
        if ((m = B64_DEC.matcher(raw)).matches()) return base64Decode(m.group(1).trim());
        if ((m = B64_ENC.matcher(raw)).matches()) return "Em Base64: " + Base64.getEncoder().encodeToString(m.group(1).trim().getBytes(StandardCharsets.UTF_8));
        if ((m = HASH.matcher(raw)).matches()) return hash(m.group(1), m.group(2).trim());
        if ((m = REGEX.matcher(raw)).matches()) return regex(m.group(1) != null ? m.group(1) : m.group(3), m.group(2) == null ? "" : m.group(2), m.group(4).trim());
        if ((m = EXPLAIN.matcher(raw)).matches()) return explain(m.group(1));
        return null;
    }

    private static boolean looksLikeCommand(String raw) {
        String head = raw.substring(0, Math.min(80, raw.length()));
        return JSON_CMD.matcher(head).find() || EXPLAIN.matcher(head).find() || HASH.matcher(head).find();
    }

    // ---- JSON ----

    public static String json(String text) {
        String t = text.trim();
        try {
            Object v = Json.parse(t);
            String kind = v instanceof Map ? "objeto com " + ((Map<?, ?>) v).size() + " campos" : v instanceof List ? "lista com " + ((List<?>) v).size() + " itens" : "valor simples";
            return "JSON válido (" + kind + "):\n" + pretty(v, 0);
        } catch (IllegalArgumentException e) {
            String msg = String.valueOf(e.getMessage());
            Matcher at = Pattern.compile(" at (\\d+)$").matcher(msg);
            if (at.find()) {
                int pos = Integer.parseInt(at.group(1));
                int line = 1, col = 1;
                for (int i = 0; i < pos && i < t.length(); i++) { if (t.charAt(i) == '\n') { line++; col = 1; } else col++; }
                return "JSON inválido na linha " + line + ", coluna " + col + " (" + reason(msg) + "): perto de \"" + Text.clip(t.substring(Math.max(0, pos - 12), Math.min(t.length(), pos + 12)).replace('\n', ' '), 40) + "\".";
            }
            return "JSON inválido (" + reason(msg) + ").";
        }
    }

    private static String reason(String msg) {
        String m = msg.replaceFirst("^json: ", "").replaceFirst(" at \\d+$", "");
        if (m.contains("trailing")) return "sobra texto depois do fim";
        if (m.contains("too deep")) return "aninhamento profundo demais";
        if (m.contains("unterminated") || m.contains("end")) return "terminou antes da hora";
        return m;
    }

    private static String pretty(Object v, int depth) {
        StringBuilder b = new StringBuilder();
        pretty(b, v, depth);
        return b.toString();
    }

    private static void pretty(StringBuilder b, Object v, int depth) {
        String pad = repeat("  ", depth + 1), end = repeat("  ", depth);
        if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            if (m.isEmpty()) { b.append("{}"); return; }
            b.append("{\n");
            int i = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                b.append(pad).append(Json.quote(String.valueOf(e.getKey()))).append(": ");
                pretty(b, e.getValue(), depth + 1);
                b.append(++i < m.size() ? ",\n" : "\n");
            }
            b.append(end).append('}');
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            if (l.isEmpty()) { b.append("[]"); return; }
            b.append("[\n");
            for (int i = 0; i < l.size(); i++) {
                b.append(pad);
                pretty(b, l.get(i), depth + 1);
                b.append(i + 1 < l.size() ? ",\n" : "\n");
            }
            b.append(end).append(']');
        } else b.append(Json.write(v));
    }

    private static String repeat(String s, int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(s); return b.toString(); }

    // ---- Base64 and hashes ----

    public static String base64Decode(String text) {
        String t = text.replaceAll("\\s+", "");
        byte[] bytes;
        try {
            bytes = t.contains("-") || t.contains("_") ? Base64.getUrlDecoder().decode(t) : Base64.getDecoder().decode(t);
        } catch (IllegalArgumentException e) {
            return "Isso não é Base64 válido: só letras, números, +, / e = no fim (ou - e _ na variante de URL).";
        }
        String s = new String(bytes, StandardCharsets.UTF_8);
        boolean printable = !s.contains("\uFFFD") && s.chars().allMatch(c -> c >= 32 || c == '\n' || c == '\r' || c == '\t');
        return printable ? "Decodificado: " + s : "Decodificado: " + bytes.length + " bytes que não são texto (hex " + Text.clip(hex(bytes), 64) + ").";
    }

    public static String hash(String algo, String text) {
        String a = algo.toUpperCase(Locale.ROOT).replace("-", "");
        String name = "MD5".equals(a) ? "MD5" : "SHA1".equals(a) ? "SHA-1" : "SHA512".equals(a) ? "SHA-512" : "SHA-256";
        try {
            String h = hex(MessageDigest.getInstance(name).digest(text.getBytes(StandardCharsets.UTF_8)));
            String note = "MD5".equals(name) || "SHA-1".equals(name) ? " Atenção: " + name + " serve para conferir arquivos, não para segurança." : "";
            return name + " (UTF-8) de \"" + Text.clip(text, 40) + "\": " + h + "." + note + " Para guardar senha, use um hash lento com sal (Argon2id), não este.";
        } catch (java.security.NoSuchAlgorithmException e) {
            return "Este aparelho não oferece " + name + ".";
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    // ---- Regex ----

    /** Thrown by {@link Budgeted} when matching takes longer than the budget (catastrophic backtracking). */
    static final class TooSlow extends RuntimeException {
        private static final long serialVersionUID = 1L;
        TooSlow() { super(null, null, false, false); }
    }

    /** A sample whose charAt checks a deadline: the regex engine reads it constantly, so a runaway match stops. */
    static final class Budgeted implements CharSequence {
        final CharSequence s; final long deadline;
        Budgeted(CharSequence s, long deadline) { this.s = s; this.deadline = deadline; }
        @Override public int length() { return s.length(); }
        @Override public char charAt(int i) { if (System.nanoTime() > deadline) throw new TooSlow(); return s.charAt(i); }
        @Override public CharSequence subSequence(int a, int b) { return new Budgeted(s.subSequence(a, b), deadline); }
        @Override public String toString() { return s.toString(); }
    }

    public static final int MAX_REGEX_SAMPLE = 5_000, MAX_UNBOUNDED = 6;

    /**
     * Static guard, checked before compiling: the time budget below works on the JVM, but Android's regex engine (ICU)
     * copies the text before matching, so on the phone this check is what stops the classic exponential shapes.
     */
    static String catastrophic(String p) {
        String q = p.replaceAll("\\\\.", "x").replaceAll("\\[(?:\\\\.|[^\\]])*\\]", "x");   // escapes and classes become one atom
        if (Pattern.compile("\\((?:\\?[:=!<]?)?[^()]*[+*][^()]*\\)[+*{]").matcher(q).find()) return "a expressão repete um grupo que já tem + ou * por dentro, como (a+)+.";
        if (Pattern.compile("\\((?:\\?:)?[^()]*\\|[^()]*\\)[+*{]").matcher(q).find()) return "a expressão repete um grupo com alternativas, como (a|aa)+.";
        int unbounded = 0;
        Matcher m = Pattern.compile("[+*]|\\{\\d+,\\}").matcher(q);
        while (m.find()) unbounded++;
        if (unbounded > MAX_UNBOUNDED) return "a expressão tem " + unbounded + " repetições sem limite (o máximo é " + MAX_UNBOUNDED + ").";
        return null;
    }

    public static String regex(String pattern, String flags, String sample) {
        if (pattern.length() > MAX_PATTERN) return "A expressão passa de " + MAX_PATTERN + " caracteres.";
        if (sample.length() > MAX_REGEX_SAMPLE) return "Para testar a expressão, mande até " + MAX_REGEX_SAMPLE + " caracteres de texto.";
        String risky = catastrophic(pattern);
        if (risky != null) return "Não testei: " + risky + " Isso pode travar o aparelho em textos longos (retrocesso catastrófico). Reescreva sem repetir um grupo que já se repete por dentro.";
        int f = 0;
        if (flags.contains("i")) f |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        if (flags.contains("m")) f |= Pattern.MULTILINE;
        if (flags.contains("s")) f |= Pattern.DOTALL;
        if (flags.contains("x")) f |= Pattern.COMMENTS;
        Pattern p;
        try {
            p = Pattern.compile(pattern, f);
        } catch (PatternSyntaxException e) {
            return "A expressão tem erro de sintaxe na posição " + Math.max(0, e.getIndex()) + ": " + e.getDescription() + ".";
        }
        Matcher m = p.matcher(new Budgeted(sample, System.nanoTime() + REGEX_BUDGET_MS * 1_000_000L));
        List<String> found = new ArrayList<>();
        int total = 0;
        try {
            while (m.find()) {
                total++;
                if (found.size() < 10) {
                    StringBuilder one = new StringBuilder("\"" + Text.clip(m.group(), 60) + "\" na posição " + m.start());
                    for (int g = 1; g <= m.groupCount() && g <= 5; g++) one.append(", grupo ").append(g).append(" = ").append(m.group(g) == null ? "vazio" : "\"" + Text.clip(m.group(g), 40) + "\"");
                    found.add(one.toString());
                }
                if (m.end() == m.start() && m.end() >= sample.length()) break;
                if (total >= 1000) break;
            }
        } catch (TooSlow e) {
            return "Parei o teste: a expressão levou mais de " + REGEX_BUDGET_MS + " ms neste texto (retrocesso catastrófico, como em (a+)+). Simplifique os grupos repetidos.";
        }
        if (total == 0) return "Nenhuma ocorrência de /" + pattern + "/ no texto.";
        StringBuilder b = new StringBuilder(total == 1 ? "1 ocorrência:" : total + (total >= 1000 ? "+" : "") + " ocorrências:");
        for (String s : found) b.append("\n- ").append(s);
        if (total > found.size()) b.append("\n- … e mais ").append(total - found.size());
        return b.toString();
    }

    // ---- Static explanation ----

    private static final Pattern[][] LANG = {
        {Pattern.compile("^\\s*(?:def |class \\w+(?:\\(.*\\))?:|import \\w+$|from \\w[\\w.]* import )", Pattern.MULTILINE)},
        {Pattern.compile("\\b(?:public|private|protected) (?:static )?(?:final )?[\\w<>\\[\\]]+ \\w+\\s*\\(|System\\.out\\.|\\bString\\[\\] args\\b")},
        {Pattern.compile("\\bfun \\w+\\s*\\(|\\bval \\w+\\s*[=:]|\\bvar \\w+\\s*:")},
        {Pattern.compile("\\bfunction\\b|=>|\\bconst \\w+\\s*=|\\blet \\w+\\s*=|console\\.log|document\\.")},
        {Pattern.compile("^#!/bin/(?:ba)?sh|^\\s*(?:echo|cd|ls|grep|export|sudo|apt|chmod|rm) ", Pattern.MULTILINE)},
        {Pattern.compile("(?i)\\b(?:select .+ from|insert into|update \\w+ set|delete from|create table)\\b")},
        {Pattern.compile("#include <|\\bint main\\s*\\(|printf\\s*\\(|std::")},
    };
    private static final String[] LANG_NAME = {"Python", "Java", "Kotlin", "JavaScript", "shell (bash)", "SQL", "C ou C++"};

    private static final String[][] RISKY = {
        {"(?i)\\brm\\s+-[a-z]*r[a-z]*f|\\brm\\s+-[a-z]*f[a-z]*r", "apaga arquivos e pastas sem perguntar (rm -rf)"},
        {"(?i)\\b(?:drop table|drop database|truncate table)\\b", "apaga tabelas ou o banco inteiro"},
        {"(?i)\\bdelete from \\w+\\s*;?\\s*$", "apaga todas as linhas da tabela (DELETE sem WHERE)"},
        {"\\beval\\s*\\(|\\bexec\\s*\\(|Runtime\\.getRuntime\\(\\)\\.exec|ProcessBuilder|os\\.system|subprocess\\.", "executa outro programa ou código montado na hora"},
        {"(?i)curl [^|]*\\|\\s*(?:ba)?sh|wget [^|]*\\|\\s*(?:ba)?sh", "baixa e executa um script da internet"},
        {"(?i)\\bsudo\\b|chmod\\s+777", "pede permissão de administrador ou abre a permissão de todos"},
        {"(?i)(?:password|senha|api[_-]?key|secret|token)\\s*[=:]\\s*[\"'][^\"']{4,}", "tem uma senha ou chave escrita no código"},
    };

    public static String explain(String code) {
        String c = code.trim();
        if (c.isEmpty()) return "Mande o código depois de \"explica esse código:\".";
        int best = -1, bestScore = 0;
        for (int i = 0; i < LANG.length; i++) {
            int score = 0;
            Matcher m = LANG[i][0].matcher(c);
            while (m.find() && score < 50) score++;
            if (score > bestScore) { bestScore = score; best = i; }
        }
        String lang = best < 0 ? null : LANG_NAME[best];
        String[] lines = c.split("\r?\n");
        int nonEmpty = 0;
        for (String l : lines) if (!l.trim().isEmpty()) nonEmpty++;
        List<String> parts = new ArrayList<>();
        parts.add((lang == null ? "Não reconheci a linguagem" : "Parece " + lang) + "; " + nonEmpty + (nonEmpty == 1 ? " linha" : " linhas") + " com conteúdo.");
        Set<String> functions = new LinkedHashSet<>();
        Matcher fm = Pattern.compile("\\bdef (\\w+)\\s*\\(|\\bfun (\\w+)\\s*\\(|\\bfunction (\\w+)\\s*\\(|\\b(?:const|let|var) (\\w+)\\s*=\\s*(?:async\\s*)?\\(?[\\w, ]*\\)?\\s*=>|(?:public|private|protected|static|\\bvoid|\\bint|\\bString|\\bboolean)[\\w<>\\[\\] ]* (\\w+)\\s*\\([^;{]*\\)\\s*(?:throws [\\w., ]+)?\\{").matcher(c);
        while (fm.find() && functions.size() < 8)
            for (int g = 1; g <= fm.groupCount(); g++) if (fm.group(g) != null && !"if".equals(fm.group(g)) && !"for".equals(fm.group(g)) && !"while".equals(fm.group(g))) { functions.add(fm.group(g)); break; }
        if (!functions.isEmpty()) parts.add("Define " + (functions.size() == 1 ? "a função " : "as funções ") + String.join(", ", functions) + ".");
        Set<String> imports = new LinkedHashSet<>();
        Matcher im = Pattern.compile("(?m)^\\s*(?:import ([\\w.*]+)|from ([\\w.]+) import|#include <([\\w./]+)>|(?:const|let|var) \\w+ = require\\(['\"]([^'\"]+)['\"]\\))").matcher(c);
        while (im.find() && imports.size() < 6)
            for (int g = 1; g <= im.groupCount(); g++) if (im.group(g) != null) { imports.add(im.group(g)); break; }
        if (!imports.isEmpty()) parts.add("Usa " + String.join(", ", imports) + ".");
        int loops = count(c, "\\b(?:for|while)\\b\\s*\\(?|\\.forEach\\(|\\bloop\\b"), ifs = count(c, "\\bif\\b|\\belif\\b|\\bswitch\\b|\\bwhen\\s*[({]|\\?\\s*[^:]+:"), returns = count(c, "\\breturn\\b");
        List<String> flow = new ArrayList<>();
        if (loops > 0) flow.add(loops == 1 ? "1 repetição" : loops + " repetições");
        if (ifs > 0) flow.add(ifs == 1 ? "1 decisão" : ifs + " decisões");
        if (returns > 0) flow.add(returns == 1 ? "1 retorno" : returns + " retornos");
        if (count(c, "\\btry\\b|\\bcatch\\b|\\bexcept\\b") > 0) flow.add("tratamento de erro");
        if (count(c, "\\bprint\\s*\\(|System\\.out\\.print|console\\.log|\\becho\\b|printf\\s*\\(|\\bprintln\\s*\\(") > 0) flow.add("escreve na tela");
        if (count(c, "\\bopen\\s*\\(|new File\\(|fs\\.\\w+|fopen\\s*\\(|\\bcat\\b|>\\s*\\w+\\.\\w+") > 0) flow.add("lê ou grava arquivo");
        if (count(c, "(?i)https?://|fetch\\s*\\(|requests\\.|HttpURLConnection|\\bcurl\\b|\\bwget\\b") > 0) flow.add("acessa a rede");
        if (!flow.isEmpty()) parts.add("Tem " + String.join(", ", flow) + ".");
        List<String> risk = new ArrayList<>();
        for (String[] r : RISKY) if (Pattern.compile(r[0], Pattern.MULTILINE).matcher(c).find()) risk.add(r[1]);
        if (!risk.isEmpty()) parts.add("Cuidado: " + String.join("; ", risk) + ".");
        parts.add("Li o texto do código sem executar nada.");
        return String.join(" ", parts);
    }

    private static int count(String s, String re) {
        Matcher m = Pattern.compile(re).matcher(s);
        int n = 0;
        while (m.find() && n < 999) n++;
        return n;
    }
}
