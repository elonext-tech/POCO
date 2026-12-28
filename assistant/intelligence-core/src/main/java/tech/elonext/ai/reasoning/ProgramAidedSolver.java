package tech.elonext.ai.reasoning;

import tech.elonext.ai.context.PromptBuilder;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.language.Entities;
import tech.elonext.ai.util.Json;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;

/**
 * Program-aided reasoning for word problems (§11): the model only translates the problem into one arithmetic
 * expression, under a GBNF grammar that admits nothing else ({"expressao": "..."} or {"falta": "..."}).
 * The {@link MathEngine} computes it, and a verifier rejects an expression that uses numbers absent from the
 * problem (other than a few unit constants). The model proposes; the executor validates; the tool computes;
 * the verifier confirms. Free generation is the fallback when the proposal is rejected.
 */
public final class ProgramAidedSolver {
    private ProgramAidedSolver() {}

    public enum Status { SOLVED, MISSING, REJECTED }

    public static final class Outcome {
        public final Status status; public final String expression, missing, reason; public final BigDecimal value;
        public final long millis;
        Outcome(Status s, String expression, BigDecimal value, String missing, String reason, long millis) {
            status = s; this.expression = expression; this.value = value; this.missing = missing; this.reason = reason; this.millis = millis;
        }
        @Override public String toString() { return status + (expression != null ? " " + expression : "") + (value != null ? " = " + MathEngine.format(value) : "") + (missing != null ? " falta: " + missing : "") + (reason != null ? " (" + reason + ")" : ""); }
    }

    /** Only these two JSON shapes can be sampled. */
    public static final String GRAMMAR =
        "root ::= \"{\\\"expressao\\\": \\\"\" expr \"\\\"}\" | \"{\\\"falta\\\": \\\"\" txt \"\\\"}\"\n" +
        "expr ::= [0-9.+*/() -]{1,100}\n" +
        "txt ::= [^\"\\\\\\n]{1,80}\n";

    static final String SYSTEM = "Você converte um problema em linguagem natural numa única expressão aritmética com os números do próprio problema "
        + "(use só dígitos, ponto decimal, + - * / e parênteses; porcentagem vira /100). Não calcule: só escreva a expressão. "
        + "Se faltar algum valor numérico para resolver, responda com \"falta\" dizendo qual dado falta.";

    /** Fixed examples (not from the benchmark). */
    static final String[][] SHOTS = {
        {"Bia tem 4 sacolas com 6 laranjas cada e deu 5 laranjas. Quantas laranjas ela tem?", "{\"expressao\": \"4 * 6 - 5\"}"},
        {"Um curso de 600 reais tem 15% de desconto à vista. Quanto custa à vista?", "{\"expressao\": \"600 - 600 * 15 / 100\"}"},
        {"Num grupo de 40 pessoas, 15% saíram mais cedo. Quantas pessoas ficaram?", "{\"expressao\": \"40 - 40 * 15 / 100\"}"},
        {"Um ingresso custa 30 reais e, levando 4, há 15 reais de desconto no total. Quanto pago pelos 4?", "{\"expressao\": \"30 * 4 - 15\"}"},
        {"Um ciclista pedalou por 2 horas. Que distância ele percorreu?", "{\"falta\": \"a velocidade do ciclista\"}"},
    };

    /** Unit constants the model may add without them appearing in the problem (dozen, hour, week, year, percent…). */
    static final Set<String> CONSTANTS = new HashSet<>(Arrays.asList("1", "2", "3", "4", "7", "10", "12", "24", "30", "52", "60", "100", "365", "1000"));

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Pattern ASKS = Pattern.compile("\\b(quanto|quantos|quantas|qual|quais|que horas|em quantos|calcule|calcula)\\b");

    /** A word problem: a question with at least two numbers and enough words that it is not bare arithmetic. */
    public static boolean applies(String normalized) {
        String d = Entities.digits(normalized);
        Matcher m = NUMBER.matcher(d);
        int n = 0;
        boolean onlyYears = true;
        while (m.find()) { n++; onlyYears &= m.group().matches("1[0-9]{3}|20[0-9]{2}"); }
        // "qual era o regime entre 1937 e 1945": a period, not a sum (0.10.0 answered with the subtraction).
        if (onlyYears && !normalized.matches(".*\\b(?:quantos? (?:anos|tempo)|diferenca|idade|some|soma|menos|mais|vezes|dividido)\\b.*")) return false;
        return n >= 2 && normalized.split(" ").length >= 7 && ASKS.matcher(normalized).find();
    }

    public static String prompt(String problem) { return prompt(problem, null, null); }

    /** With a rejected proposal and the verifier's reason, for the single corrected attempt (T65). */
    static String prompt(String problem, String previous, String reason) {
        PromptBuilder pb = new PromptBuilder(PromptBuilder.Template.CHATML);
        pb.system(SYSTEM);
        for (String[] s : SHOTS) { pb.turn("user", s[0]); pb.turn("assistant", s[1]); }
        pb.turn("user", problem);
        if (previous != null) {
            pb.turn("assistant", previous);
            pb.turn("user", "Essa expressão foi recusada pelo verificador: " + reason + ". Escreva de novo a expressão usando só os números do problema, ou diga o que falta.");
        }
        return pb.open(false);
    }

