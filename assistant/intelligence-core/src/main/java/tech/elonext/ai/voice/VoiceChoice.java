package tech.elonext.ai.voice;

import java.util.List;

/** Picks the phone's voice for Portuguese. Only a voice that works on the device: an answer is not sent to a server to be read. */
public final class VoiceChoice {
    public static final class Voice {
        public final String name, language, country;
        public final int quality; public final boolean network, installed;
        public Voice(String name, String language, String country, int quality, boolean network, boolean installed) {
            this.name = name; this.language = language; this.country = country; this.quality = quality; this.network = network; this.installed = installed;
        }
    }

    private VoiceChoice() {}

    /** Brazilian before other Portuguese, then the best quality, then the name (stable); null when none is on the device. */
    public static Voice pick(List<Voice> voices) {
        Voice best = null;
        for (Voice v : voices) {
            if (v.network || !v.installed || !portuguese(v)) continue;
            if (best == null || rank(v) > rank(best) || rank(v) == rank(best) && v.name.compareTo(best.name) < 0) best = v;
        }
        return best;
    }

    private static boolean portuguese(Voice v) { return "pt".equalsIgnoreCase(v.language) || "por".equalsIgnoreCase(v.language); }
    private static int rank(Voice v) { return ("BR".equalsIgnoreCase(v.country) || "BRA".equalsIgnoreCase(v.country) ? 10_000 : 0) + v.quality; }
}
