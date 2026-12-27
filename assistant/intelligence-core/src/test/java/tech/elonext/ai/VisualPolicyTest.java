package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.DeviceSnapshot;
import static tech.elonext.ai.governor.VisualPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

class VisualPolicyTest {
    static DeviceSnapshot snap(int avail, boolean low, int thermal, int battery, boolean charging, boolean save, boolean game) {
        return new DeviceSnapshot(8192, avail, low, thermal, battery, charging, save, game, 8);
    }
    final DeviceSnapshot calm = snap(4000, false, 0, 80, false, false, false);

    @Test void calmDeviceGetsFullEffectsAndTheOwnersMotionSettingAlwaysWins() {
        assertEquals(Effects.FULL, choose(calm, false, false));
        assertEquals(Effects.STILL, choose(calm, true, false), "acessibilidade: sem animação");
        assertEquals("animações desligadas no Android", why(calm, true, false));
    }

    @Test void pressureFirstReducesThenStopsTheEffects() {
        assertEquals(Effects.REDUCED, choose(calm, false, true), "gerando");
        assertEquals(Effects.REDUCED, choose(snap(4000, false, 2, 80, false, false, false), false, false), "térmico moderado");
        assertEquals(Effects.REDUCED, choose(snap(4000, false, 0, 10, false, false, false), false, false), "bateria baixa");
        assertEquals(Effects.FULL, choose(snap(4000, false, 0, 10, true, false, false), false, false), "bateria baixa carregando");
        assertEquals(Effects.REDUCED, choose(snap(1000, false, 0, 80, false, false, false), false, false), "RAM < 15 %");
        assertEquals(Effects.STILL, choose(snap(4000, false, 0, 80, false, false, true), false, false), "jogo");
        assertEquals(Effects.STILL, choose(snap(4000, false, 3, 80, false, false, false), false, false), "quente");
        assertEquals(Effects.STILL, choose(snap(4000, false, 0, 80, false, true, false), false, false), "economia");
        assertEquals(Effects.STILL, choose(snap(4000, true, 0, 80, false, false, false), false, false), "memória baixa");
        assertEquals(Effects.REDUCED, choose(null, false, false), "desconhecido");
        assertEquals("jogo em primeiro plano", why(snap(4000, false, 3, 80, false, false, true), false, false));
    }
}
