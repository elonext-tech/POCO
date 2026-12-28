package tech.elonext.ai.governor;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Total memory as Android reports it (less than the box says), the heap per app and the cores: no brand anywhere. */
class DeviceTierTest {
    private static DeviceTier tier(int totalMb, int heap, int cores, boolean lowRam) {
        return DeviceTier.of(new DeviceSnapshot(totalMb, totalMb / 2, false, 0, 80, false, false, false, cores, 200), heap, lowRam, false);
    }

    @Test void eachClassOfPhoneGetsItsTier() {
        assertEquals(DeviceTier.LIGHT, tier(1900, 128, 8, true));      // 2 GB, Android Go
        assertEquals(DeviceTier.LIGHT, tier(2800, 256, 8, false));     // 3 GB
        assertEquals(DeviceTier.LIGHT, tier(3700, 256, 8, false));     // 4 GB
        assertEquals(DeviceTier.BALANCED, tier(5600, 256, 8, false));  // 6 GB
        assertEquals(DeviceTier.BALANCED, tier(7500, 256, 8, false));  // 8 GB
        assertEquals(DeviceTier.ADVANCED, tier(11300, 256, 8, false)); // 12 GB
        assertEquals(DeviceTier.ADVANCED, tier(15200, 512, 8, false)); // 16 GB
    }

    @Test void memoryAloneDoesNotDecide() {
        assertEquals(DeviceTier.LIGHT, tier(7500, 256, 4, false));
        assertEquals(DeviceTier.LIGHT, tier(5600, 128, 8, false));
        assertEquals(DeviceTier.BALANCED, tier(11300, 256, 6, false));
    }

    @Test void theOwnerChoosesAndGoesBack() {
        assertEquals(DeviceTier.LIGHT, DeviceTier.chosen("LIGHT", DeviceTier.ADVANCED));
        assertEquals(DeviceTier.ADVANCED, DeviceTier.chosen("", DeviceTier.ADVANCED));
        assertEquals(DeviceTier.BALANCED, DeviceTier.chosen("RECOVERY", DeviceTier.BALANCED));
        assertEquals(DeviceTier.RECOVERY, DeviceTier.chosen("ADVANCED", DeviceTier.RECOVERY));
    }

    @Test void theLightRecognizerComesFirstOnlyWhereTheFullOneDoesNotFit() {
        assertEquals(Arrays.asList("whisper", "parakeet"), DeviceTier.LIGHT.recognizers("parakeet", "whisper"));
        assertEquals(Arrays.asList("parakeet", "whisper"), DeviceTier.BALANCED.recognizers("parakeet", "whisper"));
        assertEquals(DeviceTier.RECOVERY, DeviceTier.of(new DeviceSnapshot(15000, 8000, false, 0, 80, false, false, false, 8, 200), 512, false, true));
    }
}
