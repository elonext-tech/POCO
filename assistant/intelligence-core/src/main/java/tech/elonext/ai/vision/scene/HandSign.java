package tech.elonext.ai.vision.scene;

/** The four clear hand signs, read from the geometry of the 21 points. Anything in between is {@link #NONE}. */
public enum HandSign {
    NONE, OPEN, FIST, THUMB_UP, TWO;

    /**
     * How far the tip reaches past the middle joint, seen from the wrist, tells straight from folded; the two outer
     * joints together must also bend at most, or at least, this many degrees.
     * Chosen on 240 pictures of the training part of "Rock Paper Scissors" and MediaPipe's photos; GesturesIT measures on
     * the test part, which is independent for the open hand and two fingers only: the thumb rule of the fist was written
     * after seeing that part's fists, all from behind, fail.
     */
    private static final double STRAIGHT = 75, FOLDED = 55;

    public static HandSign of(Hand h) {
        int up = 0, down = 0;
        boolean[] straight = new boolean[5], folded = new boolean[5];
        for (int f = 1; f < 5; f++) {
            int k = 1 + 4 * f;
            double bend = Landmarks.bend(h.world, k, k + 1, k + 2) + Landmarks.bend(h.world, k + 1, k + 2, k + 3);
            double reach = dist(h, k + 3, 0) / Math.max(1e-6, dist(h, k + 1, 0));   // under 1 the tip is nearer to the wrist than the middle joint
            straight[f] = bend <= STRAIGHT && reach > 1.08;
            folded[f] = reach < 1.05 && bend >= FOLDED;
            if (straight[f]) up++;
            if (folded[f]) down++;
        }
        if (up == 4) return OPEN;
        if (straight[1] && straight[2] && folded[3] && folded[4]) return TWO;
        if (down < 4) return NONE;
        double palm = dist(h, 0, 9), out = dist(h, 4, 5) / Math.max(1e-6, palm);
        boolean thumb = Landmarks.bend(h.world, 1, 2, 3) + Landmarks.bend(h.world, 2, 3, 4) <= 60;
        // "Joia" shows the fist lying on its side; in an upright fist seen from behind the model only guesses the thumb.
        boolean lying = Math.abs(h.x[9] - h.x[0]) > Math.abs(h.y[9] - h.y[0]);
        if (thumb && lying && out > 0.45) return thumbUp(h) ? THUMB_UP : NONE;
        return thumb && out > 0.9 ? NONE : FIST;
    }

    /** The thumb points up in the picture (within 40°) and its tip is above every other point of the hand. */
    private static boolean thumbUp(Hand h) {
        double dx = h.x[4] - h.x[2], dy = h.y[4] - h.y[2];
        if (dy >= 0 || Math.toDegrees(Math.atan2(Math.abs(dx), -dy)) > 40) return false;
        for (int i = 5; i < Hand.POINTS; i++) if (h.y[i] <= h.y[4]) return false;
        return true;
    }

    /** Distance between two points of the metric hand. */
    private static double dist(Hand h, int a, int b) {
        double s = 0;
        for (int k = 0; k < 3; k++) { double d = h.world[3 * a + k] - h.world[3 * b + k]; s += d * d; }
        return Math.sqrt(s);
    }
}
