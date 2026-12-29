package tech.elonext.ai.code;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads source code as text, never running it: which language it looks like and the slips that show in the text alone
 * (a bracket or quote left open, a missing ':' or ';', '=' where a comparison was meant). Strings and comments are masked
 * first, so a bracket inside them does not count. What cannot be told from the text is not claimed.
 */
public final class CodeReader {
    private CodeReader() {}

    public enum Language {
        PYTHON("Python"), JAVA("Java"), KOTLIN("Kotlin"), JAVASCRIPT("JavaScript"), TYPESCRIPT("TypeScript"), CSHARP("C#"), C("C ou C++"),
        GO("Go"), PHP("PHP"), SQL("SQL"), SHELL("shell (bash)"), HTML("HTML"), CSS("CSS"), JSON("JSON"), UNKNOWN(null);
        public final String label;
        Language(String l) { label = l; }
    }

    /** One slip, with the 1-based line where it shows. */
    public static final class Problem {
        public final int line; public final String text;
        Problem(int line, String text) { this.line = line; this.text = text; }
        @Override public String toString() { return "Linha " + line + ": " + text; }
    }

    // ---- language ----

    private static final Object[][] CLUES = {   // language, weight, pattern
        {Language.PYTHON, 3, "(?m)^\\s*(?:def \\w+\\(.*\\).*:|class \\w+.*:|elif .*:|from [\\w.]+ import |except\\b.*:)"},
        {Language.PYTHON, 2, "(?m)^\\s*(?:import \\w+(?: as \\w+)?\\s*$|if .*:\\s*$|for \\w+ in .*:|while .*:\\s*$)|\\bself\\.|__name__"},
        {Language.PYTHON, 1, "\\bprint\\(|\\bNone\\b|\\bTrue\\b|(?m)^\\s*def \\w+"},
        {Language.JAVA, 3, "\\bpublic (?:static |final |abstract )*(?:class|interface|enum|void)\\b|System\\.out\\.|\\bString\\[\\] \\w+|(?m)^import java[.x]|@Override"},
        {Language.JAVA, 1, "\\b(?:private|protected|public) [\\w<>\\[\\]]+ \\w+\\s*[(;=]|\\bnew \\w+(?:<.*>)?\\(|\\b(?:int|String|boolean|double|long) \\w+\\s*[=;]"},
        {Language.KOTLIN, 3, "\\bfun (?:<.*> )?[\\w.]+\\(|\\bval \\w+\\s*[:=]|\\bcompanion object\\b|\\bdata class\\b|(?m)^\\s*var \\w+\\s*:\\s*[A-Z]"},
        {Language.JAVASCRIPT, 2, "\\bfunction\\b\\s*\\w*\\s*\\(|=>|\\b(?:const|let) [\\w{\\[]|console\\.log|document\\.|\\brequire\\(|===|\\bmodule\\.exports"},
        {Language.TYPESCRIPT, 4, "(?<!public )\\binterface \\w+ \\{|(?:const|let|function) \\w+(?:\\(.*\\))?\\s*:\\s*(?:string|number|boolean|void|any|Promise<)|\\b\\w+\\s*:\\s*(?:string|number|boolean)\\b\\s*[,;)=]"},
        {Language.CSHARP, 4, "(?m)^\\s*using System|\\bnamespace [\\w.]+|Console\\.Write"},
        {Language.C, 4, "(?m)^\\s*#\\s*include\\b|\\bstd::|\\bint main\\s*\\(|\\bprintf\\s*\\("},
        {Language.GO, 4, "(?m)^package \\w+\\s*$|\\bfunc (?:\\(\\w+ \\*?\\w+\\) )?\\w+\\(|\\bfmt\\.Print"},
        {Language.PHP, 5, "<\\?php|\\$\\w+\\s*=(?!=)|\\becho \\$"},
        {Language.SQL, 4, "(?i)\\bselect\\b[\\s\\S]+?\\bfrom\\b|\\binsert into\\b|\\bupdate \\w+ set\\b|\\bcreate table\\b|\\bdelete from\\b"},
        {Language.SHELL, 4, "(?m)^#!.*\\b(?:ba|z)?sh\\b"},
        {Language.SHELL, 1, "(?m)^\\s*(?:echo|cd|ls|grep|export|sudo|apt|chmod|rm|mkdir|fi|done)\\b(?!\\s*\\()"},
        {Language.HTML, 5, "(?i)<!doctype html|<html|<(?:div|body|head|p|span|table|ul|script)\\b[^>]*>"},
        {Language.CSS, 3, "(?m)^\\s*[.#]?[\\w-]+(?:[ ,>:.#][^{};]*)?\\s*\\{\\s*$[\\s\\S]*?^\\s*(?!default\\b)[a-z-]+\\s*:\\s*[^;{]+;"},
    };
    private static final Pattern[] CLUE_RE = new Pattern[CLUES.length];
    static { for (int i = 0; i < CLUES.length; i++) CLUE_RE[i] = Pattern.compile((String) CLUES[i][2]); }

