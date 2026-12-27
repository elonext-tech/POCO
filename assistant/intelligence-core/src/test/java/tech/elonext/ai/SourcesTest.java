package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.knowledge.*;
import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.storage.Schema;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Citation of each statement, disagreements shown with dates, filters and the join of the three kinds of source. */
class SourcesTest {
    @TempDir File dir;
    private long now = 1_750_000_000_000L;

    private KnowledgeBase library(String... nameAndText) throws Exception {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, () -> now);
        for (int i = 0; i < nameAndText.length; i += 2) { kb.importDocument(nameAndText[i], nameAndText[i + 1].getBytes(StandardCharsets.UTF_8), "teste", null, null); now += 86_400_000L * 40; }
        return kb;
    }

    private static Evidence pack(String origin, String title, String text, String date) { return Evidence.fromPack(1, title, null, text, 1, "pacote:bm25", origin, date, "CC BY-SA 4.0"); }

    @Test void contradictoryDocumentsAreShownNewestFirst() throws Exception {
        KnowledgeBase kb = library("contrato antigo.txt", "O aluguel mensal da casa é de R$ 1.500 até o dia 5.", "contrato novo.txt", "O aluguel mensal da casa é de R$ 1.800 até o dia 5.");
        List<Evidence> e = kb.search("qual o aluguel mensal da casa?", 3);
        assertEquals(2, e.size());
        String t = tech.elonext.ai.core.Answers.fromEvidence("qual o aluguel mensal da casa?", e);
        assertTrue(t.contains("não concordam") && t.contains("1.500") && t.contains("1.800"), t);
        assertTrue(t.indexOf("1.800") < t.indexOf("1.500"), t);
        assertTrue(t.contains("na biblioteca desde 25/07/2025") && t.contains("na biblioteca desde 15/06/2025"), t);
    }

    @Test void onlyRealDisagreementsCount() {
        String q = "qual a população da cidade?";
        Evidence a = pack("Enciclopédia A", "Cidade", "A população da cidade de Recife é de 1.488.920 habitantes.", "2024-01-01");
        assertEquals(1, Sources.conflicts(q, Arrays.asList(a, pack("Enciclopédia B", "Cidade", "A população da cidade de Recife é de 1.653.461 habitantes.", "2020-01-01"))).size());
        assertEquals(0, Sources.conflicts(q, Arrays.asList(a, pack("B", "Cidade", "A população da cidade de Olinda é de 349.976 habitantes.", "2020-01-01"))).size(), "outra cidade");
        assertEquals(0, Sources.conflicts(q, Arrays.asList(a, pack("B", "Cidade", "A população da cidade de Recife é de 1488920 habitantes.", "2020-01-01"))).size(), "mesmo número escrito de outro jeito");
        assertEquals(0, Sources.conflicts(q, Arrays.asList(pack("A", "C", "Em 2010 a população da cidade era de 5.000 habitantes.", null), pack("B", "C", "Em 2022 a população da cidade era de 6.000 habitantes.", null))).size(), "anos diferentes");
        assertEquals(0, Sources.conflicts(q, Arrays.asList(a, pack("Enciclopédia A", "Outra", "A população da cidade de Recife é de 3 habitantes.", null))).size(), "artigos do mesmo pacote");
        assertEquals(1, Sources.conflicts("quem é o diretor da escola?", Arrays.asList(pack("A", "E", "O diretor da escola é Ana Reis.", "2026-02-01"), pack("B", "E", "O diretor da escola é João Lima.", "2025-02-01"))).size());
        assertEquals(1, Sources.conflicts("pode usar celular na sala de aula?", Arrays.asList(pack("A", "E", "O aluno pode usar celular na sala de aula.", null), pack("B", "E", "O aluno não pode usar celular na sala de aula.", null))).size());
    }

    @Test void eachSentenceCarriesItsSource() {
        List<Evidence> e = Arrays.asList(pack("Enciclopédia", "Abelhas", "As abelhas produzem mel a partir do néctar das flores. Uma colmeia tem cerca de 50.000 abelhas.", "2026-01-01"),
            pack("Guia", "Mel", "O mel deve ser guardado em pote fechado, longe da umidade.", "2025-01-01"));
        String t = Sources.cite("As abelhas produzem mel com o néctar das flores. Guarde o mel em pote bem fechado, longe da umidade. Uma colmeia tem 90.000 abelhas.", e, Arrays.asList(e.get(0).text, e.get(1).text));
        assertTrue(t.startsWith("As abelhas produzem mel com o néctar das flores. [1] Guarde o mel em pote bem fechado, longe da umidade. [2] Uma colmeia tem 90.000 abelhas.\n\nFontes:\n[1] Enciclopédia › Abelhas"), t);
        assertTrue(t.contains("[2] Guia › Mel, versão de 2025-01-01"), t);
        assertEquals("Isso eu não sei dizer.", Sources.cite("Isso eu não sei dizer.", e, Arrays.asList(e.get(0).text, e.get(1).text)));
    }

    private KnowledgePacks packs() throws Exception {
        KnowledgePacks p = new KnowledgePacks();
        JdbcDb db = JdbcDb.memory();
        EssentialPack.build(db, dir);
        p.add(db);
        return p;
    }

    @Test void searchCanBeLimitedToPackLanguageAndDomain() throws Exception {
        KnowledgePacks p = packs();
        String q = "por que o ceu e azul";
        Evidence e = p.topics(q, 1).get(0);
        assertEquals(e.title, p.topics(q, 1, new KnowledgePacks.Filter().domain(e.domain)).get(0).title);
        assertTrue(p.topics(q, 1, new KnowledgePacks.Filter().domain("culinaria")).isEmpty());
        assertTrue(p.topics(q, 1, new KnowledgePacks.Filter().language("en")).isEmpty());
        assertFalse(p.topics(q, 1, new KnowledgePacks.Filter().language("pt-BR")).isEmpty());
        assertTrue(p.topics(q, 1, new KnowledgePacks.Filter().pack("outro")).isEmpty());
        String title = p.list().get(0).title;
        String[] n = p.named("Segundo o " + title + ", por que o céu é azul?");
        assertNotNull(n, title);
        assertEquals("por que o céu é azul", n[1].replace("?", ""));
        assertNull(p.named("segundo a minha mãe, por que o céu é azul?"));
        assertNull(p.named("por que o céu é azul?"));
    }

    @Test void ownDocumentsComeFirstAndTheOthersAdd() throws Exception {
        KnowledgeBase kb = library("anotacoes.txt", "Aula de ciências: o céu é azul porque a luz azul se espalha mais no ar.");
        String q = "por que o céu é azul?";
        List<Evidence> own = kb.search(q, 3), j = Sources.join(own, packs().topics(q, 3), Collections.singletonList(pack("Enciclopédia", "Céu", "O céu é a região acima do horizonte.", "2026-01-01")), 4);
        assertEquals(3, j.size());
        assertEquals("anotacoes", j.get(0).title);
        assertTrue(j.get(1).fromPack() && j.get(2).fromPack());
    }

    /** How often the expected topic is among the first results with the three sources present; measured, not tuned here. */
    @Test void recallWithTheOtherSourcesInstalled() throws Exception {
        KnowledgePacks p = packs();
        for (String split : new String[] {"dev", "val"}) {
            int n = 0, at1 = 0, at3 = 0;
            for (String l : java.nio.file.Files.readAllLines(Bench.fixtures().resolve("essencial-perguntas.tsv"), StandardCharsets.UTF_8)) {
                String[] c = l.split("\t");
                if (l.startsWith("#") || c.length < 3 || !c[2].equals(split) || c[1].equals("-")) continue;
                List<Evidence> e = p.topics(new tech.elonext.ai.language.Normalizer().normalize(c[0]), 3);
                n++;
                for (int i = 0; i < e.size(); i++) if (e.get(i).title.equals(c[1])) { if (i == 0) at1++; at3++; break; }
            }
            System.out.println("recuperação essencial " + split + ": recall@1 " + at1 + "/" + n + ", recall@3 " + at3 + "/" + n);
            assertTrue(at3 >= at1 && n > 0);
        }
    }
}
