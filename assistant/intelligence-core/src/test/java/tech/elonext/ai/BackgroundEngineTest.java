package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.BackgroundEngine;
import tech.elonext.ai.governor.BackgroundEngine.PauseReason;
import tech.elonext.ai.governor.BackgroundEngine.State;
import tech.elonext.ai.governor.GameDetector;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Segundo plano (§13): máquina de estados explícita, pausas por motivo e detecção de jogo pelos eventos de uso. */
class BackgroundEngineTest {
    private final long[] now = {0};
    private BackgroundEngine engine() { return new BackgroundEngine(() -> now[0]++, 16); }

    @Test void followsTheVoiceCycleAndRefusesSkippedSteps() {
        BackgroundEngine e = engine();
        List<String> seen = new ArrayList<>();
        e.addListener((from, to, why) -> seen.add(from + ">" + to));
        assertFalse(e.to(State.THINKING, "sem iniciar"), "parado não pensa");
        assertEquals(1, e.refused());
        assertTrue(e.to(State.STARTING, "início"));
        assertTrue(e.to(State.IDLE, "palavra de ativação"));
        assertTrue(e.to(State.LISTENING, "voz detectada"));
        assertTrue(e.to(State.RECOGNIZING, "fim da fala"));
        assertTrue(e.to(State.THINKING, "turno"));
        assertTrue(e.to(State.EXECUTING, "ferramenta"));
        assertTrue(e.to(State.SPEAKING, "resposta"));
        assertTrue(e.to(State.IDLE, "fim da fala"));
        assertFalse(e.to(State.STOPPED, "sem passar por STOPPING"));
        assertTrue(e.to(State.STOPPING, "parar"));
        assertTrue(e.to(State.STOPPED, "parado"));
        assertEquals(Arrays.asList("STOPPED>STARTING", "STARTING>IDLE", "IDLE>LISTENING", "LISTENING>RECOGNIZING", "RECOGNIZING>THINKING",
            "THINKING>EXECUTING", "EXECUTING>SPEAKING", "SPEAKING>IDLE", "IDLE>STOPPING", "STOPPING>STOPPED"), seen);
        assertEquals(2, e.refused());
    }

    @Test void everyStateCanStopAndNoneSkipsStopping() {
        for (State s : State.values()) {
            if (s == State.STOPPED || s == State.STOPPING) continue;
            assertTrue(BackgroundEngine.allowed(s, State.STOPPING), s + " precisa poder parar");
            assertFalse(BackgroundEngine.allowed(s, State.STOPPED), s + " não pode pular STOPPING");
        }
    }

    @Test void pauseKeepsEveryReasonAndResumesListening() {
        BackgroundEngine e = engine();
        e.to(State.STARTING, ""); e.to(State.LISTENING, ""); e.to(State.THINKING, "");
        assertTrue(e.pause(PauseReason.CALL));
        assertEquals(State.PAUSED, e.state());
        assertTrue(e.pause(PauseReason.THERMAL));
        assertFalse(e.to(State.LISTENING, "não sai da pausa sem o motivo acabar"));
        assertEquals(State.PAUSED, e.resume(PauseReason.CALL), "o calor ainda pausa");
        assertEquals(State.LISTENING, e.resume(PauseReason.THERMAL), "volta a ouvir, não a pensar");
        assertTrue(e.pausedBy().isEmpty());
    }

    @Test void pauseFromIdleResumesIdleAndStopClearsReasons() {
        BackgroundEngine e = engine();
        e.to(State.STARTING, ""); e.to(State.IDLE, "");
        e.pause(PauseReason.OWNER);
        assertEquals(State.IDLE, e.resume(PauseReason.OWNER));
        e.pause(PauseReason.CALL);
        assertTrue(e.to(State.STOPPING, "parar durante a chamada"));
        assertTrue(e.pausedBy().isEmpty());
        assertFalse(e.pause(PauseReason.CALL), "parado não pausa");
    }

    @Test void aPauseBeforeTheMicrophoneOpensCountsAndComingBackDoesNotSayItHears() {
        BackgroundEngine e = engine();
        e.to(State.STARTING, "abrindo");
        assertTrue(e.pause(PauseReason.CALL), "a ligação chegou enquanto o microfone abria");
        assertEquals(State.RECOVERING, e.resume(PauseReason.CALL, State.RECOVERING), "só volta a ouvir quando o som chegar");
        assertTrue(e.to(State.LISTENING, "primeiro som"));
    }

    @Test void historyIsBounded() {
        BackgroundEngine e = new BackgroundEngine(() -> 0, 3);
        e.to(State.STARTING, ""); e.to(State.IDLE, ""); e.to(State.LISTENING, ""); e.to(State.IDLE, "");
        assertEquals(3, e.history().size());
        assertEquals(State.IDLE, e.history().get(2).to);
    }

    @Test void detectsFreeFireAndCategoryGamesFromUsageEvents() {
        GameDetector g = new GameDetector(p -> p.equals("com.example.corrida"));
        g.apply(Arrays.asList(new GameDetector.Event(10, "com.android.launcher", true), new GameDetector.Event(20, "com.dts.freefireth", true)));
        assertTrue(g.gameInForeground());
        g.apply(Collections.singletonList(new GameDetector.Event(30, "com.dts.freefireth", false)));
        assertFalse(g.gameInForeground());
        g.apply(Collections.singletonList(new GameDetector.Event(40, "com.example.corrida", true)));
        assertTrue(g.gameInForeground(), "categoria de jogo do Android");
        g.apply(Collections.singletonList(new GameDetector.Event(35, "com.whatsapp", true)));
        assertEquals("com.example.corrida", g.foreground(), "evento antigo não volta o estado");
        g.setOwnerLists(null, Collections.singleton("com.example.corrida"));
        assertFalse(g.gameInForeground(), "o proprietário pode excluir");
        g.setOwnerLists(Collections.singleton("com.whatsapp"), null);
        g.apply(Collections.singletonList(new GameDetector.Event(50, "com.whatsapp", true)));
        assertTrue(g.gameInForeground(), "o proprietário pode incluir");
    }

    @Test void gameInAutoProfileGivesTheGamerBudget() {
        DeviceSnapshot playing = new DeviceSnapshot(7800, 3500, false, 1, 80, false, false, true, 8);
        ResourceGovernor.Budget b = new ResourceGovernor().budget(playing, ResourceGovernor.Profile.AUTO);
        assertEquals(ResourceGovernor.Profile.GAMER, b.effective);
        assertFalse(b.allowIndexing);
        assertFalse(b.allowEmbeddings);
        assertTrue(b.maxModelRamMb <= 700, "só o modelo leve cabe durante o jogo");
        assertEquals(2, b.threads);
    }
}
