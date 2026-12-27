package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.Body;
import tech.elonext.ai.vision.scene.BodyFinder;
import tech.elonext.ai.vision.scene.Posture;

/**
 * Presence and rough posture with the real person and pose models on the host (x86, not the phone). Photos: 96 drawn from
 * COCO val2017 with one large person, posture marked by eye by the author of the test (S standing, T sitting, U legs not
 * visible so nothing should be claimed; a digit is how many arms are up), the unclear ones left out. TUNE chose the
 * angles, TEST only measures. A small set: it says the geometry works, not how often it will be right on the phone.
 */
class BodyIT {
    static final String TUNE = "551439T 99810U 63965U 158956U 365642T 562243U 135604S 485844S 50326S1 130599S 17899U 565853S 170191S 481386S 477689U 544519U 118367U 546976U 227491T 54654S 449909U 193348U 183675T";
    static final String TEST = "67534U 8532U 18770U 527427T 101068S 400794U 248400U 64462S 481413S 557916T 350002T 25096U 330818U 73153S 337055T 334417U 198489S 286523U 503755U 370375S 297353S 170099U 394940U 456662S 60899S2 474095T 563281S 147415U 564091T 489339U 580294U 351823S 20992U 386912U 203639S 398905U 433980U 119911S 154425S1 398237S 92091S 222118U 246436U 199055S 437205U";

    static void measure(BodyFinder f, String name, String marks) throws IOException {
        File dir = SeeFiles.images("body");
        int[][] right = new int[3][4];   // [S T U][right, wrong, not said, nobody found]
        int armsRight = 0, armsAll = 0, armsFalse = 0, n = 0;
        double ms = 0;
        StringBuilder wrong = new StringBuilder();
        for (String m : marks.split(" ")) {
            String id = m.replaceAll("[STU].*", ""), what = m.replaceAll("^[0-9]+", "");
            int k = "STU".indexOf(what.charAt(0)), arms = what.length() > 1 ? what.charAt(1) - '0' : 0;
            RgbImage img = SeeFiles.load(new File(dir, String.format("%012d.jpg", Integer.parseInt(id))));
            long t = System.nanoTime();
            List<Body> l = f.find(img, 1);
            ms += (System.nanoTime() - t) / 1e6; n++;
            if (l.isEmpty()) { right[k][3]++; if (arms > 0) armsAll++; continue; }
            Posture p = Posture.of(l.get(0));
            int r = p.stance == Posture.Stance.UNKNOWN ? k == 2 ? 0 : 2 : p.stance.ordinal() == k ? 0 : 1;
            right[k][r]++;
            if (r == 1) wrong.append(' ').append(m).append('→').append(p.stance);
            if (arms > 0) { armsAll++; if (p.armsUp == arms) armsRight++; } else if (p.armsUp > 0) armsFalse++;
        }
        System.out.printf(Locale.ROOT, "BodyIT %s, %d fotos (certo/errado/não disse/ninguém): em pé %d/%d/%d/%d; sentado %d/%d/%d/%d; pernas fora %d/%d/-/%d; braços levantados %d de %d, falso %d; %.1f ms/quadro no host x86, 2 threads; errados:%s%n",
            name, n, right[0][0], right[0][1], right[0][2], right[0][3], right[1][0], right[1][1], right[1][2], right[1][3], right[2][0], right[2][1], right[2][3], armsRight, armsAll, armsFalse, ms / n, wrong);
        assertTrue(right[0][1] + right[1][1] <= (right[0][0] + right[1][0]) / 3, "em pé trocado com sentado: " + wrong);
    }

    @Test void postureOnPhotos() throws IOException {
        double before = SeeFiles.rssMb();
        try (OnnxSession person = OnnxSession.open(SeeFiles.model("person.onnx"), 2, false); OnnxSession pose = OnnxSession.open(SeeFiles.model("pose.onnx"), 2, false)) {
            BodyFinder f = new BodyFinder(person, pose);
            measure(f, "ajuste", TUNE);
            measure(f, "medição", TEST);
            System.out.printf(Locale.ROOT, "BodyIT memória ≈ %.0f MB%n", SeeFiles.rssMb() - before);
            assertEquals(0, f.find(SeeFiles.load(new File(SeeFiles.images("misc"), "a_burger.jpg")), 1).size(), "ninguém na foto do lanche");
        }
    }
}