    /** Numbers of the problem, in the dotted form the expression uses ("3,5" → 3.5; number words → digits). */
    static Set<String> numbers(String normalizedProblem) {
        Set<String> out = new HashSet<>();
        Matcher m = NUMBER.matcher(Entities.digits(normalizedProblem).replaceAll("(\\d),(\\d)", "$1.$2"));
        while (m.find()) out.add(canonical(m.group().replace("-", "")));
        return out;
    }

    static String canonical(String n) { return new BigDecimal(n).stripTrailingZeros().toPlainString(); }

    /** Checks and computes a proposal; never throws. */
    public static Outcome check(String normalizedProblem, String json, long millis) {
        Map<String, Object> o;
        try { o = Json.object(json.trim()); } catch (RuntimeException e) { return new Outcome(Status.REJECTED, null, null, null, "saída fora do formato", millis); }
        String missing = Json.str(o, "falta", null);
        if (missing != null) return new Outcome(Status.MISSING, null, null, missing.trim(), null, millis);
        String expr = Json.str(o, "expressao", "").trim();
        if (expr.isEmpty()) return new Outcome(Status.REJECTED, null, null, null, "expressão vazia", millis);
        Set<String> allowed = numbers(normalizedProblem);
        Matcher m = NUMBER.matcher(expr);
        boolean usesProblem = false;
        while (m.find()) {
            String n = canonical(m.group().replace("-", ""));
            if (allowed.contains(n)) usesProblem = true;
            else if (!CONSTANTS.contains(n)) return new Outcome(Status.REJECTED, expr, null, null, "número " + n + " não está no problema", millis);
        }
        if (!usesProblem) return new Outcome(Status.REJECTED, expr, null, null, "a expressão não usa os dados do problema", millis);
        try {
            BigDecimal v = MathEngine.evaluate(expr).value;
            return new Outcome(Status.SOLVED, expr, v, null, null, millis);
        } catch (RuntimeException e) {
            return new Outcome(Status.REJECTED, expr, null, null, "expressão inválida", millis);
        }
    }

    /** Samples used in production; chosen by ReasoningIT (REASONING_BENCHMARK.md). */
    public static final int SAMPLES = 1;

    /** Asks the model for the expression under the grammar, then checks and computes it. */
    public static Outcome solve(LlmEngine engine, String problem, String normalizedProblem) throws Exception {
        return solve(engine, problem, normalizedProblem, 1);
    }

    /**
     * With samples ≥ 2, selective self-consistency: a second proposal is drawn; if both give the same value it is
     * accepted, otherwise more are drawn (up to samples) and the value proposed by a majority wins. Without a
     * majority the result is rejected ("propostas divergentes") and free generation answers instead.
     */
    public static Outcome solve(LlmEngine engine, String problem, String normalizedProblem, int samples) throws Exception {
        long t0 = System.nanoTime();
        List<Outcome> got = new ArrayList<>();
        for (int i = 0; i < Math.max(1, samples); i++) {
            got.add(once(engine, problem, normalizedProblem));
            if (samples <= 1) break;
            if (got.size() >= 2) {
                Outcome w = majority(got, got.size() == samples ? 2 : 2);
                if (w != null) return withMillis(w, t0);
            }
        }
        if (samples <= 1) return withMillis(got.get(0), t0);
        return new Outcome(Status.REJECTED, null, null, null, "propostas divergentes", (System.nanoTime() - t0) / 1_000_000);
    }

    static Outcome majority(List<Outcome> got, int need) {
        Map<String, List<Outcome>> votes = new LinkedHashMap<>();
        for (Outcome o : got) {
            String key = o.status == Status.SOLVED ? "v:" + o.value.stripTrailingZeros().toPlainString() : o.status == Status.MISSING ? "falta" : null;
            if (key != null) votes.computeIfAbsent(key, k -> new ArrayList<>()).add(o);
        }
        for (List<Outcome> v : votes.values()) if (v.size() >= need) return v.get(0);
        return null;
    }

    static Outcome withMillis(Outcome o, long t0) { return new Outcome(o.status, o.expression, o.value, o.missing, o.reason, (System.nanoTime() - t0) / 1_000_000); }

    /** One proposal; a proposal the verifier rejects gets one corrected attempt with the reason (T65). */
    static Outcome once(LlmEngine engine, String problem, String normalizedProblem) throws Exception {
        String first = generate(engine, prompt(problem));
        Outcome o = check(normalizedProblem, first, 0);
        if (o.status != Status.REJECTED || o.expression == null) return o;
        return check(normalizedProblem, generate(engine, prompt(problem, first, o.reason)), 0);
    }

    static String generate(LlmEngine engine, String prompt) throws Exception {
        StringBuilder out = new StringBuilder();
        engine.generate(prompt, new int[0], 96, GRAMMAR, out::append);
        return PromptBuilder.stopCleanup(out.toString());
    }
}
