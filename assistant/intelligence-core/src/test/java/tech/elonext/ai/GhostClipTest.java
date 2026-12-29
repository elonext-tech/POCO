package tech.elonext.ai;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.design.*;
import static org.junit.jupiter.api.Assertions.*;

class GhostClipTest {
    @Test void everyStateHasItsOwnMovementAndItsSheetHasTheRightSize() throws Exception {
        for (RobotState s : RobotState.values()) {
            GhostClip c = GhostClip.of(s);
            assertEquals(s.oneShot(), c.once(), s.name());
            assertEquals(s.audible(), c.levels > 1, s.name());
            byte[] b = Files.readAllBytes(Paths.get("../../app/src/main/assets", c.file()));
            assertEquals("VP8X", new String(b, 12, 4, "US-ASCII"));   // extended WebP: canvas size less one, 24 bits each
            assertEquals(GhostClip.COLUMNS * GhostClip.SIDE, 1 + (b[24] & 255 | (b[25] & 255) << 8 | (b[26] & 255) << 16), c.file());
            assertEquals(c.rows() * GhostClip.SIDE, 1 + (b[27] & 255 | (b[28] & 255) << 8 | (b[29] & 255) << 16), c.file());
        }
    }

    @Test void loopsGoRoundAndOutcomesStopOnTheirLastPicture() {
        assertEquals(0, GhostClip.THINKING.frame(0, 0));
        assertEquals(1, GhostClip.THINKING.frame(50, 0));
        assertEquals(0, GhostClip.THINKING.frame(2400, 0));
        assertEquals(23, GhostClip.SUCCESS.frame(60_000, 0));
        assertEquals(0, GhostClip.SUCCESS.frame(-5, 0));
    }

    @Test void onlyTheMeasuredVoiceChoosesTheHeightOfTheBars() {
        GhostClip c = GhostClip.LISTENING;
        assertEquals(0, c.frame(0, 0) / c.frames);
        assertEquals(2, c.frame(0, .5f) / c.frames);
        assertEquals(4, c.frame(0, 9) / c.frames);
        assertEquals(0, c.frame(0, Float.NaN) / c.frames);
        assertTrue(c.frame(1599, 1) < c.frames * c.levels);
    }

    @Test void restingBreathesAndThenRestsBetweenBreaths() {
        assertEquals(1, GhostClip.breath(1600), 1e-4);
        assertTrue(GhostClip.nextBreath(1600) <= 100);
        long quiet = GhostClip.AWAKE / GhostClip.BREATH * GhostClip.BREATH + 100;
        assertEquals(0, GhostClip.breath(quiet), 0);
        assertEquals(GhostClip.PAUSE - 100, GhostClip.nextBreath(quiet));   // one wake-up, not a loop
        assertEquals(1, GhostClip.breath(quiet - 100 + GhostClip.PAUSE + 1600), 1e-4);
    }
}
