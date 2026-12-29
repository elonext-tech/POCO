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

    /** The first of {@link #ranked}; null when no voice is on the device. */
    public static Voice pick(List<Voice> voices) { List<Voice> l = ranked(voices, false); return l.isEmpty() ? null : l.get(0); }

    /**
     * Every voice that can answer, the best first: the ones on the device before any other, Brazilian before other
     * Portuguese, then the best quality, then the name (stable). {@code network}: the owner allowed the ones that send the
     * text of the answer to their maker; they come last.
     */
    public static List<Voice> ranked(List<Voice> voices, boolean network) {
        List<Voice> l = new java.util.ArrayList<>();
        for (Voice v : voices) if (portuguese(v) && v.installed && (network || !v.network)) l.add(v);
        l.sort((a, b) -> a.network != b.network ? (a.network ? 1 : -1) : rank(a) != rank(b) ? rank(b) - rank(a) : a.name.compareTo(b.name));
        return l;
    }

    /** Portuguese exists here only through the network: the owner has to allow it or bring a voice to the device. */
    public static boolean onlyNetwork(List<Voice> voices) { return ranked(voices, false).isEmpty() && !ranked(voices, true).isEmpty(); }

    private static boolean portuguese(Voice v) { return "pt".equalsIgnoreCase(v.language) || "por".equalsIgnoreCase(v.language); }
    private static int rank(Voice v) { return ("BR".equalsIgnoreCase(v.country) || "BRA".equalsIgnoreCase(v.country) ? 10_000 : 0) + v.quality; }
}
