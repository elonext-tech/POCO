package tech.elonext.ai.nexus;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static tech.elonext.ai.nexus.NexusLink.*;

class NexusLinkTest {
    @Test void activeNeedsTheCentralToConfirm() {
        assertEquals(OFF, of(null, false, true, true));
        assertEquals(CHECKING, of(null, true, true, false), "ter a credencial não é estar ativo");
        assertEquals(ACTIVE, of(null, true, true, true));
        assertEquals(UNAVAILABLE, of(null, true, false, true), "sem rede ou com a central em falha");
        assertEquals(CONNECTING, of(CONNECTING, false, true, false));
        assertEquals(CHECKING, of(CHECKING, false, true, false));
        for (NexusLink step : NexusLink.values()) for (int i = 0; i < 8; i++)
            if (of(step, (i & 1) > 0, (i & 2) > 0, (i & 4) > 0) == ACTIVE) assertEquals(7, i);
    }
}
