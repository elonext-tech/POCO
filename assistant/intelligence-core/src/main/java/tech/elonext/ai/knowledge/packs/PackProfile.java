package tech.elonext.ai.knowledge.packs;

import java.util.*;

/**
 * Ready-made selections of the catalog. A profile only says which packs it has; nothing is installed until the owner
 * asks, pack by pack. The sizes are the sum of the selected packs: exact once each source is pinned, otherwise the
 * size the publisher lists.
 */
public enum PackProfile {
    ESSENTIAL("Essencial"), GENERAL("Geral"), ADVANCED("Avançado"), PROFESSIONAL("Profissional"), UNIVERSAL("Universal"), CUSTOM("Personalizado");

    public final String label;
    PackProfile(String l) { label = l; }

    public static final class Selection {
        public final PackProfile profile; public final List<KnowledgePackSpec> packs;
        /** What would be downloaded, and what the finished packs are expected to take. */
        public final long downloadBytes, installedBytes;
        /** Every download size is the publisher's exact one, not the rounded size of its listing. */
        public final boolean exact;
        Selection(PackProfile p, List<KnowledgePackSpec> l) {
            profile = p; packs = Collections.unmodifiableList(l);
            long d = 0, i = 0;
            boolean e = true;
            for (KnowledgePackSpec s : l) { d += s.downloadBytes(); i += s.estimatedBytes; e &= !s.unresolved(); }
            downloadBytes = d; installedBytes = i; exact = e;
        }
    }

    /** @param custom ids chosen by the owner, used only by {@link #CUSTOM} */
    public Selection select(List<KnowledgePackSpec> catalog, Collection<String> custom) {
        List<KnowledgePackSpec> l = new ArrayList<>();
        for (KnowledgePackSpec s : catalog)
            if (this == CUSTOM ? custom != null && custom.contains(s.id) : s.profiles.contains(tech.elonext.ai.util.Text.fold(label))) l.add(s);
        return new Selection(this, l);
    }
}
