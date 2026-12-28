package tech.elonext.ai.code;

import tech.elonext.ai.reasoning.DevTools;
import tech.elonext.ai.util.Text;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Programming requests: check a snippet, explain an error report, list test cases, all worked out from the text; and an
 * instruction for the local model when the request is to write, fix or translate code. Nothing here runs code, and the
 * code the model writes is only shown.
 */
public final class CodeAssistant {
    private CodeAssistant() {}

    public static final int MAX_INPUT = 15_000;

    /** An answer worked out here, or, for the model, an instruction and what was found (also the answer when there is no model). */
    public static final class Reply {
        public final String answer, instruction;
        Reply(String answer, String instruction) { this.answer = answer; this.instruction = instruction; }
    }

    private static final String CODE = "(?:c[oó]digo|programa|script|fun[cç][aã]o|classe|trecho|m[eé]todo)", THIS = "(?:(?:ess[ea]|est[ea]|nesse|neste|nessa|nesta|desse|deste|dessa|desta|n?o|n?a|do|da|meu|minha|no meu|na minha|um|uma)\\s+)?";
    private static final Pattern CHECK = Pattern.compile("(?is)^\\s*(?:(?:voc[eê] )?(?:pode |consegue )?(?:analis[ae]r?|revis[ae]r?|verifi(?:ca|que|car)|confer[ei]r?|confira|che(?:ca|que|car)|acha|ache|achar|encontr[ae]r?|procur[ae]r?|v[eê] se tem|tem(?: algum)?|h[aá](?: algum)?)\\s+)(?:(?:o |os |um )?(?:erros?|problemas?|bugs?)\\s+(?:de sintaxe\\s+)?(?:em\\s+)?)?" + THIS + CODE + "\\s*[?:]*\\s*(.+)$");
    private static final Pattern WRONG = Pattern.compile("(?is)^\\s*(?:o que (?:est[aá]|t[aá]|tem de) errado (?:n?ess[ea]|n?est[ea]|com (?:ess[ea]|o|a|meu|minha)|no meu|na minha|n[oa]) " + CODE + "|qual (?:[eé] )?o (?:erro|problema|bug) (?:n?ess[ea]|n?est[ea]|d?ess[ea]|d[oa]|n[oa]) " + CODE + ")\\s*[?:]*\\s*(.+)$");
    private static final Pattern TESTS = Pattern.compile("(?is)^\\s*(?:me )?(?:cri[ae]r?|ger[ae]r?|escrev[ae]r?|suger[ei]r?|sugira|list[ae]r?|mont[ae]r?|fa[zcç]a?)(?: (?:pra|para) mim)?\\s+(?:os |uns |alguns )?(?:casos de testes?|testes)(?: unit[aá]rios)?\\s+(?:para|pra|d[eoa]|dess[ea]|dest[ea]|com)\\s+" + THIS + "(?:" + CODE + ")?\\s*:?\\s*(.+)$");
    private static final Pattern ERROR = Pattern.compile("(?is)^\\s*(?:(?:me )?(?:expli(?:ca|que|car)|analis[ae]|entend[ae]|traduz(?:a|ir)?)\\s+|o que (?:significa|quer dizer|[eé])\\s+|por ?que (?:deu|d[aá])\\s+)" + THIS + "(?:erro|exce[cç][aã]o|exception|stack ?trace|traceback|log|crash)\\s*[?:]*\\s*(.+)$");
    private static final Pattern WRITE = Pattern.compile("(?is)^\\s*(?:me )?(?:(corri[gj][aeir]+|consert[ae]r?|arrum[ae]r?|melhor[ae]r?|refator[ae]r?|otimiz[ae]r?|simplifi(?:ca|que|car)|coment[ae]r?|document[ae]r?|convert[aer]+|traduz(?:a|ir)?|pass[ae]r?|complet[ae]r?)\\s+" + THIS + CODE
        + "|(escrev[ae]r?|cri[ae]r?|fa[zcç]a?|ger[ae]r?|program[ae]r?|implement[ae]r?)\\s+(?:um|uma|o|a)\\s+(?:c[oó]digo|script|programa|fun[cç][aã]o|classe|m[eé]todo|regex|express[aã]o regular|consulta sql|p[aá]gina html))\\b.*$");

    /** @return null when this is not a programming request */
    public static Reply of(String raw) {
        if (raw == null || raw.length() > 16_000) return null;
        Matcher m;
        String text = raw.length() > MAX_INPUT ? raw.substring(0, MAX_INPUT) : raw;
        if ((m = ERROR.matcher(text)).matches() || ErrorReader.looksLike(text)) {
            String e = ErrorReader.explain(fences(ErrorReader.looksLike(text) || !m.matches() ? text : m.group(1)));
            if (e != null) return new Reply(e, null);
        }
        if ((m = TESTS.matcher(text)).matches()) { String t = tests(fences(m.group(1))); if (t != null) return new Reply(t, null); }
        if (((m = CHECK.matcher(text)).matches() || (m = WRONG.matcher(text)).matches()) && isCode(fences(m.group(1)))) return new Reply(check(fences(m.group(1))), null);
        if (WRITE.matcher(text).matches()) {
            String code = after(text);
            String found = code != null && isCode(code) ? check(code) : null;
            return new Reply(found == null ? null : found, instruction(code, found));
        }
        return null;
    }

