package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.language.Normalizer;
import java.io.File;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Everyday questions, as people type them, against the built-in topics. Written by whoever wrote the topics, so this
 * guards against regressions; it does not estimate how the topics do on questions from other people.
 */
class EverydayTopicsTest {
    @TempDir File dir;

    private KnowledgePacks packs() throws Exception {
        KnowledgePacks p = new KnowledgePacks();
        JdbcDb db = JdbcDb.memory();
        EssentialPack.build(db, dir);
        p.add(db);
        return p;
    }

    private static Evidence direct(KnowledgePacks p, String q) {
        List<Evidence> e = p.topics(new Normalizer().normalize(q), 1);
        return e.isEmpty() || !e.get(0).direct ? null : e.get(0);
    }

    @Test void everydayQuestionsAreAnswered() throws Exception {
        KnowledgePacks p = packs();
        String[][] qa = {
            {"pq o trovão demora mais q o relâmpago", "som"}, {"quem foi marie curie", "radioatividade"}, {"qual planeta é o mais quente", "Vênus"}, {"pq existe ano bissexto", "366"}, {"o que é um fóssil", "sedimentares"},
            {"morcego é ave ou mamífero", "mamífero"}, {"quantas patas a aranha tem", "8 patas"}, {"cachorro pode comer uva", "veterinário"}, {"qual o doador universal", "O negativo"}, {"pra q serve os rins", "urina"},
            {"minha filha está com o nariz sangrando", "10 minutos"}, {"to com azia oq fazer", "deitar"}, {"fui picado por escorpião", "192"}, {"pisei em um prego", "tétano"}, {"quantos dentes de leite a criança tem", "20"},
            {"pode tomar aspirina com dengue", "não tome AAS"}, {"telefone do corpo de bombeiros", "193"}, {"grávida pode tomar ibuprofeno", "pré-natal"},
            {"quando foi a inconfidência mineira", "1789"}, {"quem foi o último imperador do brasil", "Pedro II"}, {"em que ano construíram o muro de berlim", "1961"}, {"quando o titanic afundou", "1912"}, {"quais os estados do nordeste", "Sergipe"},
            {"onde nasce o rio são francisco", "Canastra"}, {"quais países falam português", "Moçambique"}, {"quem inventou a imprensa", "Gutenberg"},
            {"quanto tempo tenho pra devolver compra da internet", "7 dias"}, {"quando sai a segunda parcela do décimo terceiro", "20 de dezembro"}, {"quantos pontos dá multa grave", "grave 5"}, {"pedi demissão, oq recebo", "multa do FGTS"},
            {"mandei um pix errado", "banco"}, {"o que é rotativo do cartão", "juros"}, {"voo cancelado quais meus direitos", "Anac"}, {"quantos senadores tem o brasil", "81"},
            {"quantos mega tem 1 giga", "mil MB"}, {"cookies devo aceitar", "navegador"}, {"como evitar cárie", "flúor"}, {"como fazer guacamole", "abacate"}, {"quantos ml tem uma xícara", "240"}, {"mel estraga", "anos"},
            {"chuveiro não esquenta", "resistência"}, {"acendeu a luz do óleo", "desligue"}, {"quando trocar os pneus", "1,6"}, {"vale a pena álcool ou gasolina", "0,70"},
            {"plural de alemão", "alemães"}, {"é menos ou menas", "não existe"}, {"o que é advérbio", "intensidade"}, {"quantos graus tem um triângulo", "180"}, {"zero é par", "par"}, {"quantos metros quadrados tem 1 hectare", "10.000"},
            {"quem escreveu vidas secas", "Graciliano"}, {"quantas copas o pelé ganhou", "1970"}, {"quem criou a turma da mônica", "Mauricio"}, {"por que a data do carnaval muda", "47 dias"},
        };
        List<String> wrong = new ArrayList<>();
        int refused = 0;
        for (String[] x : qa) { Evidence e = direct(p, x[0]); if (e == null) { refused++; wrong.add(x[0] + " → nada"); } else if (!e.text.contains(x[1])) fail(x[0] + " → " + e.title); }
        System.out.println("temas do dia a dia: " + (qa.length - refused) + "/" + qa.length + " " + wrong);
        assertTrue(refused <= qa.length / 10, wrong.toString());
    }

    /** A text that has the fact further on still misleads when it opens with another one ("É o Everest" for Brazil). */
    @Test void theAnswerOpensWithWhatWasAsked() throws Exception {
        KnowledgePacks p = packs();
        String[][] qa = {{"qual o pico mais alto do brasil", "Neblina"}, {"qual a montanha mais alta do brasil", "Neblina"}, {"qual a montanha mais alta do mundo", "Everest"}, {"qual o maior oceano do mundo", "Pacífico"},
            {"qual o maior estado do brasil", "Amazonas"}, {"qual o menor estado do brasil", "Sergipe"}, {"qual o maior continente", "Ásia"}, {"quantos estados tem o brasil", "26"}, {"quantos continentes existem", "seis"}};
        for (String[] x : qa) {
            Evidence e = direct(p, x[0]);
            assertNotNull(e, x[0]);
            assertTrue(e.text.split("\\.\\s")[0].contains(x[1]), x[0] + " → " + e.text);
        }
    }

    /** The elephant left this list on 2026-12-22: the topic of animal gestation now states it (22 months). */
    @Test void whatTheTopicDoesNotCoverIsNotAnswered() throws Exception {
        KnowledgePacks p = packs();
        for (String q : ("quanto custa trocar o óleo|quanto tempo dura a gravidez de uma girafa|quantos graus está a água do mar|quantos litros tem uma caixa d'água|quem descobriu a gravidade em marte|qual o maior rio da europa"
                + "|qual o maior vulcão do mundo|quanto está o dólar|qual a inflação de 2031|quem ganhou o oscar esse ano|quem inventou o futebol americano|quantos ossos tem um gato|quando acabou a guerra da ucrânia"
                + "|quem foi o segundo presidente do brasil|quem inventou a vacina da covid|qual o preço do feijão|quantos dentes tem um tubarão|qual o maior país da áfrica|quantos dias de férias tem um estagiário|o que minha mãe quer de presente"
                + "|qual é a moeda|o que é a capital|quem inventou o micro-ondas|qual a distância da terra a marte|quantos jogadores tem no futsal").split("\\|"))
            assertNull(direct(p, q), () -> { Evidence e = direct(p, q); return q + " → " + (e == null ? "" : e.title); });
    }
}
