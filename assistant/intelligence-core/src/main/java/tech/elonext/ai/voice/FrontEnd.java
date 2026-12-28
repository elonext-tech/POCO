package tech.elonext.ai.voice;

/**
 * Own digital front end applied after the platform effects (AEC/NS/AGC when the device offers them):
 * an adaptive noise floor and a speech-driven automatic gain control with a soft limiter.
 *
 * <p>Why: with a fixed gain a speaker one or two metres away arrives 20-30 dB below someone at the
 * phone, and the detector and recognizer were tuned on close speech. The gain here follows the level of
 * frames that look like speech (not the noise), rises slowly (about 3 dB/s) and falls fast, is capped so
 * the noise floor is not pumped above {@link #MAX_NOISE_AFTER_GAIN_DB}, and a limiter keeps peaks below
 * full scale. The state is reported to diagnostics so a "speak louder" problem can be traced to capture.
 */
public final class FrontEnd {
    public static final double TARGET_SPEECH_DB = -24.0;
    public static final double MAX_GAIN_DB = 30.0;
    public static final double MAX_NOISE_AFTER_GAIN_DB = -42.0;
    private static final double RISE_DB_PER_FRAME = 0.1;     // 32 ms frames: about 3 dB/s
    /** Until this voice is known (about two seconds of it) the gain rises quicker, or a first short order would end before it helps. */
    private static final double FIRST_RISE_DB_PER_FRAME = 0.5;
    private static final int KNOWN_AFTER_FRAMES = 60;
    private static final double FALL_DB_PER_FRAME = 1.5;
    private static final double SPEECH_OVER_NOISE_DB = 9.0;

    private double noiseDb = -70.0;
    private double speechDb = Double.NaN;
    private double gainDb;
    private boolean enabled = true;
    private long frames, limited;
    private int heardFrames;

    public FrontEnd(double initialGainDb) { gainDb = clampGain(initialGainDb); }

    public void setEnabled(boolean on) { enabled = on; }

    /**
     * Processes one frame in place and returns the frame level before gain (dBFS).
     * @param vadSpeech the detector's opinion for the previous frame, or null when unknown: speech
     *                  level is learned only from frames that are both loud enough and judged speech.
     */
    public double process(float[] frame, Boolean vadSpeech) {
        frames++;
        double db = Levels.rmsDb(frame);
        // Noise floor: minimum statistics, quick to fall, slow to rise (speech must not lift it).
        if (db < noiseDb) noiseDb = 0.7 * noiseDb + 0.3 * db;
        else noiseDb = Math.min(db, noiseDb + 0.05);
        boolean loud = db > noiseDb + SPEECH_OVER_NOISE_DB;
        // Quiet speech may not convince the detector yet (that is the problem being solved), so a frame
        // well above the noise counts even when the detector said no; a stationary loud noise is absorbed
        // by the rising floor within seconds.
        boolean speechLike = vadSpeech == null || vadSpeech || db > noiseDb + 15;
        if (loud && speechLike) heardFrames++;
        if (loud && speechLike) speechDb = Double.isNaN(speechDb) ? db : 0.9 * speechDb + 0.1 * db;
        if (!enabled) return db;
        if (!Double.isNaN(speechDb)) {
            double want = clampGain(TARGET_SPEECH_DB - speechDb);
            want = Math.min(want, MAX_NOISE_AFTER_GAIN_DB - noiseDb);   // do not amplify noise into "speech"
            want = Math.max(0, want);
            if (want > gainDb) gainDb = Math.min(want, gainDb + (heardFrames <= KNOWN_AFTER_FRAMES ? FIRST_RISE_DB_PER_FRAME : RISE_DB_PER_FRAME));
            else gainDb = Math.max(want, gainDb - FALL_DB_PER_FRAME);
        }
        double g = Levels.dbToGain(gainDb);
        boolean lim = false;
        for (int k = 0; k < frame.length; k++) {
            double v = frame[k] * g;
            double a = Math.abs(v);
            if (a > 0.9) { v = Math.signum(v) * (0.9 + 0.1 * Math.tanh((a - 0.9) / 0.1)); lim = true; }
            frame[k] = (float) v;
        }
        if (lim) limited++;
        return db;
    }

    /** Another microphone took over: what was learned about the last one does not describe it. */
    public void restart(double gain) { gainDb = clampGain(gain); noiseDb = -70.0; speechDb = Double.NaN; heardFrames = 0; }

    private static double clampGain(double g) { return Math.max(0, Math.min(MAX_GAIN_DB, g)); }

    public double noiseDb() { return noiseDb; }
    public double speechDb() { return speechDb; }
    public double gainDb() { return gainDb; }
    public long limitedFrames() { return limited; }
    public long frames() { return frames; }
}
