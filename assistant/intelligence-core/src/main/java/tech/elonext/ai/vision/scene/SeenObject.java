package tech.elonext.ai.vision.scene;

/** One detected object: COCO class, score (0–1) and its box in picture pixels. Says what it is, never who. */
public final class SeenObject {
    public final int cls;
    public final float score, x, y, w, h;

    public SeenObject(int cls, float score, float x, float y, float w, float h) {
        this.cls = cls; this.score = score; this.x = x; this.y = y; this.w = w; this.h = h;
    }

    public float cx() { return x + w / 2; }

    public float cy() { return y + h / 2; }

    public double area() { return (double) w * h; }

    public double intersection(SeenObject o) {
        double iw = Math.min(x + w, o.x + o.w) - Math.max(x, o.x), ih = Math.min(y + h, o.y + o.h) - Math.max(y, o.y);
        return iw <= 0 || ih <= 0 ? 0 : iw * ih;
    }

    public double iou(SeenObject o) {
        double i = intersection(o);
        return i == 0 ? 0 : i / (area() + o.area() - i);
    }
}
