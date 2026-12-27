package tech.elonext.ai.memory;

/** A stored memory with its metamemory (L7): origin, confidence, importance, validity, version, sensitivity. */
public final class Memory {
    public final long id; public final Layer layer; public final String entity, attribute, value, text, source;
    public final long created, updated; public final double confidence, importance; public final Long validUntil;
    public final int version, sensitivity; public final boolean confirmed;
    public final MemoryTaxonomy.Category category;
    /** The owner set the category by hand: automatic reclassification leaves it alone. */
    public final boolean categoryLocked;
    /** Evidence behind {@link #confidence}: statements or confirmations by the owner, and contradictions. */
    public final double confirmations; public final int contradictions;

    public Memory(long id, Layer layer, String entity, String attribute, String value, String text, String source, long created, long updated,
                  double confidence, double importance, Long validUntil, int version, int sensitivity, boolean confirmed) {
        this.id = id; this.layer = layer; this.entity = entity; this.attribute = attribute; this.value = value; this.text = text;
        this.source = source; this.created = created; this.updated = updated; this.confidence = confidence; this.importance = importance;
        this.validUntil = validUntil; this.version = version; this.sensitivity = sensitivity; this.confirmed = confirmed;
        this.category = MemoryTaxonomy.classify(entity, attribute, text); this.categoryLocked = false; this.confirmations = 1; this.contradictions = 0;
    }

    public Memory(long id, Layer layer, String entity, String attribute, String value, String text, String source, long created, long updated,
                  double confidence, double importance, Long validUntil, int version, int sensitivity, boolean confirmed,
                  MemoryTaxonomy.Category category, boolean categoryLocked, double confirmations, int contradictions) {
        this.id = id; this.layer = layer; this.entity = entity; this.attribute = attribute; this.value = value; this.text = text;
        this.source = source; this.created = created; this.updated = updated; this.confidence = confidence; this.importance = importance;
        this.validUntil = validUntil; this.version = version; this.sensitivity = sensitivity; this.confirmed = confirmed;
        this.category = category == null ? MemoryTaxonomy.classify(entity, attribute, text) : category;
        this.categoryLocked = categoryLocked; this.confirmations = confirmations; this.contradictions = contradictions;
    }

    @Override public String toString() { return "#" + id + " " + layer + " " + text + " (v" + version + ", conf " + String.format(java.util.Locale.ROOT, "%.2f", confidence) + ")"; }
}
