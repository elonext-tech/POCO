package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.packs.QueryPlan;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The other ways the packs are searched when the question as asked finds nothing (IA PRO, módulo 07). */
class QueryPlanTest {
    static final Set<String> VOCAB = new HashSet<>(Arrays.asList("dengue", "sintomas", "fotossintese", "gravidade", "medicamento", "telefone", "varicela"));

    @Test
    void synonymsGoBothWaysAndIgnoreAccentsAndPlural() {
        assertTrue(QueryPlan.synonyms("remédio").contains("medicamento"));
        assertTrue(QueryPlan.synonyms("medicamentos").contains("remedio"), "plural e sem acento");
        assertTrue(QueryPlan.synonyms("celular").containsAll(Arrays.asList("telefone", "smartphone")));
        assertTrue(QueryPlan.synonyms("xilofone").isEmpty());
    }

    @Test
    void medicalAndLegalSynonymsUsedInPortuguese() {
        assertTrue(QueryPlan.synonyms("catapora").contains("varicela"));
        assertTrue(QueryPlan.synonyms("caxumba").contains("parotidite"));
        assertTrue(QueryPlan.synonyms("gripe").contains("influenza"));
        assertTrue(QueryPlan.synonyms("cefaleia").contains("dor de cabeca"));
        assertTrue(QueryPlan.synonyms("constituição").contains("carta magna"));
        assertTrue(QueryPlan.synonyms("demitido").contains("dispensado"));
        assertFalse(QueryPlan.synonyms("sarampo").contains("rubeola"), "doenças diferentes não são sinônimos");
    }

    @Test
    void spellingSlipIsCorrectedAgainstThePackVocabulary() {
        List<String> alt = QueryPlan.alternatives("sintomas da dengé", VOCAB);
        assertFalse(alt.isEmpty());
        assertEquals("sintomas da dengue", alt.get(0));
        assertEquals("fotossintese", QueryPlan.alternatives("fotosintese", VOCAB).get(0), "uma letra a menos");
    }

    @Test
    void synonymAlternativesAreBoundedAndNeverTheQuestionItself() {
        List<String> alt = QueryPlan.alternatives("remédio para catapora no celular", VOCAB);
        assertTrue(alt.contains("medicamento para catapora no celular"), alt.toString());
        assertTrue(alt.contains("remedio para varicela no celular"), alt.toString());
        assertTrue(alt.size() <= 5, "no máximo 5 buscas extras");
        assertFalse(alt.contains("remedio para catapora no celular"), "a pergunta como foi feita não é alternativa");
        assertTrue(QueryPlan.alternatives("gravidade", VOCAB).isEmpty(), "nada a corrigir nem trocar: nenhuma alternativa");
    }

    @Test
    void realWordsAreNotCorrectedIntoOtherWords() {
        Set<String> v = new HashSet<>(Arrays.asList("solar", "energia"));
        for (String a : QueryPlan.alternatives("cotação do dólar", v)) assertFalse(a.contains("solar"), a);
    }

    @Test
    void comparisonIsSplitInItsTwoSides() {
        assertArrayEquals(new String[] {"virus", "bacteria"}, QueryPlan.sides("Qual a diferença entre vírus e bactéria"));
        assertArrayEquals(new String[] {"sol", "lua"}, QueryPlan.sides("compare o sol com a lua"));
        assertNull(QueryPlan.sides("o que é um vírus"));
    }
}
