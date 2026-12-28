package tech.elonext.ai.vision.scene;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What one picture showed, ready for questions: the detections worth mentioning, split by how sure they are. The two
 * limits come from {@code ObjectsIT} on 300 pictures of COCO val2017 (host): from {@link #SURE} up 84–97 % of the
 * detections were right, between {@link #MAYBE} and it 41–71 %, below it about one in four, so those are dropped.
 */
public final class Scene {
    public static final double SURE = 0.65, MAYBE = 0.35;
    /** Two classes on practically the same box are one object the detector could not decide about. */
    private static final double SAME = 0.75;

    /** One object, with the second name when the detector hesitated between two. */
    public static final class Item {
        public final SeenObject box;
        /** The other class seen on the same box, or -1. */
        public final int other;

        Item(SeenObject box, int other) { this.box = box; this.other = other; }

        public boolean sure() { return box.score >= SURE && other < 0; }

        boolean is(int cls) { return box.cls == cls || other == cls; }
    }

    public final int width, height;
    public final List<Item> items;

    /** @param mirrored front camera: left and right are turned to match the preview the owner is looking at */
    public Scene(List<SeenObject> found, int width, int height, boolean mirrored) {
        this.width = width; this.height = height;
        List<SeenObject> sorted = new ArrayList<>(found);
        Collections.sort(sorted, (a, b) -> Float.compare(b.score, a.score));
        List<Item> out = new ArrayList<>();
        for (SeenObject o : sorted) {
            if (o.score < MAYBE) break;
            SeenObject b = mirrored ? new SeenObject(o.cls, o.score, width - o.x - o.w, o.y, o.w, o.h) : o;
            boolean merged = false;
            for (int i = 0; i < out.size() && !merged; i++) {
                Item k = out.get(i);
                if (k.box.cls != b.cls && k.box.iou(b) > SAME) {
                    // Only a real hesitation is told: a much weaker second name is dropped.
                    if (k.other < 0 && k.box.score - b.score < 0.2) out.set(i, new Item(k.box, b.cls));
                    merged = true;
                }
            }
            if (!merged) out.add(new Item(b, -1));
        }
        items = Collections.unmodifiableList(out);
    }

    public List<Item> of(int cls) {
        List<Item> l = new ArrayList<>();
        for (Item i : items) if (i.is(cls)) l.add(i);
        return l;
    }

    int sure(int cls) {
        int n = 0;
        for (Item i : items) if (i.box.cls == cls && i.sure()) n++;
        return n;
    }

    /** How much of the picture an object takes, 0–1. */
    double share(SeenObject o) { return o.area() / ((double) width * height); }
}
