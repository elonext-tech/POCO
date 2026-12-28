package tech.elonext.ai.governor;

import java.util.Arrays;
import java.util.List;

/**
 * What this phone can hold, from what Android reports about it (never from its brand or name): which models are offered
 * and which recognizer comes first. It is where the choice starts; {@link ResourceGovernor} still measures the free memory,
 * the heat and the battery before anything loads, and the owner may pick another tier and go back to automatic.
 */
public enum DeviceTier {
    LIGHT("leve", "lite", "Comandos, voz leve e respostas curtas. A voz leve ocupa menos memória e erra mais: se o celular aguentar, escolha Equilibrado."),
    BALANCED("equilibrado", "pro", "Voz completa e conversa sem internet."),
    ADVANCED("avançado", "ultra", "Modelos maiores quando houver memória livre."),
    /** The app closed by itself too often: nothing heavy opens until it runs well again. */
    RECOVERY("recuperação segura", "lite", "O aplicativo fechou sozinho várias vezes. As partes pesadas esperam.");

    public final String label, does;
    /** The largest pack recommended by itself; the others stay available by hand. */
    public final String largestPack;
    DeviceTier(String label, String largestPack, String does) { this.label = label; this.largestPack = largestPack; this.does = does; }

    /** What is left for the assistant once Android and the other apps have their share. */
    public static int effectiveMb(DeviceSnapshot d) { return Math.max(0, d.totalRamMb - ResourceGovernor.reserveMb(d.totalRamMb)); }

    /** The full recognizer beside a small language model; and, for ADVANCED, beside a 4B one with room to spare. */
    static final int BALANCED_MB = 3000, ADVANCED_MB = 7500, SMALL_HEAP_MB = 160;

    public static DeviceTier of(DeviceSnapshot d, int memoryClassMb, boolean lowRamDevice, boolean safeMode) {
        if (safeMode) return RECOVERY;
        int mb = effectiveMb(d);
        boolean few = d.cores > 0 && d.cores <= 4, smallHeap = memoryClassMb > 0 && memoryClassMb < SMALL_HEAP_MB;
        if (lowRamDevice || smallHeap || few || mb < BALANCED_MB) return LIGHT;
        return mb < ADVANCED_MB || d.cores > 0 && d.cores < 8 ? BALANCED : ADVANCED;
    }

    /** The owner's own choice, or null for automatic. Recovery is never chosen by hand and always wins. */
    public static DeviceTier chosen(String saved, DeviceTier automatic) {
        if (automatic == RECOVERY) return RECOVERY;
        for (DeviceTier t : values()) if (t != RECOVERY && t.name().equals(saved)) return t;
        return automatic;
    }

    /** Recognizers by preference: whichever is installed first in the list is used, so nobody loses what already works. */
    public List<String> recognizers(String full, String light) {
        return this == LIGHT || this == RECOVERY ? Arrays.asList(light, full) : Arrays.asList(full, light);
    }
}
