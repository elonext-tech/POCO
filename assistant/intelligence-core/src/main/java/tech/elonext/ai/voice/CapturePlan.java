package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The ways to open a microphone, best first. Android only promises 44.1 kHz on every phone: 16 kHz, what the recognizer
 * reads, and the source made for recognition may be refused, so the next pair is tried and the sound is converted here.
 * Nothing is chosen by maker: what this phone accepts decides.
 */
public final class CapturePlan {
    private CapturePlan() {}

    /** RECOGNITION: no gain or suppression tuned for calls; CALL: with the phone's echo canceller; PLAIN: always there. */
    public enum Source { RECOGNITION, CALL, PLAIN }

    public static final class Attempt {
        public final Source source; public final int rate;
        Attempt(Source s, int r) { source = s; rate = r; }
        @Override public String toString() { return source + "@" + rate; }
    }

    public static List<Attempt> attempts(boolean echoCancel) {
        List<Attempt> out = new ArrayList<>();
        Source first = echoCancel ? Source.CALL : Source.RECOGNITION;
        for (int rate : new int[] {16000, 48000, 44100}) { out.add(new Attempt(first, rate)); if (rate != 48000) out.add(new Attempt(Source.PLAIN, rate)); }
        return Collections.unmodifiableList(out);
    }

    /** A learned gain belongs to one microphone: a headset arrives much louder than the phone across the room. */
    public static String gainKey(boolean echoCancel, String microphone) {
        String base = echoCancel ? "voice_gain_call" : "voice_gain";
        return microphone == null || microphone.isEmpty() || microphone.equals("celular") ? base : base + "_" + microphone;
    }
}