    public static Language language(String code) {
        String c = code.trim();
        if (c.startsWith("{") && c.endsWith("}") || c.startsWith("[") && c.endsWith("]")) {
            try { tech.elonext.ai.util.Json.parse(c); return Language.JSON; } catch (IllegalArgumentException e) { if (c.matches("(?s)[{\\[]\\s*\"[^\"]*\"\\s*[:,].*")) return Language.JSON; }
        }
        c = c.replaceAll("\"(?:[^\"\\\\\n]|\\\\.)*\"", "\"\"");   // SQL or HTML inside a string is not the language of the code
        Map<Language, Integer> score = new EnumMap<>(Language.class);
        for (int i = 0; i < CLUES.length; i++) {
            int n = 0;
            Matcher m = CLUE_RE[i].matcher(c);
            while (n < 6 && m.find()) n++;
            if (n > 0) score.merge((Language) CLUES[i][0], n * (Integer) CLUES[i][1], Integer::sum);
        }
        Language best = Language.UNKNOWN;
        int top = 0;
        for (Map.Entry<Language, Integer> e : score.entrySet()) if (e.getValue() > top) { top = e.getValue(); best = e.getKey(); }
        // TypeScript is JavaScript with types: both add up.
        if (best == Language.JAVASCRIPT && score.containsKey(Language.TYPESCRIPT)) return Language.TYPESCRIPT;
        return best;
    }

    // ---- masking ----

    /** The code with the inside of strings and comments blanked (same length and lines) and what was left open. */
    static final class Masked {
        final char[] text; final List<Problem> open = new ArrayList<>();
        Masked(int n) { text = new char[n]; }
        String[] lines() { return new String(text).split("\n", -1); }
    }

    private static boolean cLike(Language l) {
        switch (l) { case JAVA: case KOTLIN: case JAVASCRIPT: case TYPESCRIPT: case CSHARP: case C: case GO: case PHP: case CSS: return true; default: return false; }
    }

