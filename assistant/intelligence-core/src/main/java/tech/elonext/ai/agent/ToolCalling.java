package tech.elonext.ai.agent;

import tech.elonext.ai.context.PromptBuilder;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.util.Json;
import tech.elonext.neural.api.*;
import tech.elonext.neural.core.Executor;
import java.util.*;

/**
 * Function calling with constrained decoding (§12 tool router, §11 structured output). The GBNF grammar
 * is generated from the tools' own {@link ToolSpec} contracts, so the model can only emit one of the
 * offered tool ids with its required arguments in the declared types, or the explicit "nenhuma" (no tool).
 * Whatever the model emits is then parsed into a {@link ToolCall} with origin MODEL and goes through the
 * Neural Core executor, which validates every value again and asks for confirmation when the risk says so.
 *
 * <p>Only the tools a caller passes are offered; the orchestrator offers read-only tools, so a model
 * output can never create, cancel or change anything by itself.
 */
public final class ToolCalling {
    private ToolCalling() {}

    public static final String NONE = "nenhuma";
    /** Longest free-text value the grammar admits, regardless of the tool's own limit (keeps decoding short). */
    static final int MAX_TEXT = 160;

    public static String grammar(List<ToolSpec> tools) {
        StringBuilder g = new StringBuilder("root ::= none");
        for (int i = 0; i < tools.size(); i++) g.append(" | t").append(i);
        g.append('\n');
        g.append("none ::= \"{\\\"ferramenta\\\": \\\"").append(NONE).append("\\\"}\"\n");
        for (int i = 0; i < tools.size(); i++) {
            ToolSpec t = tools.get(i);
            g.append('t').append(i).append(" ::= \"{\\\"ferramenta\\\": \\\"").append(t.id).append("\\\", \\\"args\\\": {\"");
            boolean first = true;
            for (ArgSpec a : t.args) {
                if (!a.required) continue;  // optional arguments are left to rules; the model fills only what is required
                g.append(" \"").append(first ? "" : ", ").append("\\\"").append(a.name).append("\\\": \" ").append(value(a));
                first = false;
            }
            g.append(" \"}}\"\n");
        }
        g.append("txt ::= [^\"\\\\\\n]\n");
        return g.toString();
    }

    private static String value(ArgSpec a) {
        switch (a.type) {
            case INTEGER: return a.min() >= 0 ? "[0-9]{1,15}" : "\"-\"? [0-9]{1,15}";
            case BOOLEAN: return "(\"true\" | \"false\")";
            case ENUM: {
                StringBuilder b = new StringBuilder("(");
                for (String v : a.allowed()) b.append(b.length() > 1 ? " | " : "").append("\"\\\"").append(v).append("\\\"\"");
                return b.append(")").toString();
            }
            default: return "\"\\\"\" txt{1," + Math.min(MAX_TEXT, Math.max(1, a.maxLength())) + "} \"\\\"\"";
        }
    }

    /** The model's choice: a call, "no tool", or a rejection with the reason. */
    public static final class Choice {
        public final ToolCall call;
        public final boolean none;
        public final String error;
        Choice(ToolCall call, boolean none, String error) { this.call = call; this.none = none; this.error = error; }
    }

