package tech.elonext.neural.core;

import java.util.*;

/**
 * Picks the cheapest level that can answer correctly. Level 0 rules first; then a light classifier;
 * a model only for open questions; the planner for several steps. When an action is uncertain it asks
 * instead of guessing. The model tier follows free RAM, temperature and game mode.
 */
public final class Router {
    public enum Kind { DETERMINISTIC, SEMANTIC, GENERATIVE, PLANNER, CLARIFY, REFUSE }

    /** A local model the device may load: id, RAM it needs while running, and quality rank (higher is better). */
    public static final class Model {
        public final String id; public final int ramMb; public final int quality; public final boolean experimental;
        public Model(String id, int ramMb, int quality, boolean experimental) {
            this.id = id; this.ramMb = ramMb; this.quality = quality; this.experimental = experimental;
        }
    }

    /** What the device allows now. thermal follows Android's PowerManager THERMAL_STATUS_* (0 none .. 6 shutdown). */
    public static final class Resources {
        public final int freeRamMb; public final int thermal; public final boolean game; public final boolean allowExperimental;
        public Resources(int freeRamMb, int thermal, boolean game, boolean allowExperimental) {
            this.freeRamMb = freeRamMb; this.thermal = thermal; this.game = game; this.allowExperimental = allowExperimental;
        }
    }

    /** What the cheaper layers found. intent is null when no classifier ran or nothing matched. */
    public static final class Signal {
        public final boolean ruleMatched; public final int steps; public final String intent;
        public final double confidence; public final double margin; public final boolean actionLike;
        public Signal(boolean ruleMatched, int steps, String intent, double confidence, double margin, boolean actionLike) {
            this.ruleMatched = ruleMatched; this.steps = steps; this.intent = intent;
            this.confidence = confidence; this.margin = margin; this.actionLike = actionLike;
        }
    }

    public static final class Route {
        public final Kind kind; public final int level; public final String intent; public final String model; public final String reason;
        Route(Kind kind, int level, String intent, String model, String reason) {
            this.kind = kind; this.level = level; this.intent = intent; this.model = model; this.reason = reason;
        }
        @Override public String toString() { return kind + " L" + level + (intent == null ? "" : " " + intent) + (model == null ? "" : " " + model) + " (" + reason + ")"; }
    }

    private final double accept, floor, minMargin;
    private final int reserveMb;
    private final List<Model> models;

    /**
     * @param accept confidence from which a classified intent runs without asking
     * @param floor below this the input is out of distribution for the classifier
     * @param minMargin required gap to the second intent, so near ties are asked about
     * @param reserveMb RAM kept free for the system and other apps
     */
    public Router(double accept, double floor, double minMargin, int reserveMb, List<Model> models) {
        if (!(0 < floor && floor < accept && accept <= 1)) throw new IllegalArgumentException("need 0 < floor < accept <= 1");
        this.accept = accept; this.floor = floor; this.minMargin = minMargin; this.reserveMb = reserveMb;
        List<Model> sorted = new ArrayList<>(models);
        sorted.sort((a, b) -> b.quality - a.quality);
        this.models = Collections.unmodifiableList(sorted);
    }

    public Route route(Signal s, Resources r) {
        if (s.ruleMatched) return new Route(Kind.DETERMINISTIC, 0, s.intent, null, "regra exata");
        if (s.steps > 1) return new Route(Kind.PLANNER, 3, null, null, s.steps + " passos");
        if (s.intent != null && s.confidence >= accept && s.margin >= minMargin)
            return new Route(Kind.SEMANTIC, 1, s.intent, null, "classificador confiante");
        if (s.actionLike) {
            String why = s.intent == null || s.confidence < floor ? "pedido de ação fora do que conheço" : "ação ambígua";
            return new Route(Kind.CLARIFY, 1, s.intent, null, why);
        }
        Model m = model(r);
        if (m == null) return new Route(Kind.REFUSE, 2, null, null, r.thermal >= 5 ? "aparelho quente demais" : "memória insuficiente para um modelo");
        return new Route(Kind.GENERATIVE, 2, null, m.id, "pergunta aberta");
    }

    /** Best model that fits; only the smallest when hot or in a game; none from THERMAL_STATUS_EMERGENCY (5) up. */
    public Model model(Resources r) {
        if (r.thermal >= 5) return null;
        int budget = r.freeRamMb - reserveMb;
        boolean constrained = r.thermal >= 3 || r.game;
        Model pick = null;
        for (Model m : models) {
            if (m.experimental && (!r.allowExperimental || constrained)) continue;
            if (m.ramMb > budget) continue;
            if (!constrained) return m;
            if (pick == null || m.ramMb < pick.ramMb) pick = m;
        }
        return pick;
    }
}