    static Masked mask(String code, Language lang) {
        String s = code.replace("\r\n", "\n").replace('\r', '\n');
        Masked m = new Masked(s.length());
        s.getChars(0, s.length(), m.text, 0);
        boolean hash = lang == Language.PYTHON || lang == Language.SHELL || lang == Language.PHP, slash = cLike(lang), dash = lang == Language.SQL;
        boolean triple = lang == Language.PYTHON || lang == Language.JAVA || lang == Language.KOTLIN;
        boolean js = lang == Language.JAVASCRIPT || lang == Language.TYPESCRIPT;
        int line = 1;
        char before = '\n';   // last character that is code, to tell a regex from a division
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') { line++; continue; }
            int end = -1;
            if (hash && c == '#' || slash && lang != Language.CSS && s.startsWith("//", i) || dash && s.startsWith("--", i)) {
                end = s.indexOf('\n', i);
                if (end < 0) end = s.length();
                blank(m.text, i, end);
                i = end - 1;
                continue;
            }
            if ((slash || dash) && s.startsWith("/*", i)) {
                end = s.indexOf("*/", i + 2);
                if (end < 0) { m.open.add(new Problem(line, "o comentário aberto com /* não foi fechado com */.")); blank(m.text, i, s.length()); break; }
                line += count(s, i, end);
                blank(m.text, i, end + 2);
                i = end + 1;
                continue;
            }
            if (js && c == '/' && "(,=:[!&|?{};\n".indexOf(before) >= 0) {   // a regular expression literal
                boolean inClass = false;
                int k = i + 1;
                for (; k < s.length() && s.charAt(k) != '\n'; k++) {
                    char x = s.charAt(k);
                    if (x == '\\') k++;
                    else if (x == '[') inClass = true;
                    else if (x == ']') inClass = false;
                    else if (x == '/' && !inClass) break;
                }
                if (k < s.length() && s.charAt(k) == '/') { blank(m.text, i + 1, k); i = k; before = '/'; continue; }
            }
            boolean quote = c == '"' || c == '\'' || c == '`' && (js || lang == Language.GO);
            if (quote) {
                String q = String.valueOf(c);
                if (triple && c != '`' && s.startsWith(q + q + q, i) && (c == '"' || lang == Language.PYTHON)) {
                    end = s.indexOf(q + q + q, i + 3);
                    if (end < 0) { m.open.add(new Problem(line, "o texto aberto com " + q + q + q + " não foi fechado.")); blank(m.text, i, s.length()); break; }
                    line += count(s, i, end);
                    blank(m.text, i + 1, end + 3);   // the closing line must not look like code at its own indent
                    i = end + 2;
                    before = c;
                    continue;
                }
                boolean multi = c == '`' || lang == Language.SQL || lang == Language.SHELL || lang == Language.PHP;
                int k = i + 1, start = line;
                for (; k < s.length(); k++) {
                    char x = s.charAt(k);
                    if (x == '\\' && lang != Language.SQL && !(c == '`' && lang == Language.GO)) { k++; continue; }
                    if (x == '\n') { if (!multi) break; line++; }
                    if (x == c) break;
                }
                if (k >= s.length() || s.charAt(k) != c) {
                    m.open.add(new Problem(start, "as aspas " + c + " abertas aqui não foram fechadas."));
                    blank(m.text, i + 1, Math.min(k, s.length()));
                    if (k >= s.length()) break;
                    i = k - 1;
                    continue;
                }
                blank(m.text, i + 1, k);
                i = k;
            }
            if (!Character.isWhitespace(c)) before = c;
        }
        return m;
    }

    private static void blank(char[] t, int from, int to) { for (int i = from; i < to && i < t.length; i++) if (t[i] != '\n') t[i] = ' '; }
    private static int count(String s, int from, int to) { int n = 0; for (int i = from; i < to; i++) if (s.charAt(i) == '\n') n++; return n; }

    // ---- problems ----

    public static final int MAX_PROBLEMS = 12;

    public static List<Problem> problems(String code, Language lang) {
        List<Problem> out = new ArrayList<>();
        if (lang == Language.JSON || lang == Language.UNKNOWN && code.trim().isEmpty()) return out;
        if (lang == Language.HTML) { tags(code, out); return clip(out); }
        Masked m = mask(code, lang);
        out.addAll(m.open);
        String[] lines = m.lines();
        // An open quote or comment hides the brackets after it: say the first cause only.
        if (m.open.isEmpty() && lang != Language.SHELL) brackets(lines, out);
        if (lang == Language.PYTHON) python(lines, code.replace("\r\n", "\n").split("\n", -1), out);
        if (lang == Language.JAVA || lang == Language.C || lang == Language.CSHARP) semicolons(lines, out);
        if (cLike(lang) && lang != Language.CSS && lang != Language.GO) each(lines, ASSIGNED, "dentro do if há um = (atribuição); para comparar use ==.", out);
        if (lang == Language.JAVA) each(lines, TEXT_EQUALS, "texto comparado com ==; em Java use .equals(...).", out);
        if (lang == Language.SQL) for (int i = 0; i < lines.length; i++)
            if (Pattern.compile("(?i)\\b(?:select|,)\\s*,|,\\s*(?:from|where|\\))").matcher(lines[i]).find()) out.add(new Problem(i + 1, "há uma vírgula sobrando."));
        out.sort(Comparator.comparingInt((Problem p) -> p.line));
        return clip(out);
    }

    private static List<Problem> clip(List<Problem> l) { return l.size() > MAX_PROBLEMS ? new ArrayList<>(l.subList(0, MAX_PROBLEMS)) : l; }

    private static final Pattern ASSIGNED = Pattern.compile("\\b(?:if|while)\\s*\\(\\s*!?[\\w.$]+\\s*=\\s*(?:[\\w\"'-][\\w .\"'-]*)\\)"), TEXT_EQUALS = Pattern.compile("[=!]=\\s*\"[^\"]*\"(?!\\s*\\.)|\"\\s*[=!]=");

    private static void each(String[] lines, Pattern p, String text, List<Problem> out) {
        for (int i = 0; i < lines.length; i++) if (p.matcher(lines[i]).find()) out.add(new Problem(i + 1, text));
    }

    private static void brackets(String[] lines, List<Problem> out) {
        ArrayDeque<int[]> open = new ArrayDeque<>();   // {character, line}
        for (int i = 0; i < lines.length; i++)
            for (char c : lines[i].toCharArray()) {
                if ("([{".indexOf(c) >= 0) open.push(new int[] {c, i + 1});
                int k = ")]}".indexOf(c);
                if (k < 0) continue;
                if (open.isEmpty()) { out.add(new Problem(i + 1, "há um " + c + " sobrando, sem o " + "([{".charAt(k) + " correspondente.")); return; }
                int[] o = open.pop();
                if (o[0] != "([{".charAt(k)) {
                    out.add(new Problem(i + 1, "fecha com " + c + ", mas o que está aberto é o " + (char) o[0] + " da linha " + o[1] + "."));
                    return;   // after a mismatch the rest of the count is a guess
                }
            }
        // Innermost first: that is usually where the closing one is missing.
        for (int n = 0; !open.isEmpty() && n < 3; n++) { int[] o = open.pop(); out.add(new Problem(o[1], "o " + (char) o[0] + " aberto aqui não foi fechado.")); }
    }

    private static final Pattern BLOCK = Pattern.compile("^\\s*(?:async\\s+)?(def|class|if|elif|else|for|while|try|except|finally|with)\\b(.*)$");

    private static void python(String[] lines, String[] raw, List<Problem> out) {
        int depth = 0;
        boolean tabs = false, spaces = false, continued = false;
        int previousIndent = 0;
        boolean opens = false;
        int opened = 0;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            boolean top = depth == 0 && !continued;
            if (top && !l.trim().isEmpty()) {
                String lead = raw[i].substring(0, raw[i].length() - raw[i].replaceFirst("^[ \\t]+", "").length());
                tabs |= lead.indexOf('\t') >= 0;
                spaces |= lead.indexOf(' ') >= 0;
                if (opens && lead.length() <= previousIndent) out.add(new Problem(opened, "falta o bloco com recuo (indentação) depois dos dois-pontos."));
                else if (!opens && lead.length() > previousIndent) out.add(new Problem(i + 1, "recuo maior sem um bloco aberto antes (faltou \":\" ou sobrou espaço)."));
                previousIndent = lead.length();
                opens = false;
            }
            int colon = -1;
            for (int k = 0; k < l.length(); k++) {
                char c = l.charAt(k);
                if ("([{".indexOf(c) >= 0) depth++;
                else if (")]}".indexOf(c) >= 0) depth = Math.max(0, depth - 1);
                else if (c == ':' && depth == 0) colon = k;
            }
            continued = l.trim().endsWith("\\");
            if (depth == 0 && !continued && l.trim().endsWith(":")) { opens = true; opened = i + 1; if (!top) previousIndent = Math.min(previousIndent, raw[i].length() - raw[i].replaceFirst("^[ \\t]+", "").length()); }
            Matcher b = BLOCK.matcher(l);
            if (top && b.matches() && depth == 0 && !continued && colon < 0 && !(b.group(2).trim().startsWith("=") || b.group(2).trim().startsWith("(") && !b.group(1).matches("if|while|elif"))) {
                out.add(new Problem(i + 1, "falta o \":\" no fim da linha do " + b.group(1) + "."));
                opens = true; opened = i + 1;
            }
            if (top && l.matches("\\s*(?:if|elif|while)\\s+[\\w.]+\\s*=\\s*[^=].*")) out.add(new Problem(i + 1, "dentro da condição há um = (atribuição); para comparar use ==."));
            if (top && l.matches("\\s*print\\s+[\"'\\w].*")) out.add(new Problem(i + 1, "no Python 3 o print usa parênteses: print(...)."));
            if (top && l.matches("\\s*def .*=\\s*(?:\\[\\s*\\]|\\{\\s*\\}).*")) out.add(new Problem(i + 1, "lista ou dicionário como valor padrão é compartilhado entre as chamadas; use None e crie dentro da função."));
        }
        if (opens) out.add(new Problem(opened, "falta o bloco com recuo (indentação) depois dos dois-pontos."));
        if (tabs && spaces) out.add(new Problem(1, "o recuo mistura tabulação e espaços; use só espaços."));
    }

    private static final Pattern STATEMENT = Pattern.compile("^(?:return\\b.*|throw .*|break|continue|(?:final )?[\\w<>\\[\\], .*]+?(?:\\s*[+\\-*/]?=(?!=)).*[\\w)\\]\"']|[\\w.]+\\(.*\\))$");

    /** Only complete statements followed by something that cannot continue them: a doubt is not reported. */
    private static void semicolons(String[] lines, List<Problem> out) {
        int depth = 0;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            int before = depth;
            for (char c : lines[i].toCharArray()) if (c == '(' || c == '[') depth++; else if (c == ')' || c == ']') depth = Math.max(0, depth - 1);
            if (before != 0 || depth != 0 || l.isEmpty() || l.startsWith("@") || l.startsWith("#") || l.matches("(?:if|for|while|else|switch|do|catch|try|synchronized|using|foreach)\\b.*")) continue;
            if (!l.matches(".*[\\w)\\]\"']") || !STATEMENT.matcher(l).matches()) continue;
            int k = i + 1;
            while (k < lines.length && lines[k].trim().isEmpty()) k++;
            String next = k < lines.length ? lines[k].trim() : "}";
            if (next.matches("[{.+\\-*/&|?:,)\\]=<>%].*") || next.startsWith("throws") || next.startsWith("instanceof")) continue;
            if (l.matches("[\\w.]+\\(.*\\)") && next.startsWith("}") && l.matches("[A-Z_0-9]+\\(.*")) continue;   // the last constant of an enum
            out.add(new Problem(i + 1, "parece faltar o ; no fim da linha."));
        }
    }

    private static final Set<String> VOID = new HashSet<>(Arrays.asList("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr", "!doctype"));

    private static void tags(String code, List<Problem> out) {
        String s = code.replace("\r\n", "\n");
        // Comments, scripts and styles are blanked but keep their lines.
        Matcher skip = Pattern.compile("(?is)(<!--.*?-->)|<(script|style)\\b[^>]*>(.*?)</\\2>").matcher(s);
        char[] t = s.toCharArray();
        while (skip.find()) { int g = skip.group(1) != null ? 1 : 3; blank(t, skip.start(g), skip.end(g)); }
        s = new String(t);
        ArrayDeque<Object[]> open = new ArrayDeque<>();
        Matcher m = Pattern.compile("<(/?)([!A-Za-z][\\w-]*)(?:\"[^\"]*\"|'[^']*'|[^'\">])*?(/?)>").matcher(s);
        while (m.find()) {
            String name = m.group(2).toLowerCase(Locale.ROOT);
            int line = count(s, 0, m.start()) + 1;
            if (VOID.contains(name) || !m.group(3).isEmpty()) continue;
            if (m.group(1).isEmpty()) { open.push(new Object[] {name, line}); continue; }
            while (!open.isEmpty() && !open.peek()[0].equals(name) && ((String) open.peek()[0]).matches("p|li|td|th|tr|option|dt|dd")) open.pop();   // HTML closes these by itself
            if (open.isEmpty() || !open.peek()[0].equals(name)) {
                out.add(new Problem(line, "</" + name + "> fecha uma marca que não é a última aberta" + (open.isEmpty() ? "." : " (<" + open.peek()[0] + "> da linha " + open.peek()[1] + ").")));
                return;
            }
            open.pop();
        }
        for (Object[] o : open) if (!((String) o[0]).matches("html|body|head|p|li|td|th|tr|option|dt|dd")) out.add(new Problem((Integer) o[1], "<" + o[0] + "> não foi fechada."));
    }
}
