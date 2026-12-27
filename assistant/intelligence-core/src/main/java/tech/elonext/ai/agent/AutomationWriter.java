package tech.elonext.ai.agent;

import tech.elonext.ai.util.Json;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Natural-language automations (objective 49, T39): the owner describes a command in words and the ELONEXT writes a
 * declarative plugin manifest for it ({@link Plugins}), installed DISABLED for the owner to review and turn on in
 * Integrações. Example: "cria uma automação chamada cozinha: quando eu perguntar quantos gramas tem x xícaras de
 * farinha, calcula x vezes 120".
 *
 * <p>The manifest is written by these rules, not by a model: the phrase is the owner's own words with the variable
 * ({@code x}, {@code y}, {@code n} or "número") turned into a slot, and the step is one of the existing read-only
 * tools picked by the verb ("calcula" → {@code math.evaluate}, "converte" → {@code units.convert}, "procura nas
 * minhas memórias" → {@code memory.search}, "procura nos documentos" → {@code knowledge.search}). The plugin
 * installer then validates it like any other manifest. Nothing runs until the owner enables it.
 */
public final class AutomationWriter {
    public static final class Draft {
        public final String manifest, name, phrase, tool, refusal;
        Draft(String manifest, String name, String phrase, String tool, String refusal) {
            this.manifest = manifest; this.name = name; this.phrase = phrase; this.tool = tool; this.refusal = refusal;
        }
    }

    private static final Pattern ASK = Pattern.compile("^(?:cria|crie|criar|faz|faca|fazer|monta|monte|montar|grava|grave|salva|salve)(?: uma| a)? automacao"
        + "(?: chamada ([a-z0-9 ]{2,30}?))?:? (?:quando|sempre que|se) eu (?:disser|falar|perguntar|pedir) (.+?)(?:,| entao| voce)? "
        + "(calcula|calcule|calcular|faz a conta|faca a conta|converte|converta|converter|procura nas minhas memorias|procure nas minhas memorias|busca nas minhas memorias|procura nos (?:meus )?documentos|procure nos (?:meus )?documentos|busca nos (?:meus )?documentos) (.+)$");
    private static final Pattern VAR = Pattern.compile("\\b(x|y|n|numero)\\b");

    public static boolean looksLike(String norm) { return norm.matches("^(?:cria|crie|criar|faz|faca|fazer|monta|monte|montar|grava|grave|salva|salve)(?: uma| a)? automacao\\b.*"); }

    /** A draft manifest from the owner's normalized words, or a refusal saying what is missing; null if not an automation request. */
    public static Draft write(String norm) {
        if (!looksLike(norm)) return null;
        Matcher m = ASK.matcher(norm);
        if (!m.matches())
            return refuse("Para criar uma automação, diga a frase e o que fazer, com x no lugar do número. Exemplo: \"cria uma automação chamada cozinha: quando eu perguntar quantos gramas tem x xícaras de farinha, calcula x vezes 120\". Posso calcular, converter ou procurar nas suas memórias e nos documentos.");
        String name = m.group(1) == null ? null : m.group(1).trim();
        String phraseWords = m.group(2).trim(), verb = m.group(3), rest = m.group(4).trim();
        Set<String> vars = new LinkedHashSet<>();
        Matcher vm = VAR.matcher(phraseWords);
        while (vm.find()) vars.add(vm.group(1));
        if (vars.size() > 2) return refuse("Use no máximo duas variáveis (x e y).");
        String phrase = VAR.matcher(phraseWords).replaceAll("{$1}");
        int fixed = 0;
        for (String w : phrase.split(" ")) if (!w.startsWith("{")) fixed++;
        if (fixed < 2) return refuse("A frase precisa de pelo menos duas palavras fixas além da variável.");
        if (phrase.length() > Plugins.MAX_PHRASE) return refuse("A frase pode ter até " + Plugins.MAX_PHRASE + " letras.");
        String tool, argName, argValue;
        if (verb.startsWith("calcul") || verb.contains("conta")) {
            tool = "math.evaluate"; argName = "expression";
            argValue = arithmetic(rest);
            if (argValue == null) return refuse("Não entendi a conta \"" + rest + "\". Use números, x, mais, menos, vezes, dividido por e parênteses.");
        } else if (verb.startsWith("convert")) {
            tool = "units.convert"; argName = "query"; argValue = VAR.matcher(rest).replaceAll("{$1}");
        } else if (verb.contains("memorias")) {
            tool = "memory.search"; argName = "query"; argValue = VAR.matcher(rest).replaceAll("{$1}");
        } else {
            tool = "knowledge.search"; argName = "query"; argValue = VAR.matcher(rest).replaceAll("{$1}");
        }
        Matcher used = Plugins.SLOT.matcher(argValue);
        while (used.find()) if (!vars.contains(used.group(1))) return refuse("A variável " + used.group(1) + " aparece no que fazer, mas não na frase.");
        if (name == null) {
            String[] w = phrase.replaceAll("\\{[a-z]+\\}", " ").trim().split(" +");
            name = String.join(" ", Arrays.copyOf(w, Math.min(3, w.length)));
        }
        String slug = name.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        if (slug.isEmpty()) slug = "automacao";
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", Collections.singletonMap(argName, argValue));
        Map<String, Object> cmd = new LinkedHashMap<>();
        cmd.put("phrase", phrase);
        cmd.put("steps", Collections.singletonList(step));
        Map<String, Object> man = new LinkedHashMap<>();
        man.put("format", "elonext-plugin");
        man.put("id", "tech.elonext.dono." + slug);
        man.put("name", Character.toUpperCase(name.charAt(0)) + name.substring(1));
        man.put("version", "1.0.0");
        man.put("description", "Automação criada pelo dono em palavras: \"" + phrase + "\"");
        man.put("permissions", Collections.singletonList(tool));
        man.put("minApp", "0.2.0");
        man.put("commands", Collections.singletonList(cmd));
        return new Draft(Json.write(man), (String) man.get("name"), phrase, tool, null);
    }

    /** "x vezes 120 mais 3" → "{x} * 120 + 3"; null when a word is not part of arithmetic. */
    static String arithmetic(String words) {
        String s = " " + words + " ";
        s = s.replace(" dividido por ", " / ").replace(" multiplicado por ", " * ").replace(" vezes ", " * ").replace(" mais ", " + ")
            .replace(" menos ", " - ").replace(" elevado a ", " ^ ").replace(" por cento ", " % ").replace(",", ".");
        s = VAR.matcher(s).replaceAll("{$1}").trim().replaceAll(" +", " ");
        return s.matches("[0-9.+\\-*/^%() {}a-z]+") && !s.replaceAll("\\{[a-z]+\\}", "").matches(".*[a-z].*") ? s : null;
    }

    private static Draft refuse(String why) { return new Draft(null, null, null, null, why); }
}
