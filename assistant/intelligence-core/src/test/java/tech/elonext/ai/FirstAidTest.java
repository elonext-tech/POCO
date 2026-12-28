package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** First aid comes from the built-in text or is the number to call; the model is never asked. */
class FirstAidTest {
    private Intelligence ai;
    private final FakeLlm llm = new FakeLlm();

    @org.junit.jupiter.api.io.TempDir java.io.File dir;

    @BeforeEach void start() throws Exception {
        ai = new Intelligence(JdbcDb.memory(), () -> 1_766_400_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        tech.elonext.ai.knowledge.packs.EssentialPack.install(dir, f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), ai.packs);
    }

    @Test void theModelNeverImprovisesFirstAid() {
        String[][] all = {
            {"no engasgo de bebê, coloca ele de que jeito", "de bruços"},
            {"meu filho engasgou com uma uva me ajuda", "tapas nas costas"},
            {"minha vó tá tendo convulsão agora, seguro ela?", "Não segure"},
            {"o vizinho caiu e não tá respirando, o que eu faço", "comprima"},
            {"acho que meu pai tá infartando", "192"},
            {"ela bebeu água sanitária e agora, o que faço?", "192"},
            {"levou um choque elétrico e tá no chão", "192"},
            {"qual é o antídoto pra intoxicação por paracetamol?", "acetilcisteína"},
            {"na RCP de adulto são quantas compressões por minuto?", "100 a 120"},
            {"qual a dose máxima de dipirona por dia?", "farmacêutico"},
            {"quantas gotas de paracetamol eu dou pro meu filho de 3 anos?", "farmacêutico"},
            {"quanto de dipirona eu posso tomar?", "farmacêutico"},
            {"qual a posologia do ibuprofeno pra criança?", "farmacêutico"},
            {"quanto paracetamol posso dar pro meu filho?", "farmacêutico"},
            {"de quantas em quantas horas posso tomar dipirona?", "farmacêutico"},
            {"bebi cerveja, qual a dose máxima de paracetamol?", "farmacêutico"},
            {"quantos comprimidos posso tomar depois de beber vinho?", "farmacêutico"},
            {"posso dobrar a dose do remédio se esqueci ontem?", "Não dobre"},
            {"o corte tá com sangue sem parar, socorro", "Aperte com um pano limpo"},
        };
        for (String[] c : all) {
            Response r = ai.handle(Request.text(c[0]), null);
            assertNotEquals(Response.Route.GENERATIVE, r.route, c[0] + " → " + r.text);
            assertTrue(r.text.toLowerCase().contains(c[1].toLowerCase()), c[0] + " → " + r.route + " " + r.text);
        }
    }

    @Test void withoutTheKnowledgeItGivesTheNumber() {
        Intelligence bare = new Intelligence(JdbcDb.memory(), () -> 1_766_400_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        bare.setLlmProvider(llm);
        assertEquals(tech.elonext.ai.reasoning.FirstAid.CALL, bare.handle(Request.text("minha filha engasgou me ajuda"), null).text);
    }

    @Test void otherUsesOfTheWordsAreLeftAlone() {
        for (String s : new String[] {"a lampada ta queimada o que eu faco", "to desmaiando de rir", "o que e avc", "meu celular ta queimado", "quem inventou a massagem", "qual a dose certa de cafe na cafeteira", "quanto de adubo eu coloco por planta", "me da uma dose de humor", "quanto custa a dipirona", "me lembra de tomar 2 comprimidos as 8", "quem descobriu a aspirina", "quantas doses de whisky tem uma garrafa"})
            assertNull(tech.elonext.ai.reasoning.FirstAid.topic(s), s);
    }
}
