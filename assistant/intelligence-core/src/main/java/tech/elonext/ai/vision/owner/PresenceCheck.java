package tech.elonext.ai.vision.owner;

import java.util.Random;

/**
 * Tells a head in front of the camera from a flat picture of it (module 54): one look straight ahead and one to each
 * side, in an order drawn each time. Turning a real head moves the nose tip against the eyes and the mouth; a photo or
 * a still picture on another screen, however it is tilted, moves all five points together, which an affine map
 * explains. What is left over after that map, in units of the distance between the eyes, separates the two.
 *
 * <p>It is a hint, not a lock: a video of the owner turning in the drawn order or a mask can pass, and nothing is
 * allowed because of it (critical confirmations use Android's BiometricPrompt). {@link #MIN_RELIEF} comes from a
 * geometric simulation (docs/VISION_ENGINE.md), not from people in front of the phone.
 */
public final class PresenceCheck {
    /** Turn each side needs, in {@link FaceBox#yaw()} units, relative to the straight look. */
    public static final double MIN_TURN = 0.12;
    public static final double MIN_RELIEF = 0.10;
    static final int TRIES = 3;

    public enum Result { NEXT, AGAIN, LIVE, FLAT, UNSURE, NOT_OWNER }
    public static final class Step {
        public final Result result; public final String message;
        Step(Result r, String m) { result = r; message = m; }
        public boolean over() { return result != Result.NEXT && result != Result.AGAIN; }
    }

    private final int firstSide;
    private final float[][] marks = new float[3][];
    private double straight;
    private int at, tries;

    public PresenceCheck(Random order) { firstSide = order.nextBoolean() ? 1 : -1; }

    /** What to ask now. In a picture that is not mirrored, the person's left is at the right: yaw grows. */
    public String prompt() {
        if (at == 0) return "Olhe para a câmera.";
        return "Agora vire um pouco o rosto para a sua " + (side() > 0 ? "esquerda" : "direita") + ".";
    }

    private int side() { return at == 1 ? firstSide : -firstSide; }

    /** One picture, already compared with the enrolled owner. */
    public Step offer(OwnerMatcher.Verdict verdict, FaceBox face) {
        if (at > 2) throw new IllegalStateException("verificação encerrada");
        if (verdict == OwnerMatcher.Verdict.NOT_ENROLLED || verdict == OwnerMatcher.Verdict.MODEL_CHANGED) return end(Result.UNSURE, verdict.message);
        if (verdict == OwnerMatcher.Verdict.NOT_OWNER && at == 0) return end(Result.NOT_OWNER, verdict.message);
        if (verdict != OwnerMatcher.Verdict.OWNER || face == null) return again(verdict == OwnerMatcher.Verdict.NOT_OWNER ? "Vire um pouco menos." : verdict.message);
        double yaw = face.yaw();
        if (at == 0) {
            if (Math.abs(yaw) > 0.2) return again("Olhe direto para a câmera.");
            straight = yaw;
        } else if ((yaw - straight) * side() < MIN_TURN) return again("Vire um pouco mais.");
        marks[at++] = face.landmarks.clone();
        tries = 0;
        if (at < 3) return new Step(Result.NEXT, prompt());
        return relief(marks[1], marks[2]) >= MIN_RELIEF ? end(Result.LIVE, "Reconheci você, e seu rosto se move como um rosto de verdade.")
            : end(Result.FLAT, "O rosto parece uma foto ou uma imagem parada. Não confirmo a presença.");
    }

    private Step again(String why) {
        return ++tries >= TRIES ? end(Result.UNSURE, "Não consegui confirmar sua presença agora.") : new Step(Result.AGAIN, why);
    }

    private Step end(Result r, String m) { at = 3; return new Step(r, m); }

    /**
     * Root mean square of what the best affine map from one set of five points to the other leaves, over the distance
     * between the eyes in the second. Near zero when the points moved as a plane does.
     */
    static double relief(float[] a, float[] b) {
        double[][] n = new double[3][3];
        double[] rx = new double[3], ry = new double[3];
        double cx = 0, cy = 0;
        for (int i = 0; i < 5; i++) { cx += a[2 * i] / 5; cy += a[2 * i + 1] / 5; }
        double scale = Math.hypot(a[2] - a[0], a[3] - a[1]);
        for (int i = 0; i < 5; i++) {
            double[] p = {(a[2 * i] - cx) / scale, (a[2 * i + 1] - cy) / scale, 1};
            for (int r = 0; r < 3; r++) { for (int c = 0; c < 3; c++) n[r][c] += p[r] * p[c]; rx[r] += p[r] * b[2 * i]; ry[r] += p[r] * b[2 * i + 1]; }
        }
        double[] mx = solve(n, rx), my = solve(n, ry);
        double sum = 0;
        for (int i = 0; i < 5; i++) {
            double x = (a[2 * i] - cx) / scale, y = (a[2 * i + 1] - cy) / scale;
            sum += Math.pow(mx[0] * x + mx[1] * y + mx[2] - b[2 * i], 2) + Math.pow(my[0] * x + my[1] * y + my[2] - b[2 * i + 1], 2);
        }
        double eyes = Math.hypot(b[2] - b[0], b[3] - b[1]);
        return eyes < 1e-3 ? 0 : Math.sqrt(sum / 5) / eyes;
    }

    /** Cramer's rule for the 3×3 normal equations; five distinct face points never make it singular. */
    private static double[] solve(double[][] m, double[] r) {
        double d = det(m);
        if (Math.abs(d) < 1e-12) return new double[3];
        double[] out = new double[3];
        for (int k = 0; k < 3; k++) {
            double[][] t = new double[3][];
            for (int i = 0; i < 3; i++) { t[i] = m[i].clone(); t[i][k] = r[i]; }
            out[k] = det(t) / d;
        }
        return out;
    }

    private static double det(double[][] m) {
        return m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
    }
}
