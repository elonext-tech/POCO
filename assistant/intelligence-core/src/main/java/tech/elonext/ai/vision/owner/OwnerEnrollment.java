package tech.elonext.ai.vision.owner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Voluntary enrollment, only after consent: five good pictures of one face, each asked from a slightly different
 * angle. A sample that does not look like the ones already taken (mean cosine under the model's threshold) is refused
 * and never stored, so another person who steps in front of the camera does not end up in the profile; after a few
 * refusals in a row the enrollment starts over, in case the first picture was the wrong one. A sample practically
 * identical to an earlier one is refused too, so the five cover different angles.
 */
public final class OwnerEnrollment {
    public static final int SAMPLES = 5;
    public static final int MAX_MISMATCHES = 3;
    /** Above this cosine two samples are the same picture for practical purposes. */
    public static final double DUPLICATE = 0.99;

    public static final String[] PROMPTS = {
        "Olhe de frente para a tela.",
        "Vire o rosto um pouco para a sua esquerda.",
        "Agora um pouco para a sua direita.",
        "Levante um pouco o queixo.",
        "Abaixe um pouco o queixo.",
    };

    public enum Outcome { ACCEPTED, POOR_QUALITY, NOT_SAME_PERSON, DUPLICATE, RESTARTED }

    public static final class Step {
        public final Outcome outcome;
        public final String message;
        public final int collected, needed;

        Step(Outcome outcome, String message, int collected, int needed) {
            this.outcome = outcome; this.message = message; this.collected = collected; this.needed = needed;
        }
    }

    private final OwnerConsent.Record consent;
    private final String modelId;
    private final int needed;
    private final List<float[]> samples = new ArrayList<>();
    private int mismatches;
    private boolean finished;

    public OwnerEnrollment(OwnerConsent.Record consent, String modelId, int needed) {
        if (consent == null) throw new IllegalStateException("o cadastro só começa depois do consentimento");
        if (needed < 1 || needed > OwnerProfile.MAX_SAMPLES) throw new IllegalArgumentException("amostras: " + needed);
        this.consent = consent;
        this.modelId = modelId;
        this.needed = needed;
    }

    public synchronized int collected() { return samples.size(); }

    public synchronized boolean complete() { return samples.size() >= needed; }

    /** What to ask for the next picture. */
    public synchronized String prompt() { return PROMPTS[samples.size() % PROMPTS.length]; }

    /** Offers the observation of one picture; its embedding is copied only when the sample is accepted. */
    public synchronized Step offer(OwnerFace.Observation o) {
        if (finished || complete()) throw new IllegalStateException("cadastro já concluído");
        float[] e = o.embedding();
        if (o.issue != FaceQuality.Issue.OK || e == null) {
            FaceQuality.Issue i = o.issue == FaceQuality.Issue.OK ? FaceQuality.Issue.MULTIPLE_FACES : o.issue;
            return step(Outcome.POOR_QUALITY, i.message);
        }
        if (!samples.isEmpty()) {
            double mean = 0, max = -1;
            for (float[] s : samples) { double c = OwnerMatcher.cosine(e, s); mean += c; max = Math.max(max, c); }
            mean /= samples.size();
            if (mean < OwnerMatcher.SFACE_COSINE) {
                if (++mismatches >= MAX_MISMATCHES) {
                    clear();
                    return step(Outcome.RESTARTED, "Não parece a mesma pessoa das primeiras fotos. Vamos recomeçar: só você deve aparecer. " + prompt());
                }
                return step(Outcome.NOT_SAME_PERSON, "Esta foto não parece da mesma pessoa. Só você deve aparecer; tente de novo.");
            }
            if (max >= DUPLICATE) return step(Outcome.DUPLICATE, "Ficou igual à anterior. " + prompt());
        }
        mismatches = 0;
        samples.add(OwnerMatcher.normalized(e));
        return step(Outcome.ACCEPTED, complete() ? "Pronto, tenho as " + needed + " fotos." : "Boa. " + prompt());
    }

    private Step step(Outcome o, String message) { return new Step(o, message, samples.size(), needed); }

    /** The profile, once every sample is in; the enrollment keeps nothing afterwards. */
    public synchronized OwnerProfile finish(long now) {
        if (!complete() || finished) throw new IllegalStateException("faltam fotos para concluir o cadastro");
        OwnerProfile p = OwnerProfile.of(modelId, consent, now, samples);
        clear();
        finished = true;
        return p;
    }

    /** Abandons the enrollment, zeroing what was collected. */
    public synchronized void cancel() { clear(); finished = true; }

    private void clear() {
        for (float[] s : samples) Arrays.fill(s, 0f);
        samples.clear();
        mismatches = 0;
    }
}
