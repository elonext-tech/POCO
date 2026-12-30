package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.Personality;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceMannerTest {
    @Test void everyPersonalitySoundsNaturalForAPhoneVoiceAndDeepAsTitan() {
        for (Personality.Profile p : Personality.Profile.values()) {
            VoiceManner x = VoiceManner.of(p);
            assertTrue(x.pitch >= VoiceManner.LOW && x.pitch < 1 && x.pace >= VoiceManner.LOW && x.pace <= VoiceManner.HIGH, p.toString());
        }
        assertTrue(VoiceManner.of(Personality.Profile.GAMER).pace > VoiceManner.of(Personality.Profile.AFFECTION).pace);
    }

    @Test void onlyTheEngineOfTitanIsTitan() {
        assertTrue(Titan.in("supertonic-3-compacto"));
        assertEquals(5, Titan.speaker("supertonic-3-int8"));
        for (String other : new String[] {null, "", "piper-pt-br-cadu-medium", "kokoro-82m-int8-v1.0"}) assertFalse(Titan.in(other), other);
    }

    private static VoiceChoice.Voice v(String name, String country, int quality, boolean network, boolean installed) { return new VoiceChoice.Voice(name, "pt", country, quality, network, installed); }

    @Test void theBestVoiceOfThePhoneComesFirstAndTheNetworkLast() {
        List<VoiceChoice.Voice> all = List.of(v("pt-pt", "PT", 500, false, true), v("br-b", "BR", 300, false, true), v("br-net", "BR", 500, true, true), v("br-a", "BR", 300, false, true), v("br-hd", "BR", 400, false, true), v("br-falta", "BR", 500, false, false));
        assertEquals(List.of("br-hd", "br-a", "br-b", "pt-pt"), VoiceChoice.ranked(all, false).stream().map(x -> x.name).collect(Collectors.toList()));
        assertEquals("br-net", VoiceChoice.ranked(all, true).get(4).name);
        assertEquals("br-hd", VoiceChoice.pick(all).name);
        assertFalse(VoiceChoice.onlyNetwork(all));
        assertTrue(VoiceChoice.onlyNetwork(List.of(v("br-net", "BR", 500, true, true))));
    }
}
