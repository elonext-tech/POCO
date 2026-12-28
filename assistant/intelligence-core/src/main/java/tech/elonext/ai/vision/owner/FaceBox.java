package tech.elonext.ai.vision.owner;

/**
 * One detected face in picture pixels: the box, the detector's confidence and its five landmarks in YuNet's order
 * (the person's right eye, left eye, nose tip, right and left mouth corners; "right" is on the left of a picture
 * taken from the front). Nothing here says who the face belongs to.
 */
public final class FaceBox {
    public final float x, y, w, h, score;
    /** x0, y0, x1, y1, … for the five landmarks. */
    public final float[] landmarks;

    public FaceBox(float x, float y, float w, float h, float score, float[] landmarks) {
        if (landmarks.length != 10) throw new IllegalArgumentException("são 5 pontos (10 valores)");
        this.x = x; this.y = y; this.w = w; this.h = h; this.score = score; this.landmarks = landmarks;
    }

    public float minSide() { return Math.min(w, h); }

    /** The same face in another scale of the picture (detections on a resized copy come back with 1/scale). */
    FaceBox scaled(double f) {
        float[] k = new float[10];
        for (int i = 0; i < 10; i++) k[i] = (float) (landmarks[i] * f);
        return new FaceBox((float) (x * f), (float) (y * f), (float) (w * f), (float) (h * f), score, k);
    }

    /** Intersection over union of the two boxes. */
    double iou(FaceBox o) {
        double ix = Math.max(0, Math.min(x + w, o.x + o.w) - Math.max(x, o.x));
        double iy = Math.max(0, Math.min(y + h, o.y + o.h) - Math.max(y, o.y));
        double inter = ix * iy, union = (double) w * h + (double) o.w * o.h - inter;
        return union <= 0 ? 0 : inter / union;
    }

    /**
     * How far the head is turned sideways, from the landmarks: the nose's offset from the middle of the eyes in units
     * of the distance between the eyes. About 0 facing the camera, ±0.5 clearly turned.
     */
    public double yaw() {
        double eyes = Math.hypot(landmarks[2] - landmarks[0], landmarks[3] - landmarks[1]);
        if (eyes < 1e-3) return Double.POSITIVE_INFINITY;
        return (landmarks[4] - (landmarks[0] + landmarks[2]) / 2.0) / eyes;
    }
}
