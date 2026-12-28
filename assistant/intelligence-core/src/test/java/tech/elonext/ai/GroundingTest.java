package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.Grounding;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T35 (objetivos 28–30): números e nomes próprios da resposta gerada são conferidos contra os trechos que o modelo
 * recebeu. Frases escritas pelo desenvolvedor junto com o código: provam o caminho, não medem acurácia.
 */
class GroundingTest {
    static final List<String> SRC = Collections.singletonList(
        "A garantia do produto Aurora é de 12 meses a partir da compra. O suporte da Fábrica Lumen atende em Salvador e custa R$ 1.500,00 por visita.");

    @Test void supportedNumbersAndNamesPass() {
        Grounding.Report r = Grounding.check("A garantia é de 12 meses e o suporte da Lumen, em Salvador, custa 1500 reais.", SRC, "qual a garantia?");
        assertTrue(r.unsupported.isEmpty(), r.unsupported.toString());
        assertTrue(r.checked >= 3, "12, 1500, Lumen, Salvador: " + r.checked);
        assertFalse(r.mostlyUnsupported());
    }

    @Test void unsupportedClaimsAreNamed() {
        Grounding.Report r = Grounding.check("A garantia é de 24 meses e o suporte fica em Recife.", SRC, "qual a garantia?");
        assertEquals(Arrays.asList("24", "Recife"), r.unsupported);
        assertTrue(r.mostlyUnsupported(), "2 de 2 sem apoio");
    }

    @Test void whatTheQuestionSaysAndCommonWordsAreNotClaims() {
        Grounding.Report r = Grounding.check("Sim. Em 2027 a garantia da Aurora continua a mesma.\n1. Ela vale 12 meses.", SRC, "a garantia da Aurora muda em 2027?");
        assertTrue(r.unsupported.isEmpty(), "2027 vem da pergunta; 'Sim', 'Em', 'Ela' iniciam frase; '1.' é lista: " + r.unsupported);
    }

    @Test void oneSlipIsNotMostly() {
        Grounding.Report r = Grounding.check("A garantia é de 12 meses, o suporte da Lumen atende em Salvador e custa 1.500 reais; atendimento das 8 às 18 horas em Feira.", SRC, "?");
        assertEquals(Arrays.asList("18", "Feira"), r.unsupported);
        assertFalse(r.mostlyUnsupported(), "2 de 6 sem apoio");
    }

    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());

    Intelligence ai(FakeLlm llm) throws Exception {
        Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        ai.knowledge.importDocument("manual.md", ("# Manual\n" + SRC.get(0)).getBytes(StandardCharsets.UTF_8), "teste", "manual", "própria");
        return ai;
    }

    Response ask(Intelligence ai, String q) { clock.addAndGet(1000); return ai.handle(Request.text(q), null); }

    @Test void aGroundedAnswerIsKept() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.answer = "Segundo o manual, a garantia do produto Aurora é de 12 meses.";
        Response r = ask(ai(llm), "qual a garantia do produto segundo o manual?");
        assertEquals(Response.Route.GENERATIVE, r.route, r.text);
        assertTrue(r.text.startsWith(llm.answer + " [1]\n\nFontes:\n[1] "), r.text);
    }

    @Test void aSlipIsFlaggedNotHidden() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.answer = "A garantia do produto Aurora é de 12 meses, o suporte da Lumen atende em Salvador e custa 1.500 reais por visita, com retorno em 30 dias.";
        Response r = ask(ai(llm), "qual a garantia do produto segundo o manual?");
        assertEquals(Response.Route.GENERATIVE, r.route, r.text);
        assertTrue(r.text.startsWith(llm.answer), r.text);
        assertTrue(r.text.contains("Não encontrei nas fontes: 30. Confira antes de usar."), r.text);
    }

    @Test void anUngroundedAnswerIsCorrectedToTheSource() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.answer = "A garantia é de 36 meses e o suporte fica em Recife, com sede em Curitiba.";
        Response r = ask(ai(llm), "qual a garantia do produto segundo o manual?");
        assertEquals(Response.Route.KNOWLEDGE, r.route, r.text);
        assertTrue(r.text.contains("12 meses"), "o trecho da fonte no lugar: " + r.text);
        assertTrue(r.engineStats.contains("36, Recife, Curitiba"), "o que o modelo inventou fica no diagnóstico: " + r.engineStats);
        assertFalse(r.text.contains("Recife"), r.text);
        assertEquals(1, llm.loads, "sem segunda geração");
    }

    @Test void withoutEvidenceNothingIsChecked() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.answer = "Era uma vez, em 1890, um farol em Itapuã.";
        Intelligence ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        Response r = ask(ai, "escreva uma história curta sobre um farol");
        assertEquals(llm.answer, r.text, "texto criativo sem fontes não recebe aviso");
    }
}
