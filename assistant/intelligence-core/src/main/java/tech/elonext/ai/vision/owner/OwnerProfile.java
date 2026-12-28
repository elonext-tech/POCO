package tech.elonext.ai.vision.owner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * The enrolled owner: the embeddings of the accepted samples, their normalized mean (the reference), the model that
 * produced them and the consent record. No picture. Serialized to a small versioned binary that the app encrypts
 * before writing; a profile made by another embedding model is refused by {@link OwnerMatcher}.
 */
public final class OwnerProfile {
    static final int MAGIC = 0x454C4F46;   // "ELOF"
    static final int FORMAT = 1;
    static final int MAX_SAMPLES = 32;

    public final String modelId;
    public final long consentAt, createdAt;
    public final int consentVersion;
    private final float[][] samples;
    private final float[] reference;

    private OwnerProfile(String modelId, int consentVersion, long consentAt, long createdAt, float[][] samples) {
        if (modelId == null || modelId.isEmpty() || modelId.length() > 200) throw new IllegalArgumentException("modelo inválido");
        if (samples.length == 0 || samples.length > MAX_SAMPLES) throw new IllegalArgumentException("amostras: " + samples.length);
        int dim = samples[0].length;
        if (dim <= 0 || dim > 4096) throw new IllegalArgumentException("dimensão inválida");
        for (float[] s : samples) {
            if (s.length != dim) throw new IllegalArgumentException("amostras de tamanhos diferentes");
            for (float x : s) if (Float.isNaN(x) || Float.isInfinite(x)) throw new IllegalArgumentException("amostra com valor inválido");
        }
        this.modelId = modelId;
        this.consentVersion = consentVersion;
        this.consentAt = consentAt;
        this.createdAt = createdAt;
        this.samples = samples;
        float[] mean = new float[dim];
        for (float[] s : samples) for (int i = 0; i < dim; i++) mean[i] += s[i];
        this.reference = OwnerMatcher.normalized(mean);
    }

    /** A new profile; consent is required. */
    public static OwnerProfile of(String modelId, OwnerConsent.Record consent, long createdAt, List<float[]> samples) {
        if (consent == null) throw new IllegalArgumentException("sem consentimento não há cadastro");
        float[][] s = new float[samples.size()][];
        for (int i = 0; i < s.length; i++) s[i] = samples.get(i).clone();
        return new OwnerProfile(modelId, consent.version, consent.at, createdAt, s);
    }

    public int sampleCount() { return samples.length; }

    public int dim() { return reference.length; }

    public float[] reference() { return reference.clone(); }

    public float[][] samples() {
        float[][] c = new float[samples.length][];
        for (int i = 0; i < c.length; i++) c[i] = samples[i].clone();
        return c;
    }

    /** Package view without copies, for the matcher. */
    float[][] rawSamples() { return samples; }

    public byte[] toBytes() {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(bo);
            o.writeInt(MAGIC);
            o.writeInt(FORMAT);
            o.writeUTF(modelId);
            o.writeInt(consentVersion);
            o.writeLong(consentAt);
            o.writeLong(createdAt);
            o.writeInt(samples.length);
            o.writeInt(reference.length);
            for (float[] s : samples) for (float x : s) o.writeFloat(x);
            o.flush();
            return bo.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static OwnerProfile fromBytes(byte[] b) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            if (in.readInt() != MAGIC) throw new IllegalArgumentException("não é um perfil de rosto");
            if (in.readInt() != FORMAT) throw new IllegalArgumentException("formato de perfil desconhecido");
            String model = in.readUTF();
            int cv = in.readInt();
            long ca = in.readLong(), created = in.readLong();
            int n = in.readInt(), dim = in.readInt();
            if (n <= 0 || n > MAX_SAMPLES || dim <= 0 || dim > 4096) throw new IllegalArgumentException("perfil danificado");
            float[][] s = new float[n][dim];
            for (float[] row : s) for (int i = 0; i < dim; i++) row[i] = in.readFloat();
            if (in.read() != -1) throw new IllegalArgumentException("perfil com sobra de dados");
            return new OwnerProfile(model, cv, ca, created, s);
        } catch (IOException e) {
            throw new IllegalArgumentException("perfil danificado", e);
        }
    }

    /** Zeroes the vectors held in memory (the app calls it once the profile is no longer needed). */
    public void wipe() {
        for (float[] s : samples) Arrays.fill(s, 0f);
        Arrays.fill(reference, 0f);
    }
}
