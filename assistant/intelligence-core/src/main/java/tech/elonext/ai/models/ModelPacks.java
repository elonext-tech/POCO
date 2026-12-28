package tech.elonext.ai.models;

import tech.elonext.ai.governor.ResidencyPlanner;

import java.util.*;
import java.util.function.Predicate;

/**
 * Installable packs (Lite, Standard, Pro, Ultra) derived from the manifest: which models each pack
 * installs (dependencies included), the storage it takes against the global limit, and whether its
 * voice turn fits the RAM budget the Governor gives (with the residency plan that makes it fit).
 * Nothing is installed automatically: the owner picks a pack or individual models.
 */
public final class ModelPacks {
    private ModelPacks() {}

    public static final List<String> PACKS = Collections.unmodifiableList(Arrays.asList("lite", "standard", "pro", "ultra"));
    /** Global storage limit of the project on the device (MASTER: ≤ 30 GB) and the share reserved for models. */
    public static final long GLOBAL_LIMIT_BYTES = 30L << 30, KNOWLEDGE_RESERVE_BYTES = 6L << 30, MEMORY_RESERVE_BYTES = 2L << 30;

    public static long modelBudgetBytes() { return GLOBAL_LIMIT_BYTES - KNOWLEDGE_RESERVE_BYTES - MEMORY_RESERVE_BYTES; }

    public static final class Pack {
        public final String name; public final List<ModelSpec> models; public final long bytes;
        public final ResidencyPlanner.Plan plan; public final boolean fitsStorage; public final List<String> excluded;
        /** Language model the plan was made with, and larger ones of the pack usable only with more free RAM. */
        public final String activeLlm; public final List<String> conditional;
        Pack(String name, List<ModelSpec> models, long bytes, ResidencyPlanner.Plan plan, List<String> excluded, String activeLlm, List<String> conditional) {
            this.name = name; this.models = models; this.bytes = bytes; this.plan = plan; this.excluded = excluded;
            this.activeLlm = activeLlm; this.conditional = conditional;
            this.fitsStorage = bytes <= modelBudgetBytes();
        }
        public List<String> ids() { List<String> l = new ArrayList<>(); for (ModelSpec s : models) l.add(s.id); return l; }
    }

    /** With dependencies, in install order (dependencies first). */
    public static List<ModelSpec> withDependencies(List<ModelSpec> all, Collection<String> ids) {
        Map<String, ModelSpec> byId = new LinkedHashMap<>();
        for (ModelSpec s : all) byId.put(s.id, s);
        LinkedHashSet<String> order = new LinkedHashSet<>();
        for (String id : ids) visit(byId, id, order, new HashSet<String>());
        List<ModelSpec> out = new ArrayList<>();
        for (String id : order) out.add(byId.get(id));
        return out;
    }

    private static void visit(Map<String, ModelSpec> byId, String id, LinkedHashSet<String> order, Set<String> path) {
        ModelSpec s = byId.get(id);
        if (s == null) throw new IllegalArgumentException("modelo desconhecido: " + id);
        if (!path.add(id)) throw new IllegalArgumentException("dependência circular em " + id);
        for (String d : s.dependsOn) visit(byId, d, order, path);
        path.remove(id);
        order.add(id);
    }

