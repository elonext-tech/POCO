package tech.elonext.ai.voice;

import tech.elonext.ai.context.Personality;

/**
 * How the phone's own voice sounds as each profile and personality: a little deeper or higher, a little slower or faster.
 * Small steps on purpose: far from 1 the voices of Android sound artificial. It multiplies the speed the owner chose.
 */
public final class VoiceManner {
    static final float LOW = 0.80f, HIGH = 1.20f;
    public final float pitch, pace;
    private VoiceManner(float pitch, float pace) { this.pitch = keep(pitch); this.pace = keep(pace); }
    private static float keep(float v) { return Math.round(Math.max(LOW, Math.min(HIGH, v)) * 100) / 100f; }

    public static final VoiceManner PLAIN = new VoiceManner(1, 1);

    public static VoiceManner of(VoiceProfile voice, Personality.Profile manner) {
        float pitch, pace;
        switch (voice) {
            case TITAN: pitch = 0.90f; pace = 1.00f; break;
            case ATLAS: pitch = 0.84f; pace = 0.95f; break;
            case LUNA: pitch = 1.04f; pace = 0.94f; break;
            default: pitch = 1.08f; pace = 1.00f;     // NOVA
        }
        switch (manner) {
            case EXECUTIVE: pace *= 1.03f; pitch *= 0.98f; break;
            case GAMER: pace *= 1.08f; pitch *= 1.02f; break;
            case HUMOR: pace *= 1.04f; pitch *= 1.03f; break;
            case AFFECTION: pace *= 0.95f; pitch *= 1.02f; break;
            case COMPANION: pace *= 0.98f; break;
            case MINIMAL: pace *= 1.05f; break;
            default: break;
        }
        return new VoiceManner(pitch, pace);
    }
}
