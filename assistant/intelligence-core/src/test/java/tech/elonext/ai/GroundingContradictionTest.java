package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.Contradiction;
import tech.elonext.ai.knowledge.Contradiction.Kind;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 23: an answer that says the opposite of its sources. Sentences by the developer: they prove the rules, not accuracy. */
class GroundingContradictionTest {
    static List<Contradiction.Finding> check(String source, String answer) { return Contradiction.check(answer, Collections.singletonList(source), ""); }

    static void accuses(Kind kind, String source, String answer) {
        List<Contradiction.Finding> f = check(source, answer);
        assertEquals(1, f.size(), answer + " → " + f);
        assertEquals(kind, f.get(0).kind, f.toString());
    }

    static void silent(String source, String answer) { assertEquals(Collections.emptyList(), check(source, answer), answer); }

    @Test void oppositePolarity() {
        accuses(Kind.NEGATION, "Não aplique gelo na queimadura.", "Aplique gelo na queimadura.");
        accuses(Kind.NEGATION, "Animais de pequeno porte são permitidos no imóvel.", "Animais de pequeno porte são proibidos no imóvel.");
        accuses(Kind.NEGATION, "A taxa deixa de ser cobrada após o terceiro mês.", "A taxa é cobrada após o terceiro mês.");
        accuses(Kind.NEGATION, "O cadastro pode ser feito sem documento original.", "O cadastro só pode ser feito com documento original.");
    }

    @Test void oppositeWord() {
        accuses(Kind.ANTONYM, "Tome a vacina antes do inverno.", "Tome a vacina depois do inverno.");
        accuses(Kind.ANTONYM, "Gire o filtro no sentido anti-horário.", "Gire o filtro no sentido horário.");
        accuses(Kind.ANTONYM, "O recipiente exige volume mínimo de 20 litros.", "O recipiente exige volume máximo de 20 litros.");
    }

    @Test void smallNumbersInDigitsAndWords() {
        accuses(Kind.NUMBER, "A bateria tem garantia de 6 meses.", "A bateria tem garantia de 9 meses.");
        accuses(Kind.NUMBER, "A bateria tem garantia de seis meses.", "A bateria tem garantia de três meses.");
        accuses(Kind.NUMBER, "O aluguel vence todo dia 5.", "O aluguel vence todo dia 8.");
        silent("A bateria tem garantia de 6 meses.", "A garantia da bateria é de seis meses.");
        silent("O reforço da vacina é dado a cada 12 meses.", "O reforço da vacina é dado a cada um ano.");
        silent("Use 3 colheres de farinha e 2 de açúcar.", "Use 2 colheres de açúcar e 3 colheres de farinha.");
    }

    @Test void aChangedNounIsOnlyAHint() {
        accuses(Kind.SWAP, "O manjericão precisa de quatro horas de sol por dia.", "O cimento precisa de quatro horas de sol por dia.");
        assertFalse(check("O manjericão precisa de quatro horas de sol por dia.", "O cimento precisa de quatro horas de sol por dia.").get(0).clear());
        silent("Desligue o aparelho da tomada e abra a tampa.", "Desligue o equipamento da tomada e abra a tampa.");
    }

    @Test void faithfulAnswersQuestionsAndDoubleNegationsAreNotAccused() {
        silent("Não aplique gelo na queimadura.", "Não, você nunca deve aplicar gelo na queimadura.");
        silent("É proibido fumar no prédio.", "Não é permitido fumar no prédio.");
        silent("É permitido fumar no pátio do prédio.", "Não é proibido fumar no pátio do prédio.");
        silent("Não ligue o motor sem óleo.", "Ligue o motor com óleo.");
        silent("Não aplique gelo na queimadura.", "Você quer aplicar gelo na queimadura?");
        silent("Não use o elevador em caso de incêndio.", "Use o elevador fora de caso de incêndio.");
        silent("Lave o filtro antes de usar o aparelho.", "Use o aparelho depois de lavar o filtro.");
        silent("A rede de 5 GHz tem alcance menor.", "A rede de 2,4 GHz tem alcance maior.");
        silent("O plano cobre consultas de rotina.", "Não encontrei nos trechos se o plano cobre consultas de rotina.");
    }

    @Test void anotherPassageThatSaysTheSameSettlesIt() {
        assertEquals(Collections.emptyList(), Contradiction.check("O portão fecha às sextas no verão.",
            Arrays.asList("O portão não fecha às sextas no verão.", "O portão fecha às sextas no verão."), ""));
    }

    @Test void theContradictedPassageReplacesTheAnswer() throws Exception {
        String source = "Em caso de queimadura leve, resfrie o local com água corrente por 20 minutos. Não aplique gelo na queimadura, porque ele agride a pele.";
        FakeLlm llm = new FakeLlm();
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        ai.knowledge.importDocument("manual.md", ("# Manual da oficina\n" + source).getBytes(StandardCharsets.UTF_8), "teste", "manual", "própria");
        llm.answer = "Resfrie o local com água corrente por 20 minutos. Aplique gelo na queimadura.";
        Response r = ai.handle(Request.text("como cuidar de queimadura leve segundo o manual da oficina?"), null);
        assertFalse(r.text.contains("Aplique gelo na queimadura"), r.text);
        assertTrue(r.text.contains("Não aplique gelo"), r.text);
        assertTrue(r.tools.contains("grounding:corrigido") && r.tools.contains("grounding:contradicao"), r.tools.toString());

        llm.answer = "Resfrie o local com água corrente por 20 minutos. Não aplique gelo na queimadura.";
        Response ok = ai.handle(Request.text("como trato uma queimadura leve segundo o manual da oficina?"), null);
        assertEquals(Response.Route.GENERATIVE, ok.route, ok.text);
        assertEquals(Collections.emptyList(), ai.lastContradictions);
    }
}
