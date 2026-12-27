package tech.elonext.ai.voice;

import tech.elonext.ai.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Microphone calibration in two short takes: a few seconds of room noise, then a sentence spoken at the
 * owner's usual distance and loudness. From those the front end gets its starting gain and the voice
 * detector its threshold, and the owner gets plain warnings (microphone covered, clipping, noisy room)
 * instead of having to speak loud and close.
 */
public final class Calibration {
    public final double noiseDb, speechDb, snrDb, initialGainDb;
    public final float startThreshold;
    public final List<String> warnings;

    private Calibration(double noiseDb, double speechDb, double initialGainDb, float startThreshold, List<String> warnings) {
        this.noiseDb = noiseDb; this.speechDb = speechDb; this.snrDb = speechDb - noiseDb;
        this.initialGainDb = initialGainDb; this.startThreshold = startThreshold; this.warnings = warnings;
    }

    /** Level of the loudest 30% of 32 ms frames: the speech, not the gaps between words. */
    static double activeLevelDb(float[] pcm, int frame) {
        int n = pcm.length / frame;
        if (n == 0) return Levels.FLOOR_DB;
        double[] db = new double[n];
        for (int i = 0; i < n; i++) db[i] = Levels.rmsDb(pcm, i * frame, frame);
        java.util.Arrays.sort(db);
        double s = 0; int c = 0;
        for (int i = (int) (n * 0.7); i < n; i++) { s += Levels.dbToGain(db[i]) * Levels.dbToGain(db[i]); c++; }
        return c == 0 ? Levels.FLOOR_DB : 10 * Math.log10(s / c);
    }

    static double medianLevelDb(float[] pcm, int frame) {
        int n = pcm.length / frame;
        if (n == 0) return Levels.FLOOR_DB;
        double[] db = new double[n];
        for (int i = 0; i < n; i++) db[i] = Levels.rmsDb(pcm, i * frame, frame);
        java.util.Arrays.sort(db);
        return db[n / 2];
    }

    public static Calibration measure(float[] noise, float[] speech) {
        int frame = 512;
        double nDb = medianLevelDb(noise, frame);
        double sDb = activeLevelDb(speech, frame);
        List<String> w = new ArrayList<>();
        if (Levels.clipped(speech) > speech.length / 1000) w.add("clipping: a voz saturou; afaste um pouco o aparelho");
        if (sDb < -50) w.add("voz muito baixa: o microfone pode estar coberto ou distante demais");
        double snr = sDb - nDb;
        if (snr < 10) w.add(String.format(Locale.ROOT, "ambiente ruidoso: a voz está só %.0f dB acima do ruído", snr));
        double gain = Math.max(0, Math.min(FrontEnd.MAX_GAIN_DB, FrontEnd.TARGET_SPEECH_DB - sDb));
        gain = Math.min(gain, Math.max(0, FrontEnd.MAX_NOISE_AFTER_GAIN_DB - nDb));
        // Low SNR: demand more certainty before opening a turn, so noise does not start one.
        float thr = snr < 10 ? 0.6f : snr < 20 ? 0.5f : 0.45f;
        return new Calibration(nDb, sDb, gain, thr, w);
    }

    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("noiseDb", round(noiseDb)); m.put("speechDb", round(speechDb)); m.put("snrDb", round(snrDb));
        m.put("initialGainDb", round(initialGainDb)); m.put("startThreshold", (double) startThreshold);
        m.put("warnings", new ArrayList<Object>(warnings));
        return Json.write(m);
    }

    public static Calibration fromJson(String json) {
        Map<String, Object> m = Json.object(json);
        return new Calibration(Json.dbl(m, "noiseDb", -70), Json.dbl(m, "speechDb", -30), Json.dbl(m, "initialGainDb", 0),
                (float) Json.dbl(m, "startThreshold", 0.5), Json.strings(m, "warnings"));
    }

    private static double round(double v) { return Math.round(v * 10) / 10.0; }
}
