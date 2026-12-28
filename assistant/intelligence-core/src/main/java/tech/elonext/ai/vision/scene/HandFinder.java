package tech.elonext.ai.vision.scene;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.owner.MultiTensorModel;

/**
 * Hands with the two MediaPipe models of the OpenCV Zoo (Apache-2.0): the palm detector (192 × 192) finds and orients
 * each hand, the hand model (224 × 224) places 21 points. Pre and post-processing follow the Zoo's mp_palmdet.py and
 * mp_handpose.py. Nothing about whose hand it is.
 */
public final class HandFinder {
    private static final int PALM = 192, HAND = 224;
    private static final float[] ANCHORS = Landmarks.anchors(PALM, new int[] {8, 16}, new int[] {2, 6});
    private static final double PALM_SCORE = 0.5, HAND_SCORE = 0.8;

    private final MultiTensorModel palm, hand;

    public HandFinder(MultiTensorModel palm, MultiTensorModel hand) { this.palm = palm; this.hand = hand; }

    /** At most {@code max} hands, the clearest palm first. */
    public List<Hand> find(RgbImage img, int max) throws IOException {
        Landmarks.Boxed in = new Landmarks.Boxed(img, PALM);
        float[] t = new float[PALM * PALM * 3];
        for (int y = 0; y < in.small.height; y++) {
            for (int x = 0; x < in.small.width; x++) {
                int c = in.small.argb[y * in.small.width + x], o = ((y + in.top) * PALM + x + in.left) * 3;
                t[o] = (c >> 16 & 255) / 255f; t[o + 1] = (c >> 8 & 255) / 255f; t[o + 2] = (c & 255) / 255f;
            }
        }
        Tensor[] out = palm.run(new Tensor(t, 1, PALM, PALM, 3), "Identity", "Identity_1");
        List<Hand> hands = new ArrayList<>();
        for (Landmarks.Found f : Landmarks.decode(out[0].data, out[1].data, ANCHORS, 7, PALM, in, PALM_SCORE, max)) {
            Hand h = points(img, f);
            if (h != null) hands.add(h);
        }
        return hands;
    }

    private Hand points(RgbImage img, Landmarks.Found f) throws IOException {
        Landmarks.Cut cut = cut(f);
        if (cut == null) return null;
        Tensor[] out = hand.run(new Tensor(cut.pixels(img, HAND), 1, HAND, HAND, 3), "Identity", "Identity_1", "Identity_3");
        float score = out[1].data[0];
        if (score < HAND_SCORE) return null;
        float[] x = new float[Hand.POINTS], y = new float[Hand.POINTS];
        for (int i = 0; i < Hand.POINTS; i++) {
            double u = out[0].data[3 * i] / HAND, v = out[0].data[3 * i + 1] / HAND;
            x[i] = (float) cut.px(u, v); y[i] = (float) cut.py(u, v);
        }
        return new Hand(x, y, out[2].data, score);
    }

    /** The square around the hand: wrist → middle finger points up, moved 0.4 towards the fingers and three times the palm. */
    static Landmarks.Cut cut(Landmarks.Found f) {
        double dx = f.points[4] - f.points[0], dy = f.points[5] - f.points[1], n = Math.hypot(dx, dy);
        if (n < 2) return null;
        double ux = dx / n, uy = dy / n, cx = f.x + f.w / 2, cy = f.y + f.h / 2;
        double a0 = 1e9, a1 = -1e9, b0 = 1e9, b1 = -1e9;   // the palm points in the turned frame (right, down)
        for (int i = 0; i < 7; i++) {
            double px = f.points[2 * i] - cx, py = f.points[2 * i + 1] - cy, a = -uy * px + ux * py, b = -ux * px - uy * py;
            a0 = Math.min(a0, a); a1 = Math.max(a1, a); b0 = Math.min(b0, b); b1 = Math.max(b1, b);
        }
        double a = (a0 + a1) / 2, b = (b0 + b1) / 2 - 0.4 * (b1 - b0), side = 3 * Math.max(a1 - a0, b1 - b0);
        return new Landmarks.Cut(cx - uy * a - ux * b, cy + ux * a - uy * b, side, ux, uy);
    }
}
