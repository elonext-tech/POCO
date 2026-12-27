package tech.elonext.ai.rag;

/**
 * What a cross-encoder costs on this device: opening the network plus so much per passage. The first estimate comes from
 * its size; every use replaces it with what was measured, so a phone where the large one is slow stops choosing it for
 * an answer somebody is waiting for (T67). Pure Java; the app keeps the text of {@link #toString()} per model.
 */
public final class RerankCost {
    public final double openMs, passageMs;
    public final boolean measured;

    public RerankCost(double openMs, double passageMs, boolean measured) { this.openMs = openMs; this.passageMs = passageMs; this.measured = measured; }

    /** Before any measurement: deliberately on the slow side, so that the unknown large network is not tried in a hurry. */
    public static RerankCost guess(int ramMb) { return ramMb > 600 ? new RerankCost(1500, 250, false) : new RerankCost(450, 45, false); }

    public long estimate(int passages) { return Math.round(openMs + passageMs * passages); }

    /** After a use that took {@code ms} in all: the proportions are kept, the scale follows the measurement. */
    public RerankCost after(int passages, long ms) {
        if (passages <= 0 || ms <= 0) return this;
        double k = ms / Math.max(1.0, openMs + passageMs * passages);
        double scale = measured ? 1 + (k - 1) * 0.5 : k;   // one slow turn does not condemn it
        return new RerankCost(openMs * scale, passageMs * scale, true);
    }

    @Override public String toString() { return Math.round(openMs) + ";" + Math.round(passageMs * 10) / 10.0; }

    public static RerankCost parse(String s, int ramMb) {
        try {
            String[] p = s.split(";");
            double o = Double.parseDouble(p[0]), q = Double.parseDouble(p[1]);
            return o > 0 && q > 0 ? new RerankCost(o, q, true) : guess(ramMb);
        } catch (RuntimeException e) { return guess(ramMb); }
    }
}
