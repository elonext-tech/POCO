package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.design.*;
import static org.junit.jupiter.api.Assertions.*;

/** GHOST ONE at the top of the phone: only facts of a conversation, spaced, and nothing at rest. */
class IslandTest {
    private final Island i = new Island();

    @Test void restingAndWaitingLeaveTheTopOfThePhoneAlone() {
        for (AssistantState s : new AssistantState[] {AssistantState.DESATIVADO, AssistantState.AGUARDANDO, AssistantState.PAUSADO, AssistantState.INICIALIZANDO}) {
            i.live(s);
            assertEquals(GhostState.IDLE, i.now(0), s.name());
            assertEquals(-1, i.delay(0));
        }
    }

    @Test void aTurnGoesFromListeningToTheOutcomeAndBack() {
        i.live(AssistantState.ESCUTANDO); assertEquals(GhostState.LISTENING, i.now(0));
        i.live(AssistantState.RACIOCINANDO); assertEquals(GhostState.THINKING, i.now(1));
        i.live(AssistantState.EXECUTANDO); assertEquals(GhostState.EXECUTING, i.now(2));
        i.outcome(RobotState.SUCCESS, 1000);
        i.live(AssistantState.RESPONDENDO); assertEquals(GhostState.RESPONDING, i.now(1100));
        i.live(AssistantState.AGUARDANDO); assertEquals(GhostState.DONE, i.now(1200));
        assertEquals(2300, i.pending(1200));
        assertEquals(GhostState.IDLE, i.now(1000 + Island.SUCCESS_MS));
        assertEquals(0, i.pending(5000));
    }

    @Test void newWorkEndsTheOldErrorAndAPlainAnswerHasNoOutcome() {
        i.live(AssistantState.ESCUTANDO); i.outcome(RobotState.ERROR, 0);
        assertEquals(GhostState.ERROR, i.now(10));
        i.live(AssistantState.INTERPRETANDO); assertEquals(GhostState.THINKING, i.now(20));
        i.outcome(null, 30); i.live(AssistantState.AGUARDANDO); assertEquals(GhostState.IDLE, i.now(31));
    }

    @Test void updatesAreSpacedAndRepeatsAreNotSent() {
        i.live(AssistantState.ESCUTANDO); assertEquals(0, i.delay(0)); i.send(0);
        assertEquals(-1, i.delay(10));
        i.live(AssistantState.RACIOCINANDO); assertEquals(Island.GAP_MS - 10, i.delay(10)); assertEquals(0, i.delay(Island.GAP_MS));
    }

    @Test void theChipFitsTheSpaceAndRestHasNone() {
        for (GhostState s : GhostState.values()) assertTrue(Island.chip(s).length() <= 7, s.name());
        assertEquals("", Island.chip(GhostState.IDLE));
    }
}
