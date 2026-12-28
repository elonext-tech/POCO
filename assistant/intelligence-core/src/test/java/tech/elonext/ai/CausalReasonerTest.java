package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.EssentialPack;
import tech.elonext.ai.reasoning.CausalReasoner;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Capacidade 15: raciocínio causal determinístico, sem modelo, sobre o que o dono afirmou. */
class CausalReasonerTest {
    private static String ask(String text) { return CausalReasoner.answer(text); }

    @Test void forwardFromAConditional() {
        String a = ask("Se chover, a rua fica molhada. O que acontece se chover?");
        assertNotNull(a);
        assertTrue(a.contains("chover → a rua fica molhada"), a);
    }

    @Test void forwardChainOfThreeStepsIsExplained() {
        String a = ask("Se chover, a rua fica molhada. Se a rua fica molhada, o chão fica escorregadio. "
            + "Se o chão fica escorregadio, as pessoas escorregam. O que acontece se chover?");
        assertTrue(a.contains("chover → a rua fica molhada → o chão fica escorregadio → as pessoas escorregam"), a);
        assertTrue(a.contains("3 passos"), a);
    }

    @Test void forwardChainStopsAtFourSteps() {
        String a = ask("Fogo causa fumaça. Fumaça causa tosse. Tosse causa cansaço. Cansaço causa sono. Sono causa atraso. O que acontece se houver fogo?");
        assertTrue(a.contains("fogo → fumaça → tosse → cansaço → sono"), a);
        assertFalse(a.contains("atraso"), "no máximo 4 passos: " + a);
    }

    @Test void whyWalksBackwardThroughTheChain() {
        String a = ask("O calor causa dilatação. A dilatação provoca rachaduras. Por que surgem rachaduras?");
        assertTrue(a.contains("o calor → dilatação → rachaduras"), a);
    }

    @Test void whatCausesAndBecauseStatements() {
        assertTrue(ask("Fumar provoca tosse. O que causa tosse?").contains("fumar → tosse"));
        String a = ask("A planta morreu porque faltou água. Por que a planta morreu?");
        assertTrue(a.contains("faltou água → a planta morreu"), a);
        a = ask("Quando faz calor, o gelo derrete. O que acontece quando faz calor?");
        assertTrue(a.contains("faz calor → o gelo derrete"), a);
    }

    @Test void denyingTheAntecedentIsRefused() {
        String a = ask("Se chover, a rua fica molhada. Se lavarem a calçada, a rua fica molhada. "
            + "Se não chover, então a rua não fica molhada?");
        assertTrue(a.startsWith("Não necessariamente"), a);
        assertTrue(a.contains("negação do antecedente"), a);
        assertTrue(a.contains("lavarem a calçada"), "cita a outra causa conhecida: " + a);
    }

    @Test void noKnownRelationMeansNoCause() {
        String a = ask("O calor causa dilatação. Por que o céu é azul?");
        assertTrue(a.startsWith("Não sei a causa"), a);
        a = ask("O calor causa dilatação. O que acontece se eu pular?");
        assertTrue(a.startsWith("Não sei"), a);
        assertFalse(a.contains("dilatação"), a);
    }

    @Test void correlationIsNotCause() {
        String a = ask("Sorvete e afogamentos acontecem juntos. Sorvete causa afogamentos?");
        assertFalse(a.startsWith("Sim"), a);
        assertTrue(a.contains("correlação não é causa"), a);
        a = ask("Sorvete e afogamentos acontecem juntos. Por que acontecem afogamentos?");
        assertTrue(a.startsWith("Não sei a causa"), a);
        assertTrue(a.contains("correlação"), a);
    }

    @Test void yesNoAndCycles() {
        assertTrue(ask("O calor causa dilatação. A dilatação provoca rachaduras. O calor causa rachaduras?").startsWith("Sim"));
        String a = ask("Estresse causa insônia. Insônia causa estresse. O que acontece se houver estresse?");
        assertTrue(a.contains("estresse → insônia"), a);
    }

    @Test void statementsFromEarlierTurnsOfTheSession() {
        String a = CausalReasoner.answer("o que acontece se chover?", Arrays.asList("se chover a rua fica molhada", "que horas são?"));
        assertTrue(a.contains("chover → a rua fica molhada"), a);
    }

    @Test void otherTextIsLeftToTheRestOfTheSystem() {
        assertNull(ask("quem é você?"));
        assertNull(ask("por que o céu é azul?"));                       // sem nenhuma relação dita: o conhecimento responde
        assertNull(ask("se chover amanhã me lembra de levar o guarda-chuva"));
        assertNull(ask("Ana é mais alta que Bia. Bia é mais alta que Carla. Quem é a mais baixa?"));
    }

    // Pelo núcleo completo, sem modelo.
    @Nested class ThroughIntelligence {
        @TempDir File dir;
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
        }

        private Response say(String s) { now[0] += 60_000; return ai.handle(Request.text(s), null); }

        @Test void oneMessageWithAChain() {
            Response r = say("Se chover, a rua fica molhada. Se a rua fica molhada, o chão fica escorregadio. O que acontece se chover?");
            assertEquals(Response.Route.RULE, r.route, r.toString());
            assertTrue(r.text.contains("chover → a rua fica molhada → o chão fica escorregadio"), r.text);
        }

        @Test void relationsToldInEarlierTurns() {
            say("o calor causa dilatação");
            say("a dilatação provoca rachaduras");
            Response r = say("por que surgem rachaduras?");
            assertEquals(Response.Route.RULE, r.route, r.toString());
            assertTrue(r.text.contains("o calor → dilatação → rachaduras"), r.text);
            r = say("se não fizer calor, então não surgem rachaduras?");
            assertTrue(r.text.contains("negação do antecedente"), r.text);
        }
    }
}
