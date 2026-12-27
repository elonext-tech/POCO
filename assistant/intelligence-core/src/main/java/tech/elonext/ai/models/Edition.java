package tech.elonext.ai.models;

import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import java.util.*;

/**
 * Which models and knowledge packs run on the phone. The full app uses everything in the catalog; the light one
 * ({@code -PelonextLite}) keeps the voice, the eyes that read text and find faces and objects, and at most the small
 * language model, and leaves what is heavy to the central. Nothing is deleted: a heavy item already on the phone stays
 * on disk, and the owner can put it back to use ({@code heavyToo}).
 */
public final class Edition {
    private Edition() {}

    /** A knowledge pack above this size belongs to the central. */
    public static final long PACK_LIMIT = 64L << 20;

    /** Language models above the smallest, and what only serves them or a large library: vectors, reordering, image description. */
    public static boolean heavy(ModelSpec s) {
        switch (s.role) {
            case "fast": return s.quality > 1;
            case "main": case "advanced": case "embedding": case "reranker": case "vision": return true;
            default: return false;
        }
    }

    public static boolean heavy(KnowledgePackSpec p) { return Math.max(p.estimatedBytes, p.downloadBytes()) > PACK_LIMIT; }

    public static List<ModelSpec> models(List<ModelSpec> all, boolean lite, boolean heavyToo) {
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : all) if (!lite || heavyToo || !heavy(s)) out.add(s);
        return Collections.unmodifiableList(out);
    }

    public static List<KnowledgePackSpec> packs(List<KnowledgePackSpec> all, boolean lite, boolean heavyToo) {
        List<KnowledgePackSpec> out = new ArrayList<>();
        for (KnowledgePackSpec p : all) if (!lite || heavyToo || !heavy(p)) out.add(p);
        return Collections.unmodifiableList(out);
    }

    /** A list whose content is replaced as a whole while other threads read it: each loop sees one version. */
    public static final class Live<T> extends AbstractList<T> {
        private volatile List<T> now;
        public Live(List<T> first) { now = first; }
        public void set(List<T> next) { now = next; }
        @Override public Iterator<T> iterator() { return now.iterator(); }
        @Override public T get(int i) { return now.get(i); }
        @Override public int size() { return now.size(); }
    }
}