    public static Choice parse(String json, List<ToolSpec> offered, String requestId) {
        Map<String, Object> o;
        try { o = Json.object(json.trim()); } catch (RuntimeException e) { return new Choice(null, false, "saída fora do formato"); }
        String id = Json.str(o, "ferramenta", null);
        if (NONE.equals(id)) return new Choice(null, true, null);
        ToolSpec spec = null;
        for (ToolSpec t : offered) if (t.id.equals(id)) spec = t;
        if (spec == null) return new Choice(null, false, "ferramenta não oferecida");
        Map<String, String> args = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Json.map(o, "args").entrySet()) {
            Object v = e.getValue();
            if (v instanceof Number && ((Number) v).doubleValue() == Math.rint(((Number) v).doubleValue())) args.put(e.getKey(), Long.toString(((Number) v).longValue()));
            else if (v != null) args.put(e.getKey(), String.valueOf(v));
        }
        List<String> errors = spec.validate(args);
        if (!errors.isEmpty()) return new Choice(null, false, String.join("; ", errors));
        return new Choice(new ToolCall(spec.id, args, requestId + ":" + spec.id, ToolCall.Origin.MODEL), false, null);
    }

    /** Tool list for the prompt: id, description and required arguments, one per line. */
    public static String catalog(List<ToolSpec> tools) {
        StringBuilder b = new StringBuilder();
        for (ToolSpec t : tools) {
            b.append("- ").append(t.id).append(": ").append(t.description);
            List<String> req = new ArrayList<>();
            for (ArgSpec a : t.args) if (a.required) req.add(a.name);
            if (!req.isEmpty()) b.append(" (argumentos: ").append(String.join(", ", req)).append(')');
            b.append('\n');
        }
        return b.toString();
    }

    static final String SYSTEM = "Você escolhe no máximo uma ferramenta para atender ao pedido do usuário e preenche os argumentos com dados do próprio pedido. "
        + "Use uma ferramenta só quando o pedido precisa de um cálculo, de uma conversão ou de uma busca no que o proprietário guardou. "
        + "Conversa, cumprimento ou opinião não precisam de ferramenta: responda com a ferramenta \"" + NONE + "\". "
        + "Se nenhuma ferramenta da lista resolve o pedido, responda também com \"" + NONE + "\". Ferramentas disponíveis:\n";

    /** Fixed examples with tools that are not offered in production, so they teach the shape, not the answers. */
    static final String[][] SHOTS = {
        {"exemplo.clima: Previsão do tempo (argumentos: cidade)", "vai chover em Recife amanhã?", "{\"ferramenta\": \"exemplo.clima\", \"args\": {\"cidade\": \"Recife\"}}"},
        {"exemplo.clima: Previsão do tempo (argumentos: cidade)", "me conta uma piada", "{\"ferramenta\": \"" + NONE + "\"}"},
    };

    public static String prompt(List<ToolSpec> tools, String utterance) { return prompt(tools, utterance, null, null); }

    /** With a previous invalid answer and its validation error, for the single retry. */
    static String prompt(List<ToolSpec> tools, String utterance, String previous, String error) {
        PromptBuilder pb = new PromptBuilder(PromptBuilder.Template.CHATML);
        pb.system(SYSTEM + catalog(tools) + "Exemplos usam ferramentas fictícias: " + SHOTS[0][0] + ".");
        for (String[] s : SHOTS) { pb.turn("user", s[1]); pb.turn("assistant", s[2]); }
        pb.turn("user", utterance);
        if (previous != null) {
            pb.turn("assistant", previous);
            pb.turn("user", "Essa chamada foi recusada: " + error + ". Corrija os argumentos ou responda com a ferramenta \"" + NONE + "\".");
        }
        return pb.open(false);
    }

    /** Result of a routed request: the choice and, when a call was made, the executor's real outcome. */
    public static final class Routed {
        public final Choice choice;
        public final Outcome outcome;
        public final long millis;
        public final int attempts;
        Routed(Choice choice, Outcome outcome, long millis, int attempts) { this.choice = choice; this.outcome = outcome; this.millis = millis; this.attempts = attempts; }
    }

    /**
     * One constrained generation, then the executor. A model call never gets a confirmation (it is not the
     * user saying yes), so anything above read-only stops at NEEDS_CONFIRMATION.
     */
    public static Routed route(LlmEngine engine, Executor executor, List<ToolSpec> offered, String utterance, String requestId) throws Exception {
        return route(engine, executor, offered, utterance, requestId, false);
    }

    /**
     * With {@code rules}, the deterministic layer goes first (T65): when the unit converter or the arithmetic
     * parser understands the whole request, that tool is called without the model; when the model is asked, an
     * argument the tool cannot use is repaired from the request itself before the single retry.
     */
    public static Routed route(LlmEngine engine, Executor executor, List<ToolSpec> offered, String utterance, String requestId, boolean rules) throws Exception {
        long t0 = System.nanoTime();
        // Number words become digits first (deterministic): "trezentos e doze" → 312, so the model only copies numbers.
        String text = tech.elonext.ai.language.Entities.digits(tech.elonext.ai.util.Text.fold(utterance));
        if (rules) {
            ToolCall pre = preRoute(offered, text, requestId);
            if (pre != null) {
                Choice c = new Choice(pre, false, null);
                return new Routed(c, executor.execute(pre, (spec, args) -> false), (System.nanoTime() - t0) / 1_000_000, 0);
            }
        }
        String grammar = grammar(offered);
        String first = once(engine, prompt(offered, text), grammar);
        Choice c = parse(first, offered, requestId);
        if (rules) c = repair(c, offered, text, requestId);
        int attempts = 1;
        // At most one retry, with the validation error (structured-output skill, step 6); then give up honestly.
        if (c.error != null) {
            attempts = 2;
            c = parse(once(engine, prompt(offered, text, first, c.error), grammar), offered, requestId);
            if (rules) c = repair(c, offered, text, requestId);
        }
        Outcome o = c.call == null ? null : executor.execute(c.call, (spec, args) -> false);
        return new Routed(c, o, (System.nanoTime() - t0) / 1_000_000, attempts);
    }

    static ToolSpec offered(List<ToolSpec> offered, String id) {
        for (ToolSpec t : offered) if (t.id.equals(id)) return t;
        return null;
    }

    /** Request text as the deterministic parsers read it: folded, digits, no trailing politeness or question mark. */
    static String plain(String text) {
        return text.replaceAll("[?!]", " ").replaceAll("\\s+", " ").trim();
    }

    /**
     * Deterministic pre-routing: a unit conversion or an arithmetic expression that the existing parsers read
     * completely goes straight to its tool. Anything they do not read completely is left to the model.
     */
    static ToolCall preRoute(List<ToolSpec> offered, String text, String requestId) {
        String t = plain(text);
        ToolSpec units = offered(offered, "units.convert");
        if (units != null && tech.elonext.ai.reasoning.UnitConverter.convert(t) != null) {
            Map<String, String> args = Collections.singletonMap("query", t);
            if (units.validate(args).isEmpty()) return new ToolCall(units.id, args, requestId + ":" + units.id, ToolCall.Origin.USER_RULE);
        }
        ToolSpec math = offered(offered, "math.evaluate");
        String expr = math == null ? null : tech.elonext.ai.reasoning.MathEngine.toExpression(t.replaceFirst("^(?:me )?(?:faz|faca|fazer) (?:a |uma |essa )?conta (?:de |do |da )?", ""));
        if (expr != null && evaluates(expr)) {
            Map<String, String> args = Collections.singletonMap("expression", expr);
            if (math.validate(args).isEmpty()) return new ToolCall(math.id, args, requestId + ":" + math.id, ToolCall.Origin.USER_RULE);
        }
        return null;
    }

    static boolean evaluates(String expr) {
        try { tech.elonext.ai.reasoning.MathEngine.evaluate(expr); return true; } catch (RuntimeException e) { return false; }
    }

    /**
     * Argument repair for the two calculators: the model chose the tool but wrote an argument it cannot use
     * ("3 milhas" without the target unit, "7**3", "2.5 kg to grams"). The request itself, read by the same
     * parser, replaces it; when the request does not parse either, the model's choice stays as it was.
     */
    static Choice repair(Choice c, List<ToolSpec> offered, String text, String requestId) {
        String id = c.call != null ? c.call.toolId : null;
        String t = plain(text);
        if ("units.convert".equals(id) && tech.elonext.ai.reasoning.UnitConverter.convert(tech.elonext.ai.util.Text.fold(c.call.args.get("query"))) == null
                && tech.elonext.ai.reasoning.UnitConverter.convert(t) != null) {
            Map<String, String> args = Collections.singletonMap("query", t);
            if (offered(offered, id).validate(args).isEmpty()) return new Choice(new ToolCall(id, args, c.call.idempotencyKey, ToolCall.Origin.MODEL), false, null);
        }
        if ("math.evaluate".equals(id) && !evaluates(c.call.args.get("expression"))) {
            String expr = tech.elonext.ai.reasoning.MathEngine.toExpression(t);
            if (expr != null && evaluates(expr)) {
                Map<String, String> args = Collections.singletonMap("expression", expr);
                if (offered(offered, id).validate(args).isEmpty()) return new Choice(new ToolCall(id, args, c.call.idempotencyKey, ToolCall.Origin.MODEL), false, null);
            }
        }
        return c;
    }

    static String once(LlmEngine engine, String prompt, String grammar) throws Exception {
        StringBuilder out = new StringBuilder();
        engine.generate(prompt, new int[0], 128, grammar, out::append);
        return PromptBuilder.stopCleanup(out.toString());
    }
}
