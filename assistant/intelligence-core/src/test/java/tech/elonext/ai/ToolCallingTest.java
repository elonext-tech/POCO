package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.ToolCalling;
import tech.elonext.neural.api.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ToolCallingTest {
    static final ToolSpec MATH = ToolSpec.builder("math.evaluate", Risk.READ_ONLY).description("Calcula uma expressão")
        .arg(ArgSpec.text("expression", true, 200, "[0-9.+\\-*/^%() a-z]+")).build();
    static final ToolSpec UNITS = ToolSpec.builder("units.convert", Risk.READ_ONLY).description("Converte unidades")
        .arg(ArgSpec.text("query", true, 120)).arg(ArgSpec.integer("precision", false, 0, 6)).build();
    static final ToolSpec MODE = ToolSpec.builder("profile.set", Risk.REVERSIBLE).description("Muda o perfil")
        .arg(ArgSpec.oneOf("mode", true, "economia", "normal")).arg(ArgSpec.integer("minutes", true, 1, 600)).build();
    static final List<ToolSpec> OFFERED = Arrays.asList(MATH, UNITS);

    @Test void grammarListsOnlyOfferedToolsAndRequiredArguments() {
        String g = ToolCalling.grammar(OFFERED);
        assertTrue(g.startsWith("root ::= none | t0 | t1\n"), g);
        assertTrue(g.contains("\\\"ferramenta\\\": \\\"math.evaluate\\\""), g);
        assertTrue(g.contains("\\\"expression\\\": "), g);
        assertTrue(g.contains("\\\"query\\\": "), g);
        assertFalse(g.contains("precision"), "optional arguments are not offered to the model");
        assertFalse(g.contains("profile.set"));
        String typed = ToolCalling.grammar(Collections.singletonList(MODE));
        assertTrue(typed.contains("(\"\\\"economia\\\"\" | \"\\\"normal\\\"\")"), typed);
        assertTrue(typed.contains("[0-9]{1,15}"), typed);
    }

    @Test void parseBuildsAValidatedModelCall() {
        ToolCalling.Choice c = ToolCalling.parse("{\"ferramenta\": \"math.evaluate\", \"args\": {\"expression\": \"12*7\"}}", OFFERED, "r1");
        assertNull(c.error);
        assertEquals("math.evaluate", c.call.toolId);
        assertEquals("12*7", c.call.args.get("expression"));
        assertEquals(ToolCall.Origin.MODEL, c.call.origin);
        assertTrue(ToolCalling.parse("{\"ferramenta\": \"nenhuma\"}", OFFERED, "r2").none);
    }

    @Test void parseRejectsUnofferedToolsBadValuesAndGarbage() {
        assertEquals("ferramenta não oferecida", ToolCalling.parse("{\"ferramenta\": \"profile.set\", \"args\": {\"mode\": \"normal\", \"minutes\": 5}}", OFFERED, "r").error);
        assertEquals("expression: formato inválido", ToolCalling.parse("{\"ferramenta\": \"math.evaluate\", \"args\": {\"expression\": \"rm -rf /; $(x)\"}}", OFFERED, "r").error);
        assertEquals("query: obrigatório", ToolCalling.parse("{\"ferramenta\": \"units.convert\", \"args\": {}}", OFFERED, "r").error);
        assertEquals("saída fora do formato", ToolCalling.parse("chame math.evaluate", OFFERED, "r").error);
        ToolCalling.Choice n = ToolCalling.parse("{\"ferramenta\": \"profile.set\", \"args\": {\"mode\": \"normal\", \"minutes\": 30}}", Collections.singletonList(MODE), "r");
        assertEquals("30", n.call.args.get("minutes"), "JSON numbers become exact integer text");
    }

    @Test void catalogNamesToolsAndArguments() {
        String c = ToolCalling.catalog(OFFERED);
        assertTrue(c.contains("- math.evaluate: Calcula uma expressão (argumentos: expression)"), c);
        assertTrue(c.contains("- units.convert: Converte unidades (argumentos: query)"), c);
    }

    @Test void routeRetriesOnceWithTheValidationErrorThenExecutes() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.script.add("{\"ferramenta\": \"math.evaluate\", \"args\": {\"expression\": \"312 ÷ 8\"}}");
        llm.script.add("{\"ferramenta\": \"math.evaluate\", \"args\": {\"expression\": \"312 / 8\"}}");
        try (tech.elonext.neural.core.Executor ex = new tech.elonext.neural.core.Executor(System::currentTimeMillis, ms -> {}, new tech.elonext.neural.core.Backoff(1, 2, new Random(1)), 1, 1000)) {
            for (Tool t : tech.elonext.ai.agent.BuiltinTools.create(null, null, null)) ex.register(t);
            ToolCalling.Routed r = ToolCalling.route(llm, ex, Collections.singletonList(MATH), "quanto dá trezentos e doze dividido por oito", "r");
            assertEquals(2, r.attempts);
            assertTrue(llm.prompts.get(0).contains("quanto da 312 dividido por 8"), "números por extenso viram dígitos antes do modelo");
            assertTrue(llm.prompts.get(1).contains("Essa chamada foi recusada: expression: formato inválido"), llm.prompts.get(1));
            assertEquals(Outcome.Status.COMPLETED, r.outcome.status);
            assertEquals("39", r.outcome.detail);
            assertEquals(ToolCalling.grammar(Collections.singletonList(MATH)), llm.lastGrammar);

            llm.script.add("{\"ferramenta\": \"math.evaluate\", \"args\": {\"expression\": \"x && y\"}}");
            llm.script.add("lixo");
            ToolCalling.Routed bad = ToolCalling.route(llm, ex, Collections.singletonList(MATH), "conta qualquer", "r2");
            assertNotNull(bad.choice.error, "depois de uma nova tentativa, desiste");
            assertNull(bad.outcome, "nada é executado");
        }
    }
}
