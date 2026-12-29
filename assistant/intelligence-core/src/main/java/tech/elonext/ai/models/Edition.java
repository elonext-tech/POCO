package tech.elonext.ai.models;

import java.util.*;

/**
 * What runs on the phone. Only what listens, speaks, reads and sees small things stays here; free conversation,
 * encyclopedias and image description belong to the central, and no list, not even one received later, brings them back.
 */
public final class Edition {
    private Edition() {}

    /** Language models, and what only serves them or a large library: vectors, reordering, image description. */
    public static boolean heavy(ModelSpec s) {
        switch (s.role) {
            case "fast": case "main": case "advanced": case "embedding": case "reranker": case "vision": return true;
            default: return false;
        }
    }

    public static List<ModelSpec> light(List<ModelSpec> all) {
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : all) if (!heavy(s)) out.add(s);
        return Collections.unmodifiableList(out);
    }
}
