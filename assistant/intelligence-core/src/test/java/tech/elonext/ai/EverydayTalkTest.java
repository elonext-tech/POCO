package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import tech.elonext.ai.language.*;
import tech.elonext.ai.reasoning.Questions;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** IA PRO, módulo 17: everyday Portuguese that only makes sense inside the conversation. */
class EverydayTalkTest {
    @TempDir File dir;
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};
    private FakeLlm llm;
    private JdbcDb db;
    private Intelligence ai;

    @BeforeEach void start() throws Exception { db = JdbcDb.memory(); ai = open(); }

    private Intelligence open() throws Exception {
        Intelligence a = new Intelligence(db, () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        a.packs.add(pack);
        llm = new FakeLlm();
        llm.installed = false;
        a.setLlmProvider(llm);
        a.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
        a.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() {
                Map<String, String> m = new TreeMap<>();
                m.put("WhatsApp", "com.whatsapp"); m.put("Free Fire", "com.dts.freefireth"); m.put("Instagram", "com.instagram.android"); m.put("YouTube", "com.google.android.youtube");
                return m;
            }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe() + (pkg == null ? "" : " " + pkg)); return new DeviceCommands.Result(true, "Feito."); }
        });
        return a;
    }

    private Response say(String s) { now[0] += 1000; return ai.handle(Request.text(s), null); }

    @Test void appsByTheirNicknames() {
        String[][] c = {{"abre o zap", "com.whatsapp"}, {"abre o ff", "com.dts.freefireth"}, {"abre o efe efe", "com.dts.freefireth"}, {"abre o free fire", "com.dts.freefireth"},
            {"abre o insta", "com.instagram.android"}, {"abre o yt", "com.google.android.youtube"}, {"abre o zapsap", "com.whatsapp"}, {"abra o zap sap", "com.whatsapp"}, {"abre o zap zap", "com.whatsapp"}};
        for (String[] x : c) { ran.clear(); say(x[0]); assertTrue(ran.size() == 1 && ran.get(0).endsWith(x[1]), x[0] + " → " + ran); }
    }

    @Test void callsWhoWasNamedOrAsks() {
        assertEquals("Para quem? Me diga o nome.", say("liga pra ela").text);
        Response r = say("a Ana");
        assertTrue(r.text.toLowerCase().contains("escolher ana") && ran.isEmpty(), r + " " + ran);
        ran.clear();
        ai.newConversation();
        say("lembre que a Bia é minha prima");
        r = say("liga pra ela");
        assertTrue((r.text + ran).toLowerCase().contains("bia"), r + " " + ran);
        say("deixa pra lá");
        ran.clear();
        say("confirmo");
        assertTrue(ran.isEmpty(), "o que foi deixado de lado não roda depois: " + ran);
    }

    @Test void droppedCommandDoesNotRunLater() {
        assertEquals(Response.Route.CLARIFY, say("liga para 11 99999-8888").route);
        assertEquals("Tudo bem, deixei pra lá.", say("deixa pra lá").text);
        say("confirmo");
        assertTrue(ran.isEmpty(), ran.toString());
        say("liga para 11 99999-8888");
        say("cancela");
        say("confirmo");
        assertTrue(ran.isEmpty(), ran.toString());
    }

    @Test void referencesToTheLastAnswerWithoutAModel() {
        assertTrue(say("me explica melhor").text.startsWith("Sobre o que"), "nada foi dito ainda");
        String sky = say("por que o céu é azul?").text;
        Response brief = say("resume");
        assertTrue(brief.text.length() < sky.length() && brief.text.length() <= 240, brief.text);
        assertTrue(sky.contains(brief.text.split(" \\[")[0]), "o resumo é feito de frases da resposta");
        assertEquals(sky, say("por que o céu é azul?").text);
        assertEquals(sky, say("não ouvi, o que você disse?").text);
        assertEquals(sky, say("repete o que você disse").text);
        Response more = say("me explica melhor");
        assertNotEquals(sky, more.text);
        assertEquals(Response.Route.CLARIFY, say("não, eu quis dizer outra coisa").route);
    }

    @Test void referencesGoToTheModelWithTheQuestionInFull() {
        llm.installed = true;
        say("por que o céu é azul?");
        say("explica como se eu tivesse 10 anos");
        assertTrue(llm.lastPrompt.contains("como se eu tivesse 10 anos") && llm.lastPrompt.contains("por que o céu é azul?"), llm.lastPrompt);
        say("dá um exemplo");
        assertTrue(llm.lastPrompt.contains("Dê um exemplo prático") && llm.lastPrompt.contains("por que o céu é azul?"), "o assunto continua sendo a pergunta original");
        llm.answer = "A Torre Eiffel mede 330 metros e fica em Paris.";
        assertFalse(say("resume").text.contains("Eiffel"), "resumo inventado é trocado por frases da própria resposta");
    }

    @Test void continueWhatWasInterrupted() throws Exception {
        assertTrue(say("continua o que tava fazendo").text.startsWith("Não tem nada pela metade"));
        db.insert("INSERT INTO task_journal(goal, client, state, steps, started, updated) VALUES (?,?,?,?,?,?)", "calcule 2 mais 2 e depois abre o insta", "app", "RUNNING", "", now[0], now[0]);
        ai = open();
        Response r = say("continua o que tava fazendo");
        assertTrue(r.text.contains("calcule 2 mais 2"), r.text);
        assertTrue(ran.isEmpty(), "nada recomeça sozinho");
        assertTrue(say("faz de novo").text.contains("4"));
    }

    @Test void voiceRequests() {
        assertTrue(say("mais devagar").text.startsWith("Ainda não consigo"));
        List<String> asked = new ArrayList<>();
        ai.setSpokenReplies(new Intelligence.SpokenReplies() { @Override public void set(boolean on) {} @Override public boolean adjust(String how) { return asked.add(how); } });
        assertEquals("Certo, vou falar mais devagar.", say("fala mais devagar").text);
        assertEquals(Collections.singletonList("slower"), asked);
        say("fala mais alto");
        assertEquals(Collections.singletonList("aumentar o volume"), ran);
    }

    @Test void severalQuestionsAtOnce() {
        Response r = say("que horas são e que dia é hoje?");
        assertTrue(r.text.contains("Agora são") && r.text.contains("Hoje é"), r.text);
        r = say("Quanto é 2+2? E por que o céu é azul?");
        assertTrue(r.text.contains("O resultado é 4") && r.text.length() > 150, r.text);
        assertTrue(Questions.split("qual a diferença entre vírus e bactéria?").isEmpty());
        assertTrue(Questions.split("comprei pão e quanto custou?").isEmpty());
        assertTrue(Questions.split("o que é a? o que é b? o que é c? o que é d? o que é e?").isEmpty(), "limite de partes");
    }

    @Test void languages() {
        LanguageDetector d = new LanguageDetector();
        assertEquals("es", d.detect("¿Dónde está la biblioteca? Yo no puedo hacer eso hoy").language);
        assertEquals("pt", d.detect("você pode me dizer como fazer isso").language);
        assertEquals("ht", ReplyLanguage.noticed("Mwen pa konnen kijan pou m fe sa"));
        assertNull(ReplyLanguage.noticed("o que é isso aqui"));
        assertTrue(say("responde em inglês").text.contains("preciso da inteligência de conversa"));
        llm.installed = true;
        assertTrue(say("responde em francês").text.contains("ainda não foi avaliado"));
        say("me conta uma curiosidade sobre pontes suspensas antigas do interior");
        assertTrue(llm.lastPrompt.contains("Nesta conversa, responda em francês."), llm.lastPrompt);
        say("volta pro português");
        say("me conta uma curiosidade sobre moinhos antigos do interior");
        assertFalse(llm.lastPrompt.contains("Nesta conversa, responda em"), llm.lastPrompt);
        say("What is the oldest bridge that they have in this city?");
        assertTrue(llm.lastPrompt.contains("Nesta conversa, responda em inglês."), llm.lastPrompt);
    }

    @Test void modelSumsAreChecked() {
        llm.installed = true;
        llm.answer = "Se cada caixa leva 12 garrafas, 12 × 8 = 94 garrafas no caminhão.";
        Response r = say("me conta como organizar garrafas num caminhão pequeno");
        assertTrue(r.text.contains("Conferi as contas: 12 × 8 = 96, não 94"), r.text);
    }

    @Test void shortSumsAndSentencesThatWereMisread() {
        assertEquals("O resultado é 27.", say("3 ao cubo").text);
        assertEquals("O resultado é 18.", say("divide 72 por 4").text);
        assertEquals("O resultado é 64.", say("qual a raiz quadrada de 4096?").text);
        assertEquals("O resultado é 138.", say("me diz quanto é cinquenta e um mais oitenta e sete").text);
        assertTrue(say("fevereiro de 2004 tem quantos dias?").text.contains("29 dias"));
        say("que dia é hoje?");
        Response r = say("e depois de amanhã?");
        assertNotEquals(Response.Route.PLAN, r.route, r.text);
        assertFalse(r.text.contains("Lembrete"), r.text);
        assertNotEquals(Response.Route.MEMORY, say("meu carro está esquentando demais, o que faço?").route);
        assertEquals("Até mais!", say("falou, até mais").text);
        assertNotEquals("O resultado é 5.", say("comprei 3 pães a mais").text);
    }
}
