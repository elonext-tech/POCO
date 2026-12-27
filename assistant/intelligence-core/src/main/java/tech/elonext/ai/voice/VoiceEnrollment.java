package tech.elonext.ai.voice;

import java.util.*;

/**
 * Voice enrollment from one continuous recording (etapa 51).
 *
 * <p>Root cause of the failing enrollment (0.6.0 and earlier): each of four 4-second phrases kept only the frames
 * 10 dB above the 20th percentile of its own levels. Someone who talks through the whole window has no pauses, so the
 * 20th percentile is already speech, almost nothing is 10 dB above it, and the phrase was refused as "voz
 * insuficiente"; one refused phrase threw the whole enrollment away. See {@code VoiceEnrollmentTest}.
 *
 * <p>Now: the recording starts with {@link #LEAD_MS} of quiet that measures the room; the owner then speaks naturally
 * once. Frames 6 dB above the room (and above -55 dBFS) are voice. The quality is checked with a reason for each
 * problem; the voice is high-passed (DC and rumble out) and brought to -20 dBFS; overlapping 3-second windows give
 * several embeddings of the same take, and windows that do not agree with the rest mean another voice or noise.
 */
public final class VoiceEnrollment {
    private VoiceEnrollment() {}

    public static final int RATE = SpeechEngines.SAMPLE_RATE;
    public static final int LEAD_MS = 700, FRAME = 320;                    // 20 ms frames
    public static final int MIN_VOICED_MS = 4000, WINDOW_MS = 3000, HOP_MS = 1500, RECORD_SECONDS = 11;
    public static final double MAX_NOISE_DB = -38, MIN_SPEECH_DB = -45, MIN_SNR_DB = 12, MAX_CLIPPED = 0.005;
    static final double TARGET_DB = -20, MAX_GAIN_DB = 24, VOICE_OVER_ROOM_DB = 6, VOICE_FLOOR_DB = -55;

    /** Measured quality of a take and, when it is not good enough, exactly why. */
    public static final class Quality {
        public final boolean ok; public final String problem;
        public final double noiseDb, speechDb, snrDb, clipped; public final int voicedMs;
        Quality(boolean ok, String problem, double noiseDb, double speechDb, double snrDb, double clipped, int voicedMs) {
            this.ok = ok; this.problem = problem; this.noiseDb = noiseDb; this.speechDb = speechDb; this.snrDb = snrDb; this.clipped = clipped; this.voicedMs = voicedMs;
        }
        @Override public String toString() {
            return String.format(Locale.ROOT, "ruído %.0f dBFS, voz %.0f dBFS, SNR %.0f dB, %d ms de fala, %.2f%% saturado%s",
                noiseDb, speechDb, snrDb, voicedMs, clipped * 100, ok ? "" : " — " + problem);
        }
    }

    /** Checks one recording (lead-in included). */
    public static Quality check(float[] pcm) {
        int lead = RATE * LEAD_MS / 1000;
        if (pcm == null || pcm.length < lead + RATE) return new Quality(false, "A gravação ficou curta demais. Grave de novo e fale até o fim da contagem.", Levels.FLOOR_DB, Levels.FLOOR_DB, 0, 0, 0);
        double[] db = frames(pcm);
        double room = room(db);
        double keep = Math.max(VOICE_FLOOR_DB, room + VOICE_OVER_ROOM_DB);
        List<Double> voiced = new ArrayList<>();
        int overRoom = 0;   // frames clearly above the room even when under the voice floor: a voice that arrives too low
        for (int i = lead / FRAME; i < db.length; i++) { if (db[i] > keep) voiced.add(db[i]); if (db[i] > room + VOICE_OVER_ROOM_DB) overRoom++; }
        int voicedMs = voiced.size() * FRAME * 1000 / RATE;
        Collections.sort(voiced);
        double speech = voiced.isEmpty() ? Levels.FLOOR_DB : voiced.get(voiced.size() / 2);
        double snr = speech - room;
        double clipped = (double) Levels.clipped(pcm) / pcm.length;
        String problem = null;
        if (room > MAX_NOISE_DB)
            problem = String.format(Locale.ROOT, "Há ruído alto no ambiente (%.0f dBFS antes de você falar). Vá para um lugar mais silencioso e grave de novo.", room);
        else if (clipped > MAX_CLIPPED)
            problem = "O áudio saturou (voz alta demais ou o aparelho muito perto da boca). Afaste um pouco e grave de novo.";
        else if (voicedMs < MIN_VOICED_MS && overRoom * FRAME * 1000 / RATE >= MIN_VOICED_MS)
            problem = "Sua voz chegou baixa demais para separar do silêncio. Fale um pouco mais perto do aparelho e grave de novo.";
        else if (voicedMs < MIN_VOICED_MS)
            problem = String.format(Locale.ROOT, "Ouvi só %.1f s de fala; preciso de pelo menos %d s. Grave de novo e fale naturalmente até o fim da contagem.", voicedMs / 1000.0, MIN_VOICED_MS / 1000);
        else if (speech < MIN_SPEECH_DB)
            problem = String.format(Locale.ROOT, "Sua voz chegou baixa (%.0f dBFS). Fale um pouco mais perto do aparelho e grave de novo.", speech);
        else if (snr < MIN_SNR_DB)
            problem = String.format(Locale.ROOT, "A voz ficou só %.0f dB acima do ruído. Grave de novo num lugar mais silencioso.", snr);
        return new Quality(problem == null, problem, room, speech, snr, clipped, voicedMs);
    }

