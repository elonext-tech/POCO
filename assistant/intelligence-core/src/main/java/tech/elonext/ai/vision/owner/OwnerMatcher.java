package tech.elonext.ai.vision.owner;

/**
 * The only question this answers: is the single face in the picture the enrolled owner? Two answers about a person
 * (owner, not the owner) and a few about the picture (no face, more than one, poor quality). It never names anyone.
 *
 * <p>Decision: the mean of the cosines between the probe and each enrolled sample, against SFace's published cosine
 * threshold 0.363 (OpenCV Zoo, models/face_recognition_sface/sface.py, the threshold used for its LFW accuracy). The
 * threshold applies to pairwise cosines, so the decision averages pairwise cosines instead of comparing with the
 * normalized mean (whose cosines run higher for everybody). It is not tuned here: no blind set was used. The published
 * operating point (fp32, one pair, LFW) does not carry over by itself to the int8 model, the mean of five cosines and a
 * phone's front camera: the false acceptance there is still to be measured on the device.
 */
public final class OwnerMatcher {
    private OwnerMatcher() {}

    public static final double SFACE_COSINE = 0.363;

    public enum Verdict {
        OWNER("Reconheci você."),
        NOT_OWNER("Não reconheço como o dono."),
        NO_FACE("Não vejo um rosto de frente para confirmar."),
        MULTIPLE_FACES("Vejo mais de um rosto; assim eu não confirmo."),
        POOR_QUALITY("Não deu para confirmar."),
        NOT_ENROLLED("Seu rosto não está cadastrado. Se quiser, cadastre em Central › Identidade e memória › Meu rosto."),
        MODEL_CHANGED("O modelo de rosto mudou; cadastre seu rosto de novo em Central › Identidade e memória › Meu rosto.");

        public final String message;

        Verdict(String message) { this.message = message; }
    }

    public static final class Result {
        public final Verdict verdict;
        /** Mean pairwise cosine, or NaN when no comparison was made. */
        public final double score;
        public final String message;

        Result(Verdict verdict, double score, String message) { this.verdict = verdict; this.score = score; this.message = message; }
    }

    public static Result verify(OwnerProfile profile, String modelId, OwnerFace.Observation o) {
        if (profile == null) return new Result(Verdict.NOT_ENROLLED, Double.NaN, Verdict.NOT_ENROLLED.message);
        if (!profile.modelId.equals(modelId)) return new Result(Verdict.MODEL_CHANGED, Double.NaN, Verdict.MODEL_CHANGED.message);
        switch (o.issue) {
            case NO_FACE: return new Result(Verdict.NO_FACE, Double.NaN, Verdict.NO_FACE.message);
            case MULTIPLE_FACES: return new Result(Verdict.MULTIPLE_FACES, Double.NaN, Verdict.MULTIPLE_FACES.message);
            case OK: break;
            default: return new Result(Verdict.POOR_QUALITY, Double.NaN, o.issue.message + " " + Verdict.POOR_QUALITY.message);
        }
        float[] e = o.embedding();
        if (e == null || o.faces.size() != 1) return new Result(Verdict.MULTIPLE_FACES, Double.NaN, Verdict.MULTIPLE_FACES.message);
        if (e.length != profile.dim()) return new Result(Verdict.MODEL_CHANGED, Double.NaN, Verdict.MODEL_CHANGED.message);
        double s = score(profile, e);
        Verdict v = s >= SFACE_COSINE ? Verdict.OWNER : Verdict.NOT_OWNER;
        return new Result(v, s, v.message);
    }

    /** Mean cosine between the probe and every enrolled sample. */
    public static double score(OwnerProfile profile, float[] probe) {
        double sum = 0;
        float[][] s = profile.rawSamples();
        for (float[] x : s) sum += cosine(probe, x);
        return sum / s.length;
    }

    public static double cosine(float[] a, float[] b) {
        if (a.length != b.length) throw new IllegalArgumentException("vetores de tamanhos diferentes");
        double d = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : d / Math.sqrt(na * nb);
    }

    /** A unit-length copy (the zero vector stays zero). */
    public static float[] normalized(float[] v) {
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        float[] out = new float[v.length];
        if (n == 0) return out;
        for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / n);
        return out;
    }
}
