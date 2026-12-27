package tech.elonext.ai.vision.scene;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where things are, from the boxes alone: the side of the picture, what is nearer, how two objects stand to each other
 * and what changed between two looks. One picture has no depth, so distance is only an estimate from the size a kind of
 * object usually has, and it is always worded as one.
 */
public final class Spatial {
    private Spatial() {}

    public enum Relation { LEFT_OF, RIGHT_OF, ABOVE, BELOW, ON, UNDER, OVERLAPS }

    /** Usual longest side in centimetres, by COCO class: rough everyday sizes, only to compare two distances. */
    private static final int[] SIZE_CM = {170, 170, 430, 200, 3500, 1100, 2500, 700, 700, 90, 80, 75, 130, 150, 25, 45, 70, 220, 120, 230, 500, 200, 230, 450, 45, 100, 35, 45, 65,
        27, 170, 150, 22, 80, 85, 25, 80, 200, 68, 25, 20, 12, 19, 22, 17, 17, 18, 8, 15, 8, 20, 18, 18, 30, 9, 25, 90, 190, 50, 200, 140, 70, 100, 35, 11, 18, 44, 15, 50, 60, 30, 60,
        170, 23, 30, 25, 18, 30, 25, 18};
    /** Two estimated distances closer than this ratio are called the same. */
    static final double SAME_DISTANCE = 1.4;

    /** "à esquerda", "no centro", "em cima, à direita"… from the box centre, on the picture as the owner sees it. */
    public static String place(SeenObject o, int width, int height) {
        double fx = o.cx() / width, fy = o.cy() / height;
        String h = fx < 0.36 ? "à esquerda" : fx > 0.64 ? "à direita" : "", v = fy < 0.3 ? "em cima" : fy > 0.7 ? "embaixo" : "";
        if (h.isEmpty() && v.isEmpty()) return "no centro";
        return h.isEmpty() ? v + ", no meio" : v.isEmpty() ? h : v + ", " + h;
    }

    /** Relative distance (no unit): usual size over size in the picture. Only the comparison of two means something. */
    static double distance(SeenObject o) { return SIZE_CM[o.cls] / Math.max(1.0, Math.max(o.w, o.h)); }

    /** Negative when {@code a} seems nearer than {@code b}, positive when farther, 0 when it cannot be told. */
    public static int nearer(SeenObject a, SeenObject b) {
        double r = distance(b) / distance(a);
        return r >= SAME_DISTANCE ? -1 : r <= 1 / SAME_DISTANCE ? 1 : 0;
    }

    /** How {@code a} stands to {@code b} in the picture. */
    public static Relation relation(SeenObject a, SeenObject b) {
        double ox = Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x);   // shared width; negative is the gap
        double dx = a.cx() - b.cx(), dy = a.cy() - b.cy();
        if (ox > 0.5 * Math.min(a.w, b.w)) {
            if (rests(a, b)) return Relation.ON;
            if (rests(b, a)) return Relation.UNDER;
        }
        if (a.intersection(b) > 0.5 * Math.min(a.area(), b.area())) return Relation.OVERLAPS;
        // Compared by the free space on each axis, so a wide table under a cup is "below" and not "to the side".
        double gapX = Math.abs(dx) / ((a.w + b.w) / 2), gapY = Math.abs(dy) / ((a.h + b.h) / 2);
        if (gapX >= gapY) return dx < 0 ? Relation.LEFT_OF : Relation.RIGHT_OF;
        return dy < 0 ? Relation.ABOVE : Relation.BELOW;
    }

    /** Classes other things are put on: table, bench, chair, sofa, bed. */
    private static boolean surface(int cls) { return cls == 60 || cls == 13 || cls == 56 || cls == 57 || cls == 59; }

    /** {@code a} seems to rest on {@code b}: b is a surface and a's foot is inside b while a's top is above b's middle. */
    private static boolean rests(SeenObject a, SeenObject b) {
        float foot = a.y + a.h;
        return surface(b.cls) && !surface(a.cls) && foot > b.y && foot < b.y + b.h * 0.95f && a.y < b.cy() && a.area() < b.area() * 1.2;
    }

    static String words(Relation r) {
        switch (r) {
            case LEFT_OF: return "à esquerda de";
            case RIGHT_OF: return "à direita de";
            case ABOVE: return "acima de";
            case BELOW: return "abaixo de";
            case ON: return "em cima de";
            case UNDER: return "embaixo de";
            default: return "junto de";
        }
    }

    /** What is different between two looks of the same place. */
    public static final class Change {
        /** class → how many more (positive) or fewer (negative). */
        public final Map<Integer, Integer> counts = new TreeMap<>();
        /** Objects that changed place: {before, now}. */
        public final List<SeenObject[]> moved = new ArrayList<>();

        public boolean none() { return counts.isEmpty() && moved.isEmpty(); }
    }

    /**
     * Compares two scenes. An object counts as new or gone only when it was clearly seen on one side and not even doubtful
     * on the other. The hand holding the phone shakes, so the shift common to the matched objects is discounted before
     * something is called moved.
     */
    public static Change change(Scene before, Scene now) {
        Change c = new Change();
        List<SeenObject[]> pairs = new ArrayList<>();
        for (int cls = 0; cls < ObjectNames.count(); cls++) {
            List<Scene.Item> a = before.of(cls), b = now.of(cls);
            if (a.isEmpty() && b.isEmpty()) continue;
            int sureA = before.sure(cls), sureB = now.sure(cls);
            if (sureB > a.size()) c.counts.put(cls, sureB - a.size());
            else if (sureA > b.size()) c.counts.put(cls, b.size() - sureA);
            else if (a.size() == 1 && b.size() == 1 && sureA == 1 && sureB == 1) pairs.add(new SeenObject[] {a.get(0).box, b.get(0).box});
        }
        double[] dx = new double[pairs.size()], dy = new double[pairs.size()];
        for (int i = 0; i < dx.length; i++) { dx[i] = shiftX(pairs.get(i), before, now); dy[i] = shiftY(pairs.get(i), before, now); }
        // With fewer than three objects there is no telling the camera's own movement from the object's.
        if (dx.length < 3) return c;
        double mx = median(dx), my = median(dy);
        for (int i = 0; i < dx.length; i++) if (Math.hypot(dx[i] - mx, dy[i] - my) > 0.15) c.moved.add(pairs.get(i));
        return c;
    }

    private static double shiftX(SeenObject[] p, Scene a, Scene b) { return p[1].cx() / b.width - p[0].cx() / a.width; }

    private static double shiftY(SeenObject[] p, Scene a, Scene b) { return p[1].cy() / b.height - p[0].cy() / a.height; }

    private static double median(double[] v) {
        double[] s = v.clone();
        java.util.Arrays.sort(s);
        return s[s.length / 2];
    }

    /** Items from the nearest to the farthest, by the estimate of {@link #distance}. */
    static List<Scene.Item> byDistance(List<Scene.Item> items) {
        List<Scene.Item> l = new ArrayList<>(items);
        Collections.sort(l, (a, b) -> Double.compare(distance(a.box), distance(b.box)));
        return l;
    }
}