    /** The voice of the take, high-passed and brought to -20 dBFS (gain limited to +24 dB). */
    public static float[] prepare(float[] pcm) {
        float[] x = highPass(pcm);
        double[] db = frames(x);
        double keep = Math.max(VOICE_FLOOR_DB, room(db) + VOICE_OVER_ROOM_DB);
        int lead = RATE * LEAD_MS / 1000 / FRAME;
        float[] o = new float[x.length]; int len = 0;
        for (int i = lead; i < db.length; i++) if (db[i] > keep) { System.arraycopy(x, i * FRAME, o, len, FRAME); len += FRAME; }
        float[] v = Arrays.copyOf(o, len);
        double gain = Levels.dbToGain(Math.min(MAX_GAIN_DB, TARGET_DB - Levels.rmsDb(v)));
        for (int i = 0; i < v.length; i++) v[i] = (float) Math.max(-1, Math.min(1, v[i] * gain));
        return v;
    }

    /** Overlapping windows of the prepared voice; at least three when there are 4 s of voice. */
    public static List<float[]> windows(float[] voice) {
        int w = RATE * WINDOW_MS / 1000, hop = RATE * HOP_MS / 1000;
        List<float[]> out = new ArrayList<>();
        for (int s = 0; s + w <= voice.length; s += hop) out.add(Arrays.copyOfRange(voice, s, s + w));
        if (out.size() < 3 && voice.length >= RATE * MIN_VOICED_MS / 1000) {   // 4–6 s: three evenly spaced windows
            out.clear();
            int step = (voice.length - w) / 2;
            for (int k = 0; k < 3; k++) out.add(Arrays.copyOfRange(voice, k * step, k * step + w));
        }
        return out;
    }

    /** Outcome of one enrollment attempt: the quality, and the profile when everything passed. */
    public static final class Result {
        public final Quality quality; public final SpeakerGate.Enrollment enrollment; public final String problem;
        Result(Quality q, SpeakerGate.Enrollment e, String p) { quality = q; enrollment = e; problem = p; }
        public boolean ok() { return enrollment != null; }
    }

    /** Checks, prepares, embeds every window and enrolls; refuses with a reason when the take is not good enough. */
    public static Result enroll(float[] pcm, SpeechEngines.SpeakerEmbedder embedder, double threshold, String model) {
        Quality q = check(pcm);
        if (!q.ok) return new Result(q, null, q.problem);
        List<float[]> emb = new ArrayList<>();
        for (float[] w : windows(prepare(pcm))) emb.add(embedder.embed(w, RATE));
        if (emb.size() < 3) return new Result(q, null, "Não consegui separar fala suficiente da gravação. Grave de novo falando sem pausas longas.");
        SpeakerGate.Enrollment e = SpeakerGate.enroll(emb, threshold, model);
        // Every pair of windows of one voice agrees. More than a third of the pairs under the threshold (or a third of
        // the windows far from the rest) means two voices, or noise that dominated parts of the take.
        int pairs = 0, apart = 0;
        for (int i = 0; i < emb.size(); i++)
            for (int j = i + 1; j < emb.size(); j++) { pairs++; if (SpeakerGate.cosine(emb.get(i), emb.get(j)) < threshold) apart++; }
        if (e.weak.size() * 3 > emb.size() || apart * 3 > pairs)
            return new Result(q, null, "Partes da gravação não parecem a mesma voz (outra pessoa falando, TV ou ruído). Grave de novo sozinho, num lugar mais silencioso.");
        return new Result(q, e, null);
    }

    // ---- internals ----

    static double[] frames(float[] x) {
        int n = x.length / FRAME;
        double[] db = new double[n];
        for (int i = 0; i < n; i++) db[i] = Levels.rmsDb(x, i * FRAME, FRAME);
        return db;
    }

    /** The room: the quieter of the lead-in median and the 10th percentile of the whole take. */
    static double room(double[] db) {
        int lead = Math.max(1, Math.min(db.length, RATE * LEAD_MS / 1000 / FRAME));
        double[] l = Arrays.copyOf(db, lead);
        Arrays.sort(l);
        double[] all = db.clone();
        Arrays.sort(all);
        return Math.min(l[l.length / 2], all[(int) (all.length * 0.1)]);
    }

    /** First-order high-pass at about 80 Hz: removes DC offset and rumble before the speaker model. */
    static float[] highPass(float[] x) {
        double a = Math.exp(-2 * Math.PI * 80.0 / RATE), prevIn = 0, prevOut = 0;
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            double out = a * (prevOut + x[i] - prevIn);
            prevIn = x[i]; prevOut = out; y[i] = (float) out;
        }
        return y;
    }
}
