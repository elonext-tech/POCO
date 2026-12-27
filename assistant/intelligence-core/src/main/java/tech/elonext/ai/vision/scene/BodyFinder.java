package tech.elonext.ai.vision.scene;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.owner.MultiTensorModel;

/**
 * Body points with the two MediaPipe models of the OpenCV Zoo (Apache-2.0): the person detector (224 × 224) gives the
 * middle of the hips and the size and turn of the body, the pose model (256 × 256) places the points. Pre and
 * post-processing follow the Zoo's mp_persondet.py and mp_pose.py, with MediaPipe's own 1.25 margin around the body.
 */
public final class BodyFinder {
    private static final int PERSON = 224, POSE = 256;
    private static final float[] ANCHORS = Landmarks.anchors(PERSON, new int[] {8, 16, 32}, new int[] {2, 2, 6});
    private static final double PERSON_SCORE = 0.5, POSE_SCORE = 0.5;

    private final MultiTensorModel person, pose;

    public BodyFinder(MultiTensorModel person, MultiTensorModel pose) { this.person = person; this.pose = pose; }

    /** At most {@code max} bodies, the clearest first. */
    public List<Body> find(RgbImage img, int max) throws IOException {
        Landmarks.Boxed in = new Landmarks.Boxed(img, PERSON);
        int plane = PERSON * PERSON;
        float[] t = new float[3 * plane];   // the Zoo pads with 0 after scaling to −1…1, so the border is mid grey
        for (int y = 0; y < in.small.height; y++) {
            for (int x = 0; x < in.small.width; x++) {
                int c = in.small.argb[y * in.small.width + x], o = (y + in.top) * PERSON + x + in.left;
                t[o] = (c >> 16 & 255) / 127.5f - 1; t[plane + o] = (c >> 8 & 255) / 127.5f - 1; t[2 * plane + o] = (c & 255) / 127.5f - 1;
            }
        }
        Tensor[] out = person.run(new Tensor(t, 1, 3, PERSON, PERSON), "Identity:0", "Identity_1:0");
        List<Body> l = new ArrayList<>();
        for (Landmarks.Found f : Landmarks.decode(out[0].data, out[1].data, ANCHORS, 4, PERSON, in, PERSON_SCORE, max)) {
            Body b = points(img, f);
            if (b != null) l.add(b);
        }
        return l;
    }

    private Body points(RgbImage img, Landmarks.Found f) throws IOException {
        double dx = f.points[2] - f.points[0], dy = f.points[3] - f.points[1], n = Math.hypot(dx, dy);
        if (n < 4) return null;
        Landmarks.Cut cut = new Landmarks.Cut(f.points[0], f.points[1], 2 * 1.25 * n, dx / n, dy / n);
        Tensor[] out = pose.run(new Tensor(cut.pixels(img, POSE), 1, POSE, POSE, 3), "Identity", "Identity_1", "Identity_4");
        float score = out[1].data[0];
        if (score < POSE_SCORE) return null;
        float[] p = out[0].data, x = new float[Body.POINTS], y = new float[Body.POINTS], seen = new float[Body.POINTS];
        for (int i = 0; i < Body.POINTS; i++) {
            double u = p[5 * i] / POSE, v = p[5 * i + 1] / POSE;
            x[i] = (float) cut.px(u, v); y[i] = (float) cut.py(u, v);
            seen[i] = (float) Math.min(sigmoid(p[5 * i + 3]), sigmoid(p[5 * i + 4]));
        }
        return new Body(x, y, java.util.Arrays.copyOf(out[2].data, 3 * Body.POINTS), seen, score);
    }

    private static double sigmoid(float v) { return 1 / (1 + Math.exp(-v)); }
}