    /** The words after the request, when they hold code: after a fence, the first line break or the first ": ". */
    private static String after(String text) {
        if (text.contains("```")) return fences(text);
        int nl = text.indexOf('\n'), colon = text.indexOf(": ");
        int cut = colon >= 0 && (nl < 0 || colon < nl) ? colon + 2 : nl >= 0 ? nl + 1 : -1;
        return cut < 0 || cut >= text.length() ? null : text.substring(cut);
    }

    static String fences(String s) {
        Matcher f = Pattern.compile("(?s)```[\\w+#-]*\\n?(.*?)(?:```|$)").matcher(s);
        return f.find() ? f.group(1) : s.trim().replaceAll("^`+|`+$", "");
    }

    /** A sentence after "tem erro no código" is not code: it takes marks of code or a language that is recognized. */
    static boolean isCode(String s) { return s.trim().length() > 3 && (CodeReader.language(s) != CodeReader.Language.UNKNOWN || s.matches("(?s).*[{};=()<>\\[\\]].*") && s.matches("(?s).*(?:[(){}\\[\\];]|==?).*\\w.*") && !s.trim().matches("[\\p{L}\\s,.?!()]+")); }

    public static String check(String code) {
        CodeReader.Language lang = CodeReader.language(code);
        if (lang == CodeReader.Language.JSON) return DevTools.json(code);
        List<CodeReader.Problem> p = CodeReader.problems(code, lang);
        StringBuilder b = new StringBuilder();
        if (p.isEmpty()) b.append("Não achei erro de escrita: parênteses, chaves e aspas fecham certo.");
        else {
            b.append(p.size() == 1 ? "Achei um problema:" : "Achei " + p.size() + " problemas:");
            for (CodeReader.Problem x : p) b.append("\n• ").append(x);
        }
        String about = DevTools.explain(code).replace(" Li o texto do código sem executar nada.", "");
        if (lang.label != null) about = about.replaceFirst("^(?:Não reconheci a linguagem|Parece [^;]+);", Matcher.quoteReplacement("Parece " + lang.label + ";"));
        return b.append("\n").append(about).append("\nLi sem executar: um erro de lógica pode não aparecer aqui.").toString();
    }

    // ---- test cases ----

    private static final Pattern PY_DEF = Pattern.compile("(?m)^\\s*(?:async )?def (\\w+)\\s*\\(([^)]*)\\)"), JS_DEF = Pattern.compile("\\bfunction\\s+(\\w+)\\s*\\(([^)]*)\\)|\\b(?:const|let|var)\\s+(\\w+)\\s*=\\s*(?:async\\s*)?\\(([^)]*)\\)\\s*(?::\\s*[\\w<>\\[\\]]+\\s*)?=>"),
        KT_DEF = Pattern.compile("\\bfun\\s+(?:<[^>]*>\\s*)?(?:\\w+\\.)?(\\w+)\\s*\\(([^)]*)\\)"), C_DEF = Pattern.compile("(?m)^\\s*(?:(?:public|private|protected|static|final|abstract|inline|virtual|async|override)\\s+)*(?!return\\b|new\\b|else\\b|throw\\b)[\\w<>\\[\\],.?*&]+(?:\\s+|\\s*[*&]\\s*)(\\w+)\\s*\\(([^);]*)\\)\\s*(?:const\\s*)?(?:throws [\\w., ]+)?\\s*\\{"),
        GO_DEF = Pattern.compile("\\bfunc\\s+(?:\\([^)]*\\)\\s*)?(\\w+)\\s*\\(([^)]*)\\)");

