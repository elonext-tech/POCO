package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.*;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

/**
 * IA PRO, módulo 14. The owner asked why the sky is blue and got a message about free memory. In every state of the
 * phone a question gets an answer about the subject, and what the engine went through stays in the diagnostics field.
 */
class NaturalAnswersTest {
    @TempDir File dir;
    private static final Pattern INTERNAL = Pattern.compile(
        "(?iu)mem[oó]ria livre|condi[cç][aã]o t[eé]rmica|or[cç]amento|modelo de linguagem|motor|pausa de seguran|quantiza|token|thread|carregar|\\bRAM\\b|\\bMB\\b|\\bGB\\b|Exception|null|\\(IT\\)|guardian");

    private FakeLlm llm;

    private Intelligence ai(DeviceSnapshot d) throws Exception {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        ai.packs.add(pack);
        llm = new FakeLlm();
        ai.setLlmProvider(llm);
        ai.setDevice(() -> d);
        return ai;
    }

    private static DeviceSnapshot phone(int freeMb, int thermal, boolean low, boolean game) {
        return new DeviceSnapshot(7680, freeMb, low, thermal, 80, false, false, game, 8, 216);
    }

    private Map<String, Intelligence> states() throws Exception {
        Map<String, Intelligence> m = new LinkedHashMap<>();
        m.put("sobra", ai(phone(4000, 0, false, false)));
        m.put("pouca RAM", ai(phone(900, 0, false, false)));
        m.put("sistema sem RAM", ai(phone(300, 0, true, false)));
        m.put("quente", ai(phone(4000, 5, false, false)));
        m.put("jogo", ai(phone(1300, 0, false, true)));
        m.put("sem modelo", ai(phone(4000, 0, false, false)));
        llm.installed = false;
        m.put("modelo quebra", ai(phone(4000, 0, false, false)));
        llm.fail = new RuntimeException("motor encerrou: 137");
        Intelligence paused = ai(phone(4000, 0, false, false));
        for (int i = 0; i < 10; i++) paused.guardian.failure("llm", "falha");
        m.put("proteção ativa", paused);
        return m;
    }

    @Test void theSkyIsExplainedInEveryState() throws Exception {
        for (Map.Entry<String, Intelligence> e : states().entrySet())
            for (String q : new String[] {"Por que o céu é azul?", "pq o ceu e azul", "vc sabe pq o céu fica azul?", "me explica por que o céu é azul"}) {
                Response r = e.getValue().handle(Request.text(q), null);
                String at = e.getKey() + " / " + q + " → " + r;
                assertTrue(r.text.contains("azul") && r.text.contains("espalha"), at);
                assertEquals(Response.Route.KNOWLEDGE, r.route, at);
                assertFalse(INTERNAL.matcher(r.text).find(), at);
                assertTrue(r.sources.toString().contains(EssentialPack.TITLE), at);
            }
    }

    @Test void nothingInternalInAnyAnswer() throws Exception {
        for (Map.Entry<String, Intelligence> e : states().entrySet())
            for (String q : new String[] {"quem inventou a lâmpada?", "qual a cor do céu em Marte?", "escreve um poema sobre o mar", "me conta uma piada",
                    "acende a luz da sala", "o que diz o manual sobre a garantia", "traduz bom dia para o inglês", "qual a capital da Mongólia?"}) {
                Response r = e.getValue().handle(Request.text(q), null);
                String at = e.getKey() + " / " + q + " → " + r;
                assertFalse(r.text.trim().isEmpty(), at);
                assertFalse(INTERNAL.matcher(r.text).find(), at);
            }
    }

    @Test void theReasonStaysInDiagnostics() throws Exception {
        Intelligence ai = ai(phone(300, 0, true, false));
        Response r = ai.handle(Request.text("escreve um poema sobre o mar"), null);
        assertEquals(Response.Route.REFUSE, r.route);
        assertNotNull(r.engineStats);
        assertTrue(r.engineStats.contains("modelo"), r.engineStats);
    }

    @Test void otherModelsLeaveBeforeGivingUp() throws Exception {
        int[] free = {900};
        Intelligence ai = ai(phone(900, 0, false, false));
        ai.setDevice(() -> phone(free[0], 0, false, false));
        FakeLlm f = llm;
        ai.setLlmProvider(new LlmProvider() {
            @Override public List<Router.Model> installed() { return f.installed(); }
            @Override public tech.elonext.ai.engine.LlmEngine acquire(String id, ResourceGovernor.Budget b) { return f.acquire(id, b); }
            @Override public String template(String id) { return "chatml"; }
            @Override public boolean reclaim() { free[0] = 3400; return true; }
        });
        Response r = ai.handle(Request.text("escreve um poema sobre o mar"), null);
        assertEquals(Response.Route.GENERATIVE, r.route, r.toString());
        assertEquals(1, f.loads);
    }

    @Test void aSmallerReserveIsTheLastTryAndNeverUnderPressure() throws Exception {
        // 1600 MB model, 2500 MB free: the normal reserve (1240) refuses it, the last-try reserve (800) accepts it.
        Response r = ai(phone(2500, 0, false, false)).handle(Request.text("escreve um poema sobre o mar"), null);
        assertEquals(Response.Route.GENERATIVE, r.route, r.toString());
        for (DeviceSnapshot d : new DeviceSnapshot[] {phone(2500, 0, true, false), phone(2500, 4, false, false), phone(2500, 0, false, true)})
            assertEquals(Response.Route.REFUSE, ai(d).handle(Request.text("escreve um poema sobre o mar"), null).route, d.toString());
    }

    @Test void aGeneralQuestionWithoutSourceGoesToTheModelNotToTheLibraryNotice() throws Exception {
        Intelligence ai = ai(phone(4000, 0, false, false));
        llm.answer = "A capital da Groenlândia é Nuuk.";
        Response r = ai.handle(Request.text("qual a capital da Groenlândia?"), null);
        assertTrue(r.text.startsWith(llm.answer), r.toString());
    }
}
