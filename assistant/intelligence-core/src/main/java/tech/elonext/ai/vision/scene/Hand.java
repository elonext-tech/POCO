package tech.elonext.ai.vision.scene;

/** The 21 points of one hand: x, y in picture pixels and the model's metric 3-D points. Order: wrist, thumb 1–4, index 5–8, middle 9–12, ring 13–16, little 17–20. */
public final class Hand {
    public static final int POINTS = 21;

    public final float[] x, y;
    /** 3-D points (metres, x y z), turned with the cut: only angles between them are used. */
    public final float[] world;
    /** The hand model's own confidence that there is a hand in the cut. */
    public final float score;

    public Hand(float[] x, float[] y, float[] world, float score) { this.x = x; this.y = y; this.world = world; this.score = score; }

    /** Longest side of the box around the points, in pixels. */
    public double size() {
        float x0 = x[0], x1 = x[0], y0 = y[0], y1 = y[0];
        for (int i = 1; i < POINTS; i++) { x0 = Math.min(x0, x[i]); x1 = Math.max(x1, x[i]); y0 = Math.min(y0, y[i]); y1 = Math.max(y1, y[i]); }
        return Math.max(x1 - x0, y1 - y0);
    }
}
