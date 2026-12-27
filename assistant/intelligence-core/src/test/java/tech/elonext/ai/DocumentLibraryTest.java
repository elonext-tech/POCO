package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.storage.Schema;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class DocumentLibraryTest {
    static KnowledgeBase kb() throws Exception {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        return new KnowledgeBase(db, System::currentTimeMillis);
    }

    static byte[] md(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test void changedFileBecomesANewVersionKeepingUnchangedChunks() throws Exception {
        KnowledgeBase k = kb();
        String a = "# Garantia\nA garantia cobre peças e mão de obra por doze meses.\n\n# Entrega\nO prazo de entrega é de 10 dias úteis.\n";
        KnowledgeBase.Imported v1 = k.importDocument("manual.md", md(a), "teste", null, null);
        KnowledgeBase.Imported v2 = k.importDocument("manual.md", md(a.replace("10 dias", "15 dias")), "teste", null, null);
        assertEquals(v1.id, v2.id, "mesmo documento, nova versão");
        assertEquals(2, v2.version);
        assertEquals(1, v2.reused, "a seção de garantia não mudou");
        assertEquals(1, k.count());
        String text = k.parsed(v1.id).sections.toString();
        assertTrue(k.parsed(v1.id).sections.stream().anyMatch(s -> s.text.contains("15 dias")));
        assertTrue(k.parsed(v1.id).sections.stream().noneMatch(s -> s.text.contains("10 dias")), text);
        assertTrue(k.search("prazo de entrega", 3).get(0).text.contains("15 dias"), "busca vê só a versão nova");
        assertTrue(k.importDocument("manual.md", md(a.replace("10 dias", "15 dias")), "teste", null, null).duplicate, "mesmos bytes: duplicado");
    }

    @Test void answersCiteTheirSourceAndAbstainWhenTheLibraryIsSilent() throws Exception {
        KnowledgeBase k = kb();
        k.importDocument("contrato.md", md("# Pagamento\nO pagamento vence todo dia 5 de cada mês. Atrasos têm multa de 2%.\n\n# Rescisão\nA rescisão exige aviso prévio de 30 dias.\n"), "teste", null, null);
        KnowledgeBase.Answer a = k.answer("Qual é o aviso prévio da rescisão?", 2);
        assertFalse(a.abstained());
        assertTrue(a.sentences.get(0).contains("30 dias"));
        assertTrue(a.citations.get(0).contains("contrato › Rescisão"), a.citations.toString());
        assertTrue(k.answer("Qual é a cor do carro do vizinho?", 2).abstained());
        assertEquals("Não encontrei isso nos documentos da biblioteca.", k.answer("receita de bolo de cenoura", 2).text());
    }
}
