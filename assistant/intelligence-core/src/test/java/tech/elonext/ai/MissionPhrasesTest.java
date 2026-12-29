package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 0.8.0: the owner's own examples of the mission, through the real core, without the conversation model. */
class MissionPhrasesTest {
    @TempDir File dir;
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};
    private Intelligence ai;

    @BeforeEach void start() throws Exception {
        ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        ai.packs.add(pack);
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() {
                Map<String, String> m = new TreeMap<>();
                m.put("WhatsApp", "com.whatsapp"); m.put("Free Fire", "com.dts.freefireth");
                return m;
            }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe() + (pkg == null ? "" : " " + pkg)); return new DeviceCommands.Result(true, "Feito."); }
        });
    }

    private Response say(String s) { now[0] += 60_000; ran.clear(); return ai.handle(Request.text(s), null); }

    @Test void calledByNameTheRequestStillRuns() {
        say("IT, abre o WhatsApp"); assertEquals(Collections.singletonList("abrir whatsapp com.whatsapp"), ran);
        say("IT, abre o FF"); assertEquals(1, ran.size()); assertTrue(ran.get(0).endsWith("com.dts.freefireth"), ran.toString());
        say("Elonext, aumenta o volume"); assertEquals(Collections.singletonList("aumentar o volume"), ran);
        say("Jarvis abre o zap"); assertEquals(Collections.singletonList("abrir whatsapp com.whatsapp"), ran);
        Response r = say("IT, olha para mim");
        assertEquals(1, ran.size(), r.toString()); assertTrue(ran.get(0).contains("câmera"), ran.toString());
        assertEquals(Response.Route.RULE, say("IT, que horas são?").route);
    }

    @Test void aNameUsedAsAWordIsKept() {
        tech.elonext.ai.voice.WakeWord names = tech.elonext.ai.voice.WakeWord.fromList(null);
        for (String s : Arrays.asList("Elonext é bom?", "IT da empresa caiu", "it is raining", "Jarvis é um filme?", "Javis foi o primeiro app", "o IT, abre amanhã"))
            assertNull(Intelligence.withoutName(names, s), s);
        assertEquals("abre o zap", Intelligence.withoutName(names, "IT, abre o zap"));
        assertEquals("que horas são?", Intelligence.withoutName(names, "Oi Elonext, que horas são?"));
        assertEquals("toca Djavan", Intelligence.withoutName(tech.elonext.ai.voice.WakeWord.fromList("Aurora"), "Aurora, toca Djavan"));
    }

    @Test void shortPhrasesOfTheDay() {
        assertEquals("Estou aqui. Pode perguntar.", say("me responde").text);
        assertTrue(say("que horas são?").text.startsWith("Agora são "));
        say("aumenta o volume"); assertEquals(Collections.singletonList("aumentar o volume"), ran);
    }

    @Test void explainThatUsesWhatWasJustAsked() {
        assertEquals(Response.Route.CLARIFY, say("explica isso para mim").route);
        Response first = say("a fotossíntese");
        assertEquals(Response.Route.KNOWLEDGE, first.route);
        Response more = say("explica isso para mim");
        assertEquals(Response.Route.KNOWLEDGE, more.route, more.toString());
        assertTrue(more.text.toLowerCase().contains("fotossíntese"), more.text);
    }

    @Test void remindMeOfThatTomorrow() {
        Response told = say("meu dentista é na quinta às 10h");
        assertEquals(Response.Route.MEMORY, told.route, told.toString());
        Response r = say("me lembra disso amanhã");
        assertEquals(Response.Route.TOOL, r.route, r.toString());
        assertTrue(r.text.startsWith("Lembrete criado: seu dentista é na quinta às 10h — "), r.text);
        assertTrue(r.text.contains("24 de dezembro"), r.text);   // "amanhã" asked now wins over the day inside what was said
        assertTrue(ai.handle(Request.text("quais lembretes eu tenho?"), null).text.contains("dentista"));
    }

    @Test void remindMeOfThatWithNothingBeforeAsks() {
        Response r = say("me lembra disso amanhã");
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.startsWith("Lembrar do quê?"), r.text);
    }

    @Test void whatIDoNotKnowIsNotInvented() {
        assertTrue(say("qual a capital da Austrália?").text.contains("Camberra"), "a tabela de países sabe desde a 0.9.0");
        Response r = say("quem ganhou o campeonato de bocha de Xapuri em 1987?");
        assertTrue(r.text.startsWith("Essa pergunta depende da NEXUS"), r.text);
    }

    /** 0.9.0: wrong answers found by the second independent set and by the facts review. */
    @Test void questionsAboutOthersAreNotAboutUs() {
        for (String[] e : new String[][]{{"quem é o papa?", "Leão XIV"}, {"quem é o dono do google?", "Larry Page"}, {"quem escreveu O Príncipe?", "Maquiavel"},
                {"quem é o padroeiro das causas impossíveis?", "Judas Tadeu"}, {"quanto é a raiz de 2?", "1,414"}, {"me lembra o que significa ONU", "Nações Unidas"}}) {
            Response r = say(e[0]);
            assertTrue(r.text.contains(e[1]), e[0] + " → " + r);
        }
        assertTrue(say("quem é o seu dono?").text.contains("seu nome"), "continua sendo sobre o dono");
        assertTrue(say("quem é o dono do celular?").text.contains("seu nome"));
        assertTrue(say("me lembra o que é pra comprar amanhã").text.length() > 0);
        assertTrue(ai.reminders.pending().size() <= 1);
        say("toca um sertanejo");
        assertEquals(1, ran.size(), "gênero musical"); assertTrue(ran.get(0).contains("sertanejo"), ran.toString());
    }
}
