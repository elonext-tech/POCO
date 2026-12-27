package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.Grounding;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T53 (objetivos 28–30): frases da resposta sem número nem nome conferidas pela sobreposição de termos com as fontes.
 * Frases escritas pelo desenvolvedor junto com o código: provam o caminho e a regra fixada, não medem acurácia.
 */
class GroundingSentencesTest {
    static final List<String> SRC = Collections.singletonList(
        "Para trocar o filtro, desligue o aparelho da tomada, abra a tampa traseira e retire o filtro usado. "
        + "O filtro novo deve ser encaixado com a seta voltada para cima. A limpeza da tampa pode ser feita com pano úmido.");

    @Test void paraphrasesThatReuseTheSourceTermsPass() {
        Grounding.Sentences s = Grounding.checkSentences(
            "Primeiro desligue o aparelho da tomada. Depois abra a tampa traseira, retire o filtro usado e encaixe o novo com a seta para cima.", SRC, "como troco o filtro?");
        assertEquals(2, s.checked, s.toString());
        assertTrue(s.unsupported.isEmpty(), s.unsupported.toString());
    }

    @Test void aSentenceAboutSomethingElseIsNamed() {
        Grounding.Sentences s = Grounding.checkSentences(
            "Desligue o aparelho da tomada e retire o filtro usado. Recomendo também lubrificar o motor com óleo mineral semanalmente.", SRC, "como troco o filtro?");
        assertEquals(1, s.unsupported.size(), s.toString());
        assertTrue(s.unsupported.get(0).startsWith("Recomendo também lubrificar"), s.unsupported.toString());
    }

    @Test void shortSentencesAndTheAppsOwnNotesAreNotJudged() {
        Grounding.Sentences s = Grounding.checkSentences("Sim. Pode ser feito.\n\n(Não encontrei nas fontes: 30. Confira antes de usar.)", SRC, "?");
        assertEquals(0, s.checked, s.toString());
    }

    @Test void theAnswerGetsANoteAndIsNeverReplacedForThis() throws Exception {
        FakeLlm llm = new FakeLlm();
        llm.answer = "Desligue o aparelho da tomada, abra a tampa traseira e retire o filtro usado. Recomendo também lubrificar o motor com óleo mineral semanalmente.";
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        ai.knowledge.importDocument("manual.md", ("# Manual do purificador\n" + SRC.get(0)).getBytes(StandardCharsets.UTF_8), "teste", "manual", "própria");
        Response r = ai.handle(Request.text("como troco o filtro do purificador segundo o manual?"), null);
        assertEquals(Response.Route.GENERATIVE, r.route, r.text);
        assertTrue(r.text.startsWith(llm.answer.replace("usado. ", "usado. [1] ")), "a resposta continua, e só a frase da fonte leva a marca: " + r.text);
        assertTrue(r.text.contains("(Esta parte não aparece nas fontes com essas palavras: «Recomendo também lubrificar"), r.text);
        assertTrue(r.tools.contains("grounding:frase"), r.tools.toString());
        assertEquals(1, llm.loads, "sem segunda geração");

        llm.answer = "Desligue o aparelho da tomada, abra a tampa traseira e retire o filtro usado.";
        Response ok = ai.handle(Request.text("como faço para trocar o filtro segundo o manual?"), null);
        assertFalse(ok.text.contains("Esta parte não aparece"), "resposta fiel não recebe aviso");
    }
}
