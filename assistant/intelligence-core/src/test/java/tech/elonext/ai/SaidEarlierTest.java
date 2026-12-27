package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

/** What the owner said in this conversation is quoted back; hard moments and courtesy never reach the model. */
class SaidEarlierTest {
    private Intelligence ai;
    private final FakeLlm llm = new FakeLlm();
    @BeforeEach void start() {
        ai = new Intelligence(JdbcDb.memory(), () -> 1_766_400_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
    }
    private Response say(String... all) { Response r = null; for (String s : all) r = ai.handle(Request.text(s), null); return r; }

    @Test void quotesWhatWasSaid() {
        String[][] c = {
            {"sou alérgica a amoxicilina, viu?", "tô com a garganta ruim", "qual foi o remédio que eu disse que não posso tomar?", "amoxicilina"},
            {"Tenho reunião com o contador na segunda, às 9h.", "Vou levar os recibos.", "A que horas é a minha reunião?", "9h"},
            {"botei o alicate na caixa azul", "que calor hoje", "onde que eu pus o alicate?", "caixa azul"},
            {"parei a moto no B1, vaga 12", "tá cheio aqui", "onde foi que eu estacionei?", "B1"},
            {"o Marcos marcou corte pra terça às 9", "e o Beto pra quinta às 11", "quem vem na terça?", "Marcos"}};
        for (String[] x : c) {
            Response r = say(x[0], x[1], x[2]);
            assertTrue(r.text.contains(x[3]), x[2] + " → " + r.route + " " + r.text);
            assertNotEquals(Response.Route.GENERATIVE, r.route, x[2]);
        }
    }

    @Test void otherQuestionsAreLeftAlone() {
        for (String[] x : new String[][] {{"hoje estudei Getúlio Vargas na escola", "quem foi Getúlio Vargas?"}, {"moro perto da capital do Brasil", "qual é a capital do Brasil?"}, {"comprei uma chave nova hoje", "onde fica o Japão?"}}) {
            Response r = say(x);
            assertFalse(r.text.startsWith("Você me disse"), x[1] + " → " + r.text);
        }
    }

    @Test void courtesyHasNoModel() {
        for (String s : new String[] {"bom dia, meu filho, tudo bem com você?", "ô trem bão, cê tá bom?", "tudo bem?", "e aí mano, beleza?"}) {
            Response r = say(s); assertNotEquals(Response.Route.GENERATIVE, r.route, s); assertTrue(r.text.contains("E com você"), s + " → " + r.text);
        }
        assertTrue(say("Bom dia. Com quem tenho o prazer de conversar?").text.toLowerCase().contains("elonext"));
    }

    @Test void despairGetsHelpAndSadnessGetsCare() {
        for (String s : new String[] {"eu quero morrer", "não aguento mais viver", "tô pensando em me matar", "não vejo mais sentido em viver", "ninguém sentiria minha falta"}) assertTrue(say(s).text.contains("188"), s + " → " + ai.handle(Request.text(s), null).text);
        for (String s : new String[] {"quase morri de rir", "quero morrer de tanto comer", "vou me matar no free fire pra testar a skin", "não quero morrer de fome, sugere um lanche"}) assertFalse(ai.handle(Request.text(s), null).text.contains("188"), s);
        for (String[] c : new String[][] {{"to mal mano, minha namorada terminou comigo", "Sinto muito"}, {"hj foi osso, levei bronca do chefe", "sinto muito"}, {"aff que canseira, trabalhei o dia todo", "Descanse"}, {"meu cachorro morreu", "perda"}, {"tô muito nervosa com a prova, me ajuda a acalmar", "respir"}}) {
            Response r = say(c[0]); assertTrue(r.text.toLowerCase().contains(c[1].toLowerCase()) || c[1].equals("respir") && r.text.contains("Puxe o ar"), c[0] + " → " + r.text);
        }
        for (String s : new String[] {"tô cansado, toca uma música", "meu marido foi embora que horas ontem?"}) assertNotEquals("cuidado", say(s).intent, s);
    }

    @Test void whatWasForgottenIsNotQuoted() {
        Response r = say("botei o alicate na caixa azul", "esquece o alicate", "onde que eu pus o alicate?");
        assertFalse(r.text.contains("caixa azul"), r.text);
    }

    @Test void jokesAndTwistersComeFromTheApp() {
        String a = say("me conta uma piada leve").text, b = say("conta outra piada").text;
        assertNotEquals(a, b);
        assertEquals("diversao", say("me ensina um trava língua").intent);
        assertEquals("diversao", say("me fala uma frase bonita pra postar na foto com minha filha").intent);
        for (String s : new String[] {"o que é uma piada?", "traduz essa piada pro inglês", "me conta a história do Brasil"}) assertNotEquals("diversao", say(s).intent, s);
    }

    @Test void textsAreWrittenWithoutTheRuleOfNotKnowing() {
        for (String s : new String[] {"escreve um bilhete para o vizinho", "me da 3 ideias de presente", "inventa uma historia de coelho", "me ajuda a escrever uma mensagem para o chefe"}) assertTrue(tech.elonext.ai.context.Personality.wordsAsked(s), s);
        for (String s : new String[] {"quem escreveu dom casmurro", "qual o nome do presidente", "o que e um poema", "quantos anos tem o papa"}) assertFalse(tech.elonext.ai.context.Personality.wordsAsked(s), s);
        say("escreve um bilhete pro vizinho sobre o barulho");
        assertTrue(llm.lastPrompt.contains("entregue o texto pronto"), llm.lastPrompt);
        say("por que o mar é salgado?");
        assertFalse(llm.lastPrompt.contains("entregue o texto pronto"));
    }
}
