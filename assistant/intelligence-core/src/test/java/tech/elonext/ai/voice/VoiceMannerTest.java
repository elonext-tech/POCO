package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.Personality;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceMannerTest {
    @Test void eachProfileSoundsDifferentAndNaturalForAPhoneVoice() {
        Set<String> seen = new HashSet<>();
        for (VoiceProfile v : VoiceProfile.values()) {
            VoiceManner m = VoiceManner.of(v, Personality.Profile.SIGNATURE);
            seen.add(m.pitch + "/" + m.pace);
            for (Personality.Profile p : Personality.Profile.values()) {
                VoiceManner x = VoiceManner.of(v, p);
                assertTrue(x.pitch >= VoiceManner.LOW && x.pitch <= VoiceManner.HIGH && x.pace >= VoiceManner.LOW && x.pace <= VoiceManner.HIGH, v + " " + p);
            }
        }
        assertEquals(VoiceProfile.values().length, seen.size());
        assertTrue(VoiceManner.of(VoiceProfile.TITAN, Personality.Profile.SIGNATURE).pitch < VoiceManner.of(VoiceProfile.NOVA, Personality.Profile.SIGNATURE).pitch);
        assertTrue(VoiceManner.of(VoiceProfile.NOVA, Personality.Profile.GAMER).pace > VoiceManner.of(VoiceProfile.NOVA, Personality.Profile.AFFECTION).pace);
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
