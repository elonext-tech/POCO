package tech.elonext.ai.design;

/**
 * The movement of the original character at the size of an icon: small pictures made once from the official 3D model
 * (tools/ghost/quadros.mjs), so the capsule over other apps opens neither the model nor OpenGL. Which picture to draw is a
 * matter of time and, for the two states with sound, of the measured level. The numbers are the ones of the script.
 */
public enum GhostClip {
    IDLE(32, 1, 3200), LISTENING(16, 5, 1600), THINKING(48, 1, 2400), SPEAKING(16, 5, 1600), EXECUTING(32, 1, 1600),
    SUCCESS(24, 1, 1200), WARNING(27, 1, 1350), ERROR(27, 1, 1350), SILENT(32, 1, 3200);

    /** Side of a picture in pixels, and pictures per row of a sheet. */
    public static final int SIDE = 96, COLUMNS = 8;

    public final int frames, levels, ms;
    GhostClip(int frames, int levels, int ms) { this.frames = frames; this.levels = levels; this.ms = ms; }

    public static GhostClip of(RobotState s) { return valueOf(s.clip()); }
    public String file() { return "elonext/ghost/ghost_" + name().toLowerCase(java.util.Locale.ROOT) + ".webp"; }
    public int rows() { return (frames * levels + COLUMNS - 1) / COLUMNS; }
    public boolean once() { return this == SUCCESS || this == WARNING || this == ERROR; }
    /** Milliseconds until the next picture. */
    public int step() { return ms / frames; }

    /** The picture of a moment. An outcome plays once and keeps its last picture. */
    public int frame(long elapsed, float level) {
        long n = Math.max(0, elapsed) * frames / ms;
        int f = (int) (once() ? Math.min(n, frames - 1) : n % frames);
        float l = level > 0 ? Math.min(1, level) : 0;   // NaN is silence too
        return f + frames * Math.round(l * (levels - 1));
    }

    /** A chosen moment for when nothing may move: eyes open, sign visible. */
    public int still() { return Math.round(frames * .37f); }

    public static final int BREATH = 3200, AWAKE = 30_000, PAUSE = 6400;

    /**
     * At rest the character breathes: without a pause just after something happened, then one breath now and then, so a
     * phone left alone draws almost nothing. 0..1, where 0 is standing still.
     */
    public static float breath(long resting) {
        long at = inBreath(resting);
        return at < 0 ? 0 : (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * at / BREATH));
    }

    /** Milliseconds until the resting character has to be drawn again. */
    public static long nextBreath(long resting) {
        long at = inBreath(resting);
        return at >= 0 ? BREATH / IDLE.frames : -at;
    }

    /** Where in the breath, or minus what is left of the pause. */
    private static long inBreath(long resting) {
        long t = Math.max(0, resting), awake = AWAKE / BREATH * BREATH;
        if (t < awake) return t % BREATH;
        return (t - awake) % (PAUSE + BREATH) - PAUSE;
    }
}
