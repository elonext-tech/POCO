package tech.elonext.ai.vision.owner;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;

/**
 * One look for the owner: detect faces, check the picture, and only when exactly one good face is there compute its
 * embedding. With two or more faces no embedding is computed at all, so a stranger's face is never turned into
 * numbers. The picture itself is not kept.
 */
public final class OwnerFace {
    /** What one picture showed: the face boxes, the quality verdict and, for one good face, its embedding. */
    public static final class Observation {
        public final List<FaceBox> faces;
        public final FaceQuality.Issue issue;
        public final double yaw;
        private float[] embedding;

        private Observation(List<FaceBox> faces, FaceQuality.Issue issue, float[] embedding, double yaw) {
            this.faces = Collections.unmodifiableList(faces);
            this.issue = issue;
            this.yaw = yaw;
            this.embedding = faces.size() == 1 && issue == FaceQuality.Issue.OK ? embedding : null;
        }

        /** Built by {@link OwnerFace} or by tests; the embedding is dropped unless there is exactly one good face. */
        public static Observation of(List<FaceBox> faces, FaceQuality.Issue issue, float[] embedding, double yaw) {
            return new Observation(faces, issue, embedding, yaw);
        }

        /** The embedding of the single good face, or null. */
        public synchronized float[] embedding() { return embedding; }

        /** Zeroes and forgets the embedding (after a verification, or when a sample is refused). */
        public synchronized void wipe() {
            if (embedding != null) Arrays.fill(embedding, 0f);
            embedding = null;
        }
    }

    private final YuNetDetector detector;
    private final SFaceEmbedder embedder;

    public OwnerFace(YuNetDetector detector, SFaceEmbedder embedder) {
        this.detector = detector;
        this.embedder = embedder;
    }

    public Observation observe(RgbImage img, FaceQuality.Rules rules) throws IOException {
        FaceQuality q = new FaceQuality(rules);
        List<FaceBox> faces = q.counted(detector.detect(img));
        FaceQuality.Issue issue = q.check(img, faces);
        if (issue != FaceQuality.Issue.OK) return Observation.of(faces, issue, null, faces.size() == 1 ? faces.get(0).yaw() : 0);
        FaceBox f = faces.get(0);
        return Observation.of(faces, issue, embedder.embed(FaceAligner.align(img, f.landmarks)), f.yaw());
    }
}
