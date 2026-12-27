package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Yuv;
import tech.elonext.ai.vision.scene.*;
import tech.elonext.neural.api.Risk;

/** Modules 59 and 60: signs that count only when held, posture from geometry and the pace of the live camera. */
class GestureBodyTest {
    @Test void aSignCountsOnlyWhenHeldAndOnlyOnce() {
        GestureControl g = new GestureControl();
        assertNull(g.see(HandSign.OPEN, 0), "desligado não ouve gesto");
        g.start();
        assertNull(g.see(HandSign.OPEN, 1000));
        assertTrue(g.pending());
        assertNull(g.see(HandSign.OPEN, 1400));
        assertEquals(GestureControl.Command.PAUSE, g.see(HandSign.OPEN, 1800));
        for (long t = 2200; t < 6000; t += 400) assertNull(g.see(HandSign.OPEN, t), "mão ainda aberta não repete");
        assertNull(g.see(HandSign.NONE, 6000)); assertNull(g.see(HandSign.NONE, 6400));
        assertNull(g.see(HandSign.OPEN, 6800)); assertNull(g.see(HandSign.OPEN, 7200));
        assertEquals(GestureControl.Command.PAUSE, g.see(HandSign.OPEN, 7600));
        g.stop();
        for (long t = 8000; t < 10000; t += 300) assertNull(g.see(HandSign.FIST, t));
    }

    @Test void flickersAndSlowLooksDoNotCount() {
        GestureControl g = new GestureControl();
        g.start();
        HandSign[] seen = {HandSign.FIST, HandSign.FIST, HandSign.NONE, HandSign.FIST, HandSign.FIST, HandSign.TWO, HandSign.FIST, HandSign.FIST};
        for (int i = 0; i < seen.length; i++) assertNull(g.see(seen[i], i * 400L));
        g.start();
        assertNull(g.see(HandSign.TWO, 0)); assertNull(g.see(HandSign.TWO, 100)); assertNull(g.see(HandSign.TWO, 200), "três olhadas rápidas demais");
        assertEquals(GestureControl.Command.INTERRUPT, g.see(HandSign.TWO, 700));
        g.start();
        for (int i = 0; i < 5; i++) assertNull(g.see(HandSign.THUMB_UP, i * 3000L), "olhadas distantes não somam");
    }

    @Test void noSignAuthorizesAnythingSensitive() {
        for (GestureControl.Command c : GestureControl.Command.values()) for (Risk r : Risk.values())
            assertEquals(c == GestureControl.Command.CONTINUE && (r == Risk.READ_ONLY || r == Risk.REVERSIBLE), GestureControl.mayConfirm(c, r), c + " " + r);
    }

    /** A flat hand built finger by finger: {@code curl} degrees at each joint, the hand upright unless lying. */
    static Hand hand(double[] curl, double thumb, boolean lying) {
        float[] x = new float[21], y = new float[21], w = new float[63];
        double[] bx = {0, -0.03, -0.01, 0.01, 0.03};
        double[][] p = new double[21][3];
        p[1] = new double[] {-0.02, -0.02, 0};
        for (int k = 0; k < 3; k++) { double a = Math.toRadians(90 + thumb); p[2 + k] = new double[] {p[1 + k][0] + 0.03 * Math.cos(a), p[1 + k][1] - 0.03 * Math.sin(a), 0}; }
        for (int f = 1; f < 5; f++) {
            int b = 1 + 4 * f;
            p[b] = new double[] {bx[f], -0.09, 0};
            double a = 0;
            for (int k = 1; k < 4; k++) { a += Math.toRadians(curl[f - 1]); p[b + k] = new double[] {bx[f], p[b + k - 1][1] - 0.03 * Math.cos(a), p[b + k - 1][2] + 0.03 * Math.sin(a)}; }
        }
        for (int i = 0; i < 21; i++) {
            // Lying: the whole hand a quarter turn, so a thumb that pointed to its side points up.
            double px = lying ? -p[i][1] : p[i][0], py = lying ? p[i][0] : p[i][1];
            w[3 * i] = (float) px; w[3 * i + 1] = (float) py; w[3 * i + 2] = (float) p[i][2];
            x[i] = (float) (300 + 1000 * px); y[i] = (float) (300 + 1000 * py);
        }
        return new Hand(x, y, w, 1);
    }

    @Test void signsFromGeometry() {
        double[] open = {0, 0, 0, 0}, closed = {90, 90, 90, 90};
        assertEquals(HandSign.OPEN, HandSign.of(hand(open, 40, false)));
        assertEquals(HandSign.OPEN, HandSign.of(hand(open, 40, true)));
        assertEquals(HandSign.FIST, HandSign.of(hand(closed, 0, false)));
        assertEquals(HandSign.TWO, HandSign.of(hand(new double[] {0, 0, 90, 90}, 0, false)));
        assertEquals(HandSign.THUMB_UP, HandSign.of(hand(closed, 90, true)));
        assertEquals(HandSign.NONE, HandSign.of(hand(new double[] {0, 90, 90, 90}, 0, false)), "apontar não é um dos gestos");
    }

