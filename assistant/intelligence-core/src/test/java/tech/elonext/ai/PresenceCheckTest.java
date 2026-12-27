package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.vision.owner.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 54 on simulated heads and photos: five points in space, a pinhole camera and detector noise. No real person is measured here. */
class PresenceCheckTest {
    private final Random rnd = new Random(7);

    private double[][] head() {
        double nose = 0.38 + rnd.nextDouble() * 0.24, mouth = 0.05 + rnd.nextDouble() * 0.17, low = 1.12 * (1 + rnd.nextGaussian() * 0.05);
        return new double[][] {{-0.5, 0, 0}, {0.5, 0, 0}, {0, 0.62, nose}, {-0.38, low, mouth}, {0.38, low, mouth}};
    }

    /** Points seen by the camera with the head (or the sheet) turned; yaw in degrees, positive towards the picture's right. */
    private FaceBox see(double[][] p, double yaw, double pitch, double noise) {
        double y = Math.toRadians(yaw), q = Math.toRadians(pitch), d = 5 + rnd.nextDouble() * 7;
        float[] k = new float[10];
        for (int i = 0; i < 5; i++) {
            double x0 = p[i][0], y0 = p[i][1] - 0.5, z0 = p[i][2];
            double x = Math.cos(y) * x0 + Math.sin(y) * z0, z = -Math.sin(y) * x0 + Math.cos(y) * z0;
            double yy = Math.cos(q) * y0 - Math.sin(q) * z, zz = Math.sin(q) * y0 + Math.cos(q) * z;
            double s = d / (d - zz) * 80;
            k[2 * i] = (float) (300 + s * x + rnd.nextGaussian() * noise * 80);
            k[2 * i + 1] = (float) (300 + s * yy + rnd.nextGaussian() * noise * 80);
        }
        return new FaceBox(200, 200, 200, 240, 0.9f, k);
    }

    private PresenceCheck.Step run(double[][] p, double turn, double noise) {
        PresenceCheck c = new PresenceCheck(rnd);
        PresenceCheck.Step s = null;
        for (int i = 0; i < 12 && (s == null || !s.over()); i++) {
            String ask = c.prompt();
            double yaw = ask.contains("esquerda") ? turn : ask.contains("direita") ? -turn : 0;
            s = c.offer(OwnerMatcher.Verdict.OWNER, see(p, yaw + rnd.nextGaussian() * 2, rnd.nextGaussian() * 4, noise));
        }
        return s;
    }

    @Test void aTurnedHeadPassesAndAFlatPictureDoesNot() {
        int live = 0, photo = 0, n = 2000;
        for (int i = 0; i < n; i++) {
            if (run(head(), 25, 0.02).result == PresenceCheck.Result.LIVE) live++;
            double[][] flat = head();
            for (double[] q : flat) q[2] = 0;
            if (run(flat, 20 + rnd.nextDouble() * 35, 0.02).result == PresenceCheck.Result.LIVE) photo++;
        }
        System.out.println("presença simulada: cabeça " + live + "/" + n + ", foto plana aceita " + photo + "/" + n);
        assertTrue(live >= n * 0.95, "" + live);
        assertTrue(photo <= n * 0.02, "" + photo);
    }

    @Test void somebodyElseOrNobodyIsNeverConfirmed() {
        PresenceCheck c = new PresenceCheck(rnd);
        assertEquals(PresenceCheck.Result.NOT_OWNER, c.offer(OwnerMatcher.Verdict.NOT_OWNER, see(head(), 0, 0, 0)).result);
        PresenceCheck d = new PresenceCheck(rnd);
        PresenceCheck.Step s = null;
        for (int i = 0; i < 3; i++) s = d.offer(OwnerMatcher.Verdict.NO_FACE, null);
        assertEquals(PresenceCheck.Result.UNSURE, s.result);
        PresenceCheck still = new PresenceCheck(rnd);
        double[][] h = head();
        still.offer(OwnerMatcher.Verdict.OWNER, see(h, 0, 0, 0));
        for (int i = 0; i < 3; i++) s = still.offer(OwnerMatcher.Verdict.OWNER, see(h, 0, 0, 0));
        assertEquals(PresenceCheck.Result.UNSURE, s.result, "a face that does not turn is not confirmed");
    }

    @Test void theOwnerAsksForIt() {
        for (String s : new String[] {"confere se sou eu mesmo", "verifica se sou eu de verdade", "faz a prova de presença", "confirma que sou eu"})
            assertEquals("presence", DeviceCommands.parse(s).arg("action"), s);
        assertEquals("gestures_on", DeviceCommands.parse("liga os gestos").arg("action"));
        assertEquals("gestures_off", DeviceCommands.parse("desativa os gestos da mão").arg("action"));
    }
}
