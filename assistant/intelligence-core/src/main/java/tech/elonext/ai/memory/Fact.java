package tech.elonext.ai.memory;

/** A candidate memory before it is stored. text is the natural sentence used for search and display. */
public final class Fact {
    public final Layer layer; public final String entity; public final String attribute; public final String value;
    public final String text; public final int sensitivity; public final double confidence;
    /** Category from {@link MemoryTaxonomy}; the layer follows it, so a name can no longer be stored as a preference. */
    public final MemoryTaxonomy.Category category;

    /** The layer argument is only a hint kept for old callers: the taxonomy decides the category and the layer. */
    public Fact(Layer layer, String entity, String attribute, String value, String text, int sensitivity, double confidence) {
        this.category = MemoryTaxonomy.classify(entity, attribute, text);
        this.layer = MemoryTaxonomy.layerOf(category); this.entity = entity; this.attribute = attribute; this.value = value;
        this.text = text; this.sensitivity = sensitivity; this.confidence = confidence;
    }

    public String key() {
        if (entity == null || attribute == null) return null;
        return tech.elonext.ai.util.Text.key(entity) + "|" + tech.elonext.ai.util.Text.key(attribute);
    }
}
