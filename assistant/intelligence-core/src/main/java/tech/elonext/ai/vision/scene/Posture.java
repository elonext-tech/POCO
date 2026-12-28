package tech.elonext.ai.vision.scene;

import java.util.List;

/**
 * Rough posture and movement from the body points: standing, sitting, arms up, still or moving. Only geometry: nothing
 * here reads emotion, health or intention, and when the legs are not in the picture it says so instead of guessing.
 */
public final class Posture {
    public enum Stance { STANDING, SITTING, UNKNOWN }

    public enum Movement { STILL, MOVING, NEARER, FARTHER, UNKNOWN }

    public final Stance stance;
    /** 0, 1 or 2 wrists above the head. */
    public final int armsUp;
    /** Knees (and so the legs) are in the picture. */
    public final boolean legs;

    private Posture(Stance stance, int armsUp, boolean legs) { this.stance = stance; this.armsUp = armsUp; this.legs = legs; }

    public static Posture of(Body b) {
        int up = 0;
        for (int s = 0; s < 2; s++)
            if (b.sees(Body.WRIST + s) && b.sees(Body.SHOULDER + s) && b.y[Body.WRIST + s] < b.y[Body.NOSE] && b.y[Body.WRIST + s] < b.y[Body.SHOULDER + s]) up++;
        Stance st = Stance.UNKNOWN;
        boolean legs = false;
        // The side the camera sees best decides; the angles come from the 3-D points, so facing the camera also works.
        int s = side(b);
        if (b.sees(Body.HIP + s) && b.sees(Body.KNEE + s) && b.sees(Body.SHOULDER + s)) {
            legs = true;
            double hip = Landmarks.bend(b.world, Body.SHOULDER + s, Body.HIP + s, Body.KNEE + s);
            boolean foot = b.sees(Body.ANKLE + s);
            double knee = foot ? Landmarks.bend(b.world, Body.HIP + s, Body.KNEE + s, Body.ANKLE + s) : 0;
            double lean = Math.toDegrees(Math.atan2(Math.abs(b.midX(Body.SHOULDER) - b.midX(Body.HIP)), b.midY(Body.HIP) - b.midY(Body.SHOULDER)));
            if (lean > 50) st = Stance.UNKNOWN;   // lying, bent over or upside down: not called anything
            else if (hip < 35 && knee < 45) st = Stance.STANDING;
            else if (hip > 50 && (!foot || knee > 35)) st = Stance.SITTING;
        }
        return new Posture(st, up, legs);
    }

    private static int side(Body b) {
        float l = Math.min(b.visible[Body.HIP], b.visible[Body.KNEE]) + b.visible[Body.ANKLE] * 0.1f, r = Math.min(b.visible[Body.HIP + 1], b.visible[Body.KNEE + 1]) + b.visible[Body.ANKLE + 1] * 0.1f;
        return l >= r ? 0 : 1;
    }

    /** Between two looks at the same person, measured in torsos so distance from the camera does not matter. */
    public static Movement movement(Body before, Body now) {
        if (before == null || now == null) return Movement.UNKNOWN;
        double a = before.torso(), b = now.torso();
        if (a < 8 || b < 8) return Movement.UNKNOWN;
        if (b / a > 1.25) return Movement.NEARER;
        if (a / b > 1.25) return Movement.FARTHER;
        double most = 0;
        int[] watched = {Body.NOSE, Body.SHOULDER, Body.SHOULDER + 1, Body.HIP, Body.HIP + 1, Body.WRIST, Body.WRIST + 1};
        for (int p : watched) if (before.sees(p) && now.sees(p)) most = Math.max(most, Math.hypot(now.x[p] - before.x[p], now.y[p] - before.y[p]) / b);
        return most > 0.25 ? Movement.MOVING : Movement.STILL;
    }

    /** Two looks a moment apart, in words. */
    public static String moved(List<Body> before, List<Body> now) {
        if (before.isEmpty() && now.isEmpty()) return "Não vejo ninguém na imagem.";
        if (before.isEmpty()) return "Apareceu alguém agora.";
        if (now.isEmpty()) return "Quem estava na imagem saiu.";
        switch (movement(before.get(0), now.get(0))) {
            case STILL: return "Parece que a pessoa está parada.";
            case MOVING: return "Parece que a pessoa está se mexendo.";
            case NEARER: return "Parece que a pessoa está chegando mais perto.";
            case FARTHER: return "Parece que a pessoa está se afastando.";
            default: return "Não consegui comparar os dois momentos.";
        }
    }

    /** What is said when the owner asks about themselves; {@code question} is folded text, may be null. */
    public static String answer(List<Body> bodies, String question) {
        if (bodies.isEmpty()) return "Não estou vendo ninguém de corpo inteiro na imagem.";
        if (bodies.size() > 1) return "Tem mais de uma pessoa na imagem. Para eu dizer a postura, fique só você na frente da câmera.";
        Posture p = of(bodies.get(0));
        String q = question == null ? "" : question;
        String arms = p.armsUp == 2 ? "com os braços levantados" : p.armsUp == 1 ? "com um braço levantado" : "";
        if (q.contains("braco")) return p.armsUp > 0 ? "Sim, você parece estar " + arms + "." : "Não vejo seus braços levantados.";
        String how = p.stance == Stance.STANDING ? "em pé" : p.stance == Stance.SITTING ? "em posição sentada" : "";
        if (how.isEmpty()) {
            String no = p.legs ? "Não consigo dizer se é em pé ou sentado nessa posição." : "Só vejo da cintura para cima, então não sei se você está em pé ou sentado.";
            return arms.isEmpty() ? no : "Você parece estar " + arms + ". " + no;
        }
        String said = "você parece estar " + how + (arms.isEmpty() ? "" : ", " + arms) + ".";
        boolean asksSit = q.contains("sentad"), asksStand = q.contains(" pe");
        if (asksSit || asksStand) return (asksSit == (p.stance == Stance.SITTING) ? "Sim, " : "Não, ") + said;
        return tech.elonext.ai.util.Text.capitalize(said);
    }
}
