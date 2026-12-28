package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The same topic asked with other everyday words, and questions near a topic that it must not answer. */
class TopicsWordingTest {
    @TempDir static File dir;
    private static JdbcDb pack;
    @BeforeAll static void open() throws Exception { pack = JdbcDb.memory(); EssentialPack.build(pack, dir); }

    private static String ask(String s) {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_766_400_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.packs.add(pack);
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        return ai.handle(Request.text(s), null).text.toLowerCase(Locale.ROOT);
    }

    @Test void otherWordsForTheSameTopic() {
        String[][] ok = {
            {"quantas costelas a gente tem ao todo?", "24"}, {"qual é o maior bicho do mundo?", "baleia"}, {"nenê de 9 meses pode comer mel?", "1 ano"},
            {"FGTS significa oq?", "fundo de garantia"}, {"em que ano teve início a guerra dos farrapos", "1835"}, {"a segunda parcela do 13º tem que cair até que dia?", "até 20 de dezembro"}, {"que time é o Vozão", "ceará"},
            {"quanto tempo a égua fica prenha", "11 meses"}, {"quanto tempo dura a gravidez de uma elefanta", "22 meses"}, {"alqueire paulista tem quantos hectares", "2,42"}};
        for (String[] c : ok) assertTrue(ask(c[0]).contains(c[1]), c[0] + " -> " + ask(c[0]));
    }

    @Test void aQuestionAtTheEndTeachesNothing() {
        for (String s : new String[]{"FGTS significa oq?", "PIX quer dizer o que", "INSS significa o que mesmo?"})
            assertFalse(ask(s).contains("aprendido"), s);
        assertTrue(ask("zorp significa abrir a calculadora").contains("aprendido"));
    }

    @Test void nearATopicButAnotherQuestion() {
        for (String s : new String[]{"quanto custa um alqueire em Goiás", "que time ganhou do Timão ontem", "quem é o prefeito de Parintins", "quantas costelas tem um cavalo"})
            assertFalse(ask(s).matches("(?s).*(48\\.400|corinthians|caprichoso|flutuantes).*"), s + " -> " + ask(s));
    }
}
