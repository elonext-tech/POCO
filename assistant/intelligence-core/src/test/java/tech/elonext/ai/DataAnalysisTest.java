package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.reasoning.DataAnalysis;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DataAnalysisTest {
    @Test void spokenStatisticsAreExact() {
        assertEquals("A média de 7; 8,5; 10 é 8,5.", DataAnalysis.answer("qual a media de 7, 8,5 e 10"));
        assertEquals("A mediana de 3; 5; 9; 12 é 7.", DataAnalysis.answer("mediana de 3 5 9 e 12"));
        assertEquals("A soma de 1,1; 2,2 é 3,3.", DataAnalysis.answer("soma de 1,1 e 2,2"), "decimal exato, sem 3,3000000000000003");
        assertEquals("O desvio padrão amostral de 2; 4; 4; 4; 5; 5; 7; 9 é 2,1381.", DataAnalysis.answer("desvio padrao de 2, 4, 4, 4, 5, 5, 7 e 9"));
        assertEquals("O menor de 12; -3; 8 é -3.", DataAnalysis.answer("menor de 12, -3 e 8"));
        assertNull(DataAnalysis.answer("soma dos angulos de um triangulo"), "não é uma lista de números");
        assertNull(DataAnalysis.answer("media de 7"), "um valor só não é estatística");
    }

    @Test void statsOfAList() {
        DataAnalysis.Stats s = DataAnalysis.stats(Arrays.asList(new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("3"), new BigDecimal("4")));
        assertEquals(0, new BigDecimal("2.5").compareTo(s.mean));
        assertEquals(0, new BigDecimal("2.5").compareTo(s.median));
        assertEquals(0, new BigDecimal("10").compareTo(s.sum));
        assertNull(DataAnalysis.stats(Collections.<BigDecimal>emptyList()));
    }

    @Test void tablesAreSummarizedPerNumericColumnAndGroup() {
        String csv = "região;mês;vendas;observação\nSul;jan;1.200,50;ok\nNorte;jan;800;\nSul;fev;\"1.000\";revisar\nNorte;fev;n/d;sem dado\n";
        String r = DataAnalysis.table(csv, "região");
        assertTrue(r.startsWith("Tabela com 4 linhas e 4 colunas."), r);
        assertTrue(r.contains("• vendas: 3 valores, soma 3.000,5"), r);
        assertTrue(r.contains("(1 células não numéricas, 0 vazias ignoradas)"), r);
        assertTrue(r.contains("– Norte: 800"), r);
        assertTrue(r.contains("– Sul: 2.200,5"), r);
        assertFalse(r.contains("• observação"), "coluna de texto não vira estatística");
        assertNull(DataAnalysis.table("só uma linha", null));
    }

    @Test void orchestratorAnswersStatisticsWithoutTheModel() {
        FakeLlm llm = new FakeLlm();
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        Response r = ai.handle(Request.text("Qual é a média de 7, 8,5 e 10?"), null);
        assertEquals(Response.Route.TOOL, r.route, r.text);
        assertEquals("A média de 7; 8,5; 10 é 8,5.", r.text);
        assertEquals(Collections.singletonList("data.stats"), r.tools);
        assertTrue(ai.executor.capabilities().contains("data.analyze"));
        assertEquals(0, llm.loads);
    }
}