    /** Models of the list that are not installed yet, in the same (install) order. */
    public static List<ModelSpec> missing(List<ModelSpec> models, Predicate<String> installed) {
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : models) if (!installed.test(s.id)) out.add(s);
        return out;
    }

    public static long bytes(List<ModelSpec> models) {
        long n = 0;
        for (ModelSpec s : models) n += s.sizeBytes;
        return n;
    }

    /** Installed models that need this one, directly or through another: removing it breaks them. */
    public static List<ModelSpec> dependents(List<ModelSpec> all, String id, Predicate<String> installed) {
        Set<String> needing = new LinkedHashSet<>(Collections.singleton(id));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (ModelSpec s : all)
                if (!needing.contains(s.id) && !Collections.disjoint(s.dependsOn, needing)) { needing.add(s.id); grew = true; }
        }
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : all) if (!s.id.equals(id) && needing.contains(s.id) && installed.test(s.id)) out.add(s);
        return out;
    }

    /** What is already stored plus what is still to download stays within the models' share of the global limit. */
    public static boolean fitsBudget(long usedBytes, long toDownload) { return usedBytes + toDownload <= modelBudgetBytes(); }

    /**
     * The most capable pack that fits this device now: storage within the limit, the hardware gate and a
     * feasible residency plan. A larger pack that resolves to the same models (its extra model needs more
     * RAM than the device has) is not preferred over the smaller one. Null when none fits.
     */
    public static String recommended(List<ModelSpec> all, int deviceRamMb, int smartBudgetMb, int advancedBudgetMb) {
        return recommended(all, deviceRamMb, smartBudgetMb, advancedBudgetMb, PACKS.get(PACKS.size() - 1));
    }

    /** @param largest the largest pack this kind of phone is offered by itself, however much is free this minute */
    public static String recommended(List<ModelSpec> all, int deviceRamMb, int smartBudgetMb, int advancedBudgetMb, String largest) {
        String best = null;
        List<String> bestIds = null;
        for (String p : PACKS) {
            Pack k = resolve(all, p, deviceRamMb, budgetFor(p, smartBudgetMb, advancedBudgetMb));
            if (PACKS.indexOf(p) > PACKS.indexOf(largest)) break;
            if (!k.fitsStorage || !k.plan.feasible) continue;
            if (bestIds != null && new HashSet<>(bestIds).equals(new HashSet<>(k.ids()))) continue;
            best = p; bestIds = k.ids();
        }
        return best;
    }

    /** Roles loaded only to read a page, an image or the camera (outside the voice-turn plan). */
    public static boolean readingOnly(String role) { return "ocr".equals(role) || "vision".equals(role) || "face".equals(role)
        || "objects".equals(role) || "classify".equals(role) || "hands".equals(role) || "body".equals(role); }

    /** Lite and Standard are planned with the everyday budget, Pro and Ultra with the advanced one. */
    public static int budgetFor(String pack, int smartBudgetMb, int advancedBudgetMb) {
        return pack.equals("pro") || pack.equals("ultra") ? advancedBudgetMb : smartBudgetMb;
    }

    /**
     * @param deviceRamMb total device RAM (hardware gate: models with a higher minDeviceRamMb are left out)
     * @param budgetMb    model RAM budget from the Governor for this device and profile
     */
    public static Pack resolve(List<ModelSpec> all, String pack, int deviceRamMb, int budgetMb) {
        if (!PACKS.contains(pack)) throw new IllegalArgumentException("pacote desconhecido: " + pack);
        List<String> ids = new ArrayList<>(), excluded = new ArrayList<>();
        for (ModelSpec s : all) {
            if (!s.packs.contains(pack)) continue;
            if (s.minDeviceRamMb > deviceRamMb) { excluded.add(s.id + " (exige " + s.minDeviceRamMb + " MB de RAM)"); continue; }
            ids.add(s.id);
        }
        List<ModelSpec> models = withDependencies(all, ids);
        long bytes = 0;
        for (ModelSpec s : models) bytes += s.sizeBytes;
        // Residency: the largest language model of the pack that fits now; larger ones stay installed
        // but are used only when the Governor reports more free memory (the router already checks it).
        List<ResidencyPlanner.Model> base = new ArrayList<>();
        List<ModelSpec> llms = new ArrayList<>();
        for (ModelSpec s : models) {
            boolean lm = "fast".equals(s.role) || "main".equals(s.role) || "advanced".equals(s.role);
            // OCR and the vision projector are loaded only while a page or image is read, never in a voice turn.
            if (readingOnly(s.role)) continue;
            if (lm) llms.add(s); else base.add(ResidencyPlanner.forRole(s.id, s.role, s.ramMb));
        }
        llms.sort((a, b) -> Integer.compare(b.ramMb, a.ramMb));
        ResidencyPlanner.Plan plan = ResidencyPlanner.plan(budgetMb, base);
        String active = "";
        List<String> conditional = new ArrayList<>();
        for (ModelSpec l : llms) {
            List<ResidencyPlanner.Model> rm = new ArrayList<>(base);
            rm.add(ResidencyPlanner.forRole(l.id, l.role, l.ramMb));
            ResidencyPlanner.Plan p = ResidencyPlanner.plan(budgetMb, rm);
            if (p.feasible) { plan = p; active = l.id; break; }
            conditional.add(l.id + " (precisa de " + l.ramMb + " MB livres para o modelo)");
            plan = p;
        }
        return new Pack(pack, models, bytes, plan, excluded, active, conditional);
    }
}
