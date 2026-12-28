package tech.elonext.ai.vision.scene;

/** The 33 body points of one person (MediaPipe order): picture pixels, metric 3-D points and how visible each one is. */
public final class Body {
    public static final int POINTS = 33;
    static final int NOSE = 0, SHOULDER = 11, ELBOW = 13, WRIST = 15, HIP = 23, KNEE = 25, ANKLE = 27;   // left side; the right one is next to it

    public final float[] x, y;
    /** 3-D points (metres, x y z) in the cut's own turn: only angles between them are used. */
    public final float[] world;
    /** 0–1: in the picture and not hidden. */
    public final float[] visible;
    public final float score;

    public Body(float[] x, float[] y, float[] world, float[] visible, float score) { this.x = x; this.y = y; this.world = world; this.visible = visible; this.score = score; }

    boolean sees(int point) { return visible[point] >= 0.6f; }

    float midX(int left) { return (x[left] + x[left + 1]) / 2; }

    float midY(int left) { return (y[left] + y[left + 1]) / 2; }

    /** Shoulders to hips, in pixels: the scale of this body in the picture. */
    double torso() { return Math.hypot(midX(SHOULDER) - midX(HIP), midY(SHOULDER) - midY(HIP)); }
}