    /** A person seen from the side: the thighs and shins turn by the given degrees from hanging straight down. */
    static Body body(double thigh, double shin, boolean arms, float legs, double scale, double dx) {
        double[][] p = new double[33][2];
        double a = Math.toRadians(thigh), b = Math.toRadians(shin);
        p[0] = new double[] {0, -0.75};
        for (int s = 0; s < 2; s++) {
            p[11 + s] = new double[] {0, -0.5}; p[13 + s] = new double[] {0.05, arms ? -0.75 : -0.25}; p[15 + s] = new double[] {0.05, arms ? -1 : 0};
            p[23 + s] = new double[] {0, 0};
            p[25 + s] = new double[] {0.4 * Math.sin(a), 0.4 * Math.cos(a)};
            p[27 + s] = new double[] {p[25 + s][0] + 0.4 * Math.sin(b), p[25 + s][1] + 0.4 * Math.cos(b)};
        }
        float[] x = new float[33], y = new float[33], w = new float[99], v = new float[33];
        Arrays.fill(v, 1);
        for (int i = 25; i < 33; i++) v[i] = legs;
        for (int i = 0; i < 33; i++) { x[i] = (float) (400 + dx + p[i][0] * scale); y[i] = (float) (400 + p[i][1] * scale); w[3 * i] = (float) p[i][0]; w[3 * i + 1] = (float) p[i][1]; }
        return new Body(x, y, w, v, 1);
    }

    @Test void postureAndMovement() {
        assertEquals(Posture.Stance.STANDING, Posture.of(body(0, 0, false, 1, 200, 0)).stance);
        assertEquals(Posture.Stance.SITTING, Posture.of(body(85, 0, false, 1, 200, 0)).stance);
        assertEquals(Posture.Stance.UNKNOWN, Posture.of(body(0, 0, false, 0.1f, 200, 0)).stance, "pernas fora da imagem");
        assertEquals(2, Posture.of(body(0, 0, true, 1, 200, 0)).armsUp);
        Body still = body(0, 0, false, 1, 200, 0);
        assertEquals(Posture.Movement.STILL, Posture.movement(still, body(0, 0, false, 1, 202, 4)));
        assertEquals(Posture.Movement.MOVING, Posture.movement(still, body(0, 0, false, 1, 200, 60)));
        assertEquals(Posture.Movement.NEARER, Posture.movement(still, body(0, 0, false, 1, 300, 0)));
        assertEquals("Sim, você parece estar em pé.", Posture.answer(Collections.singletonList(still), SceneQuestion.parse("estou em pe?").word));
        assertEquals("Não, você parece estar em pé.", Posture.answer(Collections.singletonList(still), "estou sentada"));
        assertEquals("Só vejo da cintura para cima, então não sei se você está em pé ou sentado.", Posture.answer(Collections.singletonList(body(0, 0, false, 0.1f, 200, 0)), null));
        assertEquals("Não estou vendo ninguém de corpo inteiro na imagem.", Posture.answer(Collections.emptyList(), null));
    }

    static DeviceSnapshot device(int thermal, boolean game, boolean low, int battery) { return new DeviceSnapshot(7680, 3000, low, thermal, battery, false, false, game, 8); }

    @Test void theLiveCameraRestsAndStops() {
        DeviceSnapshot fine = device(0, false, false, 80);
        assertNull(LivePace.blocked(fine));
        assertNotNull(LivePace.blocked(device(3, false, false, 80))); assertNotNull(LivePace.blocked(device(0, true, false, 80)));
        assertNotNull(LivePace.blocked(device(0, false, true, 80))); assertNotNull(LivePace.blocked(device(0, false, false, 9)));
        LivePace p = new LivePace();
        long first = p.next(50, false, false, false, fine), last = first;
        for (int i = 0; i < 20; i++) last = p.next(50, false, false, false, fine);
        assertTrue(first < last && last == LivePace.IDLE_MS, first + " → " + last);
        assertEquals(LivePace.MIN_MS, p.next(50, true, true, false, fine), "gesto em andamento: olha mais cedo");
        assertTrue(p.next(600, true, false, false, fine) >= 1800, "aparelho lento descansa três vezes o que gastou");
        assertTrue(p.next(50, false, false, false, device(2, false, false, 80)) >= LivePace.WARM_MS);
        assertTrue(p.next(50, true, false, true, fine) > p.next(50, true, false, false, fine));
    }

    @Test void cameraPicturesBecomeRgb() {
        // 2×2, interleaved chroma with a padded row: a red picture in full-range BT.601 is Y 76, U 85, V 255.
        ByteBuffer y = ByteBuffer.wrap(new byte[] {76, 76, 0, 76, 76, 0}), u = ByteBuffer.wrap(new byte[] {85, (byte) 255}), v = ByteBuffer.wrap(new byte[] {(byte) 255, 85});
        RgbImage i = Yuv.toRgb(y, 3, 1, u, v, 2, 2, 2, 2);
        int c = i.pixel(1, 1);
        assertTrue((c >> 16 & 255) > 250 && (c >> 8 & 255) < 5 && (c & 255) < 5, Integer.toHexString(c));
    }
}
