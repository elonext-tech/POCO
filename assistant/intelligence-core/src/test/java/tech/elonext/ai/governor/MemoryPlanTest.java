package tech.elonext.ai.governor;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MemoryPlanTest {
    /** Android 14+ never sends a level above BACKGROUND: that one must already free the voice models. */
    @Test void backgroundFreesEverythingIdle() {
        MemoryPlan p = MemoryPlan.onTrim(MemoryPlan.BACKGROUND, false);
        assertTrue(p.languageModel && p.embedder && p.voice);
        assertFalse(MemoryPlan.onTrim(MemoryPlan.BACKGROUND, true).voice);
        assertTrue(MemoryPlan.onTrim(MemoryPlan.COMPLETE, false).voice);
    }
    @Test void changingScreensFreesNothing() { assertTrue(MemoryPlan.onTrim(MemoryPlan.UI_HIDDEN, false).nothing()); }
    @Test void pressureInUseKeepsTheVoice() {
        assertFalse(MemoryPlan.onTrim(MemoryPlan.RUNNING_CRITICAL, false).voice);
        assertTrue(MemoryPlan.onTrim(MemoryPlan.RUNNING_LOW, false).languageModel);
    }
    @Test void aQuietRoomLeavesOnlyTheDetector() {
        assertTrue(MemoryPlan.restRecognizer(MemoryPlan.HIDDEN_MS, MemoryPlan.QUIET_MS, false));
        assertFalse(MemoryPlan.restRecognizer(MemoryPlan.HIDDEN_MS, MemoryPlan.QUIET_MS - 1, false));
        assertFalse(MemoryPlan.restRecognizer(-1, MemoryPlan.QUIET_MS, false));   // screen open: it answers at once
        assertTrue(MemoryPlan.restRecognizer(-1, 0, true));
    }
    @Test void hiddenForAWhileOrIdleVoice() {
        assertTrue(MemoryPlan.onIdle(5_000, 10_000, false, false).nothing());
        assertTrue(MemoryPlan.onIdle(MemoryPlan.HIDDEN_MS, 0, false, false).voice);
        assertFalse(MemoryPlan.onIdle(MemoryPlan.HIDDEN_MS, 0, true, false).voice);
        assertTrue(MemoryPlan.onIdle(1, 0, false, true).voice);
        assertTrue(MemoryPlan.onIdle(-1, MemoryPlan.VOICE_IDLE_MS, false, false).voice);
        assertTrue(MemoryPlan.onIdle(-1, 0, false, false).nothing());
        assertTrue(MemoryPlan.onIdle(-1, 0, false, true).languageModel);
        assertFalse(MemoryPlan.onIdle(-1, 0, false, true).voice);
    }
}
