package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.reasoning.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** §11 deterministic reasoning: relational/temporal graph reasoner and the program-aided verifier. */
class ReasoningTest {
    static String fold(String s) { return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{Mn}", ""); }

    @Test void relationalBenchmark() throws Exception {
        int right = 0, total = 0;
        StringBuilder r = new StringBuilder(), errors = new StringBuilder();
        for (String[] c : Bench.tsv("relations-bench.tsv")) {
            String a = RelationReasoner.answer(c[0]);
            String gold = c[1];
            boolean ok = a != null && (gold.equals("?") ? a.startsWith("Não dá para saber")
                : gold.equals("!") ? a.startsWith("As informações se contradizem")
                : gold.equals("Sim") || gold.equals("Não") ? a.startsWith(gold + ":")
                : fold(a).startsWith(fold(gold)));
            total++; if (ok) right++; else errors.append("  [").append(gold).append("] ").append(c[0]).append(" → ").append(a).append('\n');
        }
        r.append(String.format(Locale.ROOT, "Raciocínio relacional/temporal (grafo): %d/%d%n", right, total)).append(errors);
        Bench.report("relations.txt", r.toString());
        assertEquals(total, right, r.toString());
    }

    @Test void orchestratorAnswersRelationalProblemsWithoutTheModel() {
        FakeLlm llm = new FakeLlm();
        tech.elonext.ai.core.Intelligence ai = new tech.elonext.ai.core.Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        tech.elonext.ai.core.Response r = ai.handle(tech.elonext.ai.core.Request.text("Ana é mais alta que Bia. Bia é mais alta que Carla. Quem é a mais baixa?"), null);
        assertEquals("Carla.", r.text);
        assertEquals(0, llm.loads);
        r = ai.handle(tech.elonext.ai.core.Request.text("Rui chegou antes de Léo. Léo chegou antes de Rui. Quem chegou primeiro?"), null);
        assertTrue(r.text.startsWith("As informações se contradizem"), r.text);
    }

    @Test void programAidedPathUsesTheGrammarAndTheVerifier() {
        FakeLlm llm = new FakeLlm();
        llm.answer = "{\"expressao\": \"3 * 12 + 4\"}";
        tech.elonext.ai.core.Intelligence ai = new tech.elonext.ai.core.Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        tech.elonext.ai.core.Response r = ai.handle(tech.elonext.ai.core.Request.text("Maria comprou 3 cadernos de 12 reais e uma caneta de 4 reais. Quanto ela gastou?"), null);
        assertEquals(tech.elonext.ai.core.Response.Route.TOOL, r.route, r.text);
        assertTrue(r.text.startsWith("O resultado é 40"), r.text);
        assertEquals(ProgramAidedSolver.GRAMMAR, llm.lastGrammar);
        // An invented number is rejected and the request falls back to free generation.
        llm.answer = "{\"expressao\": \"3 * 15 + 4\"}";
        r = ai.handle(tech.elonext.ai.core.Request.text("Pedro comprou 3 cadernos de 12 reais e uma caneta de 4 reais. Quanto ele gastou?"), null);
        assertEquals(tech.elonext.ai.core.Response.Route.GENERATIVE, r.route);
        assertEquals(ProgramAidedSolver.Status.REJECTED, ai.lastReasoning.status);
        llm.answer = "{\"falta\": \"o preço das blusas\"}";
        r = ai.handle(tech.elonext.ai.core.Request.text("Maria comprou 5 blusas e 2 saias de 30 reais. Quanto ela gastou com as blusas?"), null);
        assertEquals(tech.elonext.ai.core.Response.Route.CLARIFY, r.route);
        assertTrue(r.text.contains("o preço das blusas"));
    }

    @Test void notARelationalProblem() {
        assertNull(RelationReasoner.answer("quem é você?"));
        assertNull(RelationReasoner.answer("Ana é mais alta que Bia. Quem é a mais alta?"));   // one statement: let the rest of the system answer
    }

    @Test void verifierRejectsInventedNumbersAndComputesExactly() {
        String p = "maria comprou 3 cadernos de 12 reais e uma caneta de 4 reais quanto ela gastou";
        assertTrue(ProgramAidedSolver.applies(p));
        ProgramAidedSolver.Outcome ok = ProgramAidedSolver.check(p, "{\"expressao\": \"3 * 12 + 4\"}", 1);
        assertEquals(ProgramAidedSolver.Status.SOLVED, ok.status);
        assertEquals("40", tech.elonext.ai.reasoning.MathEngine.format(ok.value));
        assertEquals(ProgramAidedSolver.Status.REJECTED, ProgramAidedSolver.check(p, "{\"expressao\": \"3 * 15 + 4\"}", 1).status);
        assertEquals(ProgramAidedSolver.Status.REJECTED, ProgramAidedSolver.check(p, "{\"expressao\": \"1 + 2\"}", 1).status);
        assertEquals(ProgramAidedSolver.Status.REJECTED, ProgramAidedSolver.check(p, "texto livre", 1).status);
        assertEquals(ProgramAidedSolver.Status.MISSING, ProgramAidedSolver.check(p, "{\"falta\": \"o preço\"}", 1).status);
        assertFalse(ProgramAidedSolver.applies("quanto e 2 mais 2"));
    }

    @Test void grammarOnlyAdmitsTheTwoShapes() {
        assertTrue(ProgramAidedSolver.GRAMMAR.startsWith("root ::= "));
        assertTrue(ProgramAidedSolver.GRAMMAR.contains("expressao") && ProgramAidedSolver.GRAMMAR.contains("falta"));
    }
}