    /** Cases by the kind of each parameter; the expected result is left to the owner, because the text does not say it. */
    static String tests(String code) {
        CodeReader.Language lang = CodeReader.language(code);
        Pattern p = lang == CodeReader.Language.PYTHON ? PY_DEF : lang == CodeReader.Language.JAVASCRIPT || lang == CodeReader.Language.TYPESCRIPT || lang == CodeReader.Language.PHP ? JS_DEF
            : lang == CodeReader.Language.KOTLIN ? KT_DEF : lang == CodeReader.Language.GO ? GO_DEF : C_DEF;
        Matcher m = p.matcher(code);
        StringBuilder b = new StringBuilder();
        int functions = 0;
        while (m.find() && functions < 5) {
            String name = null, params = "";
            for (int g = 1; g < m.groupCount(); g += 2) if (m.group(g) != null) { name = m.group(g); params = m.group(g + 1) == null ? "" : m.group(g + 1).trim(); }
            if (name == null || name.matches("if|for|while|switch|catch|main|__\\w+__")) continue;
            functions++;
            int end = Math.min(code.length(), m.end() + 1500);
            String body = code.substring(m.end(), end);
            b.append(b.length() == 0 ? "" : "\n").append("Casos para ").append(name).append(":");
            int n = 1;
            b.append("\n").append(n++).append(". Caso comum: valores normais, com o resultado que você já conhece.");
            for (String raw : params.isEmpty() ? new String[0] : params.split(",(?![^<]*>)")) {
                String[] np = parameter(raw.trim(), lang);
                if (np == null) continue;
                for (String c : edges(np[1], np[0], body)) b.append("\n").append(n++).append(". ").append(np[0]).append(" ").append(c).append(".");
            }
            if (body.matches("(?s).*[/%]\\s*\\w+.*")) b.append("\n").append(n++).append(". Divisor igual a zero.");
            if (body.matches("(?s).*\\b(?:throw|raise)\\b.*")) b.append("\n").append(n++).append(". A entrada que provoca o erro previsto no código: confira que o erro acontece mesmo.");
            if (body.matches("(?s).*\\b(?:open|File|fetch|requests|Http\\w*|query|execute)\\b.*")) b.append("\n").append(n++).append(". Arquivo, internet ou banco indisponível: confira que a falha é tratada.");
            if (n == 2) b.append("\n").append(n).append(". Chamar duas vezes seguidas: confira que o resultado não muda.");
        }
        if (functions == 0) return null;
        return b.append("\nO código não diz o resultado esperado de cada caso; preencha antes de automatizar. Não executei nada.").toString();
    }

    /** {name, type or ""}. */
    private static String[] parameter(String raw, CodeReader.Language lang) {
        String s = raw.replaceAll("@\\w+\\s+|\\bfinal\\s+|\\bval\\s+|\\bvar\\s+|\\bconst\\s+", "").replaceFirst("=.*$", "").trim();
        if (s.isEmpty() || s.equals("self") || s.equals("cls") || s.equals("this") || s.equals("void") || s.startsWith("*") && lang == CodeReader.Language.PYTHON) return null;
        int colon = s.indexOf(':');
        if (colon > 0) return new String[] {s.substring(0, colon).replace("?", "").trim(), s.substring(colon + 1).trim()};
        String[] w = s.split("\\s+");
        if (w.length == 1) return new String[] {w[0].replaceAll("[^\\w]", ""), ""};
        return lang == CodeReader.Language.GO ? new String[] {w[0], w[1]} : new String[] {w[w.length - 1].replaceAll("[*&\\[\\]]", ""), s.substring(0, s.lastIndexOf(w[w.length - 1])).trim() + (s.endsWith("[]") ? "[]" : "")};
    }

    private static List<String> edges(String type, String name, String body) {
        String t = type.toLowerCase(Locale.ROOT);
        // No type written: the way the body uses it tells, when it does.
        if (t.isEmpty()) {
            String n = Pattern.quote(name);
            if (body.matches("(?s).*(?:\\blen\\(\\s*" + n + "|\\bin " + n + "\\b|\\b" + n + "\\.(?:length|map|forEach|push|append|filter)|\\b" + n + "\\[).*")) t = "list";
            else if (body.matches("(?s).*\\b" + n + "\\.(?:lower|upper|strip|split|trim|toLowerCase|toUpperCase|replace).*")) t = "str";
            else if (body.matches("(?s).*(?:\\b" + n + "\\s*[-*/%<>]|[-*/%<>]=?\\s*" + n + "\\b).*")) t = "int";
        }
        if (t.matches(".*(?:\\[\\]|list|array|set|map|dict|collection|vector|iterable|sequence).*")) return Arrays.asList("vazia", "com um item só", "com itens repetidos", t.matches(".*(?:list|array|\\[\\]).*") ? "grande, com milhares de itens" : "sem a chave procurada");
        if (t.matches(".*(?:str|char).*")) return Arrays.asList("vazio (\"\")", "só com espaços", "com acento e emoji (\"ação 🙂\")", "muito comprido");
        if (t.matches(".*(?:float|double|decimal|number).*")) return Arrays.asList("igual a 0", "negativo", "com casas decimais (0,1 + 0,2)", "muito grande");
        if (t.matches(".*(?:int|long|short|byte|uint).*")) return Arrays.asList("igual a 0", "igual a 1", "negativo", "no limite do tipo (o maior e o menor valor)");
        if (t.matches(".*bool.*")) return Arrays.asList("verdadeiro", "falso");
        if (t.matches(".*(?:date|time|instant).*")) return Arrays.asList("em 29 de fevereiro", "na virada do ano", "no futuro e no passado");
        return Arrays.asList("nulo ou ausente", "com um valor inválido");
    }

    // ---- the local model ----

    private static String instruction(String code, String found) {
        return "Pedido de programação. Responda em português. Escreva o código completo num bloco ``` com a linguagem indicada e, depois, explique em até três frases o que mudou ou como usar. "
            + "Use só bibliotecas que você tem certeza que existem; se faltar informação, diga o que assumiu. Não diga que executou ou testou o código.\n"
            + (found == null ? "" : "Verificação automática do código recebido (confiável):\n" + Text.clip(found, 900) + "\n");
    }
}
