package tech.elonext.ai.governor;

import tech.elonext.ai.util.Text;
import tech.elonext.neural.core.Router;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Light-versus-advanced routing between local models (§21). The neural-core {@link Router} answers which models the
 * device can afford now (RAM, heat, game); this class decides which of those the question deserves: a greeting does not
 * load a 4B model, an analysis of a document does not settle for the 0.8B one. The model already in memory is kept
 * when it is good enough, so a light question after a heavy one does not pay for a reload (one LLM at a time).
 */
public final class ModelRouting {
    private ModelRouting() {}

    public enum Demand { LIGHT, STANDARD, HEAVY }

    /** Minimum quality rank (models.json "quality": 1 fast .. 4 largest) each demand asks for. */
    static int minQuality(Demand d) { return d == Demand.LIGHT ? 1 : d == Demand.STANDARD ? 2 : 3; }

    static final Pattern HEAVY_CUES = Pattern.compile(
        "\\b(explique|explica|explicar|por que|porque|analise|analisar|analisa|compare|comparar|compara|diferenca entre|vantagens|desvantagens"
        + "|passo a passo|demonstre|prove|justifique|planeje|planejar|estrategia|codigo|programa|funcao|algoritmo|traduza|redija|escreva um|escreva uma"
        + "|resuma|resumo|relatorio|avalie|critique|argumente|detalhe|detalhadamente)\\b");
    static final Pattern LIGHT_CUES = Pattern.compile(
        "^(oi|ola|bom dia|boa tarde|boa noite|obrigad[oa]|valeu|tudo bem|beleza|tchau|ate mais|e ai|como vai|blz|ok|certo|legal)\\b.*");

    /**
     * How much model the question needs. Evidence characters count because the model must read them all; personal
     * memories alone do not raise the demand.
     */
    public static Demand demand(String normalized, int evidenceChars) {
        String t = Text.fold(normalized == null ? "" : normalized).trim();
        int words = t.isEmpty() ? 0 : t.split("\\s+").length;
        if (HEAVY_CUES.matcher(t).find() || words > 40 || evidenceChars > 2400) return Demand.HEAVY;
        if (LIGHT_CUES.matcher(t).matches() && words <= 8 && evidenceChars == 0) return Demand.LIGHT;
        if (words <= 6 && evidenceChars == 0) return Demand.LIGHT;
        return Demand.STANDARD;
    }

    /** Why a pick was made, for Diagnóstico and the response's route note. */
    public static final class Pick {
        public final Router.Model model; public final Demand demand; public final String reason;
        Pick(Router.Model model, Demand demand, String reason) { this.model = model; this.demand = demand; this.reason = reason; }
    }

    /**
     * Chooses among the installed models. Affordability follows the neural-core rules exactly (no model from thermal
     * status 5; only the smallest when hot or in a game; experimental only when allowed and unconstrained; RAM after the
     * reserve). Then: the loaded model if it meets the demand, else the smallest affordable one that does, else the best
     * affordable one. {@code preferBest} (the owner's "Avançado" profile) skips the demand and takes the best that fits.
     */
    public static Pick choose(List<Router.Model> installed, Router.Resources r, int reserveMb, Demand demand, String loadedId, boolean preferBest) {
        if (r.thermal >= 5) return null;
        boolean constrained = r.thermal >= 3 || r.game;
        int budget = r.freeRamMb - reserveMb;
        List<Router.Model> ok = new ArrayList<>();
        for (Router.Model m : installed) {
            if (m.experimental && (!r.allowExperimental || constrained)) continue;
            int need = m.id.equals(loadedId) ? 0 : m.ramMb;   // a loaded model already holds its memory
            if (need > budget) continue;
            ok.add(m);
        }
        if (ok.isEmpty()) return null;
        ok.sort(Comparator.comparingInt((Router.Model m) -> m.quality).thenComparingInt(m -> m.ramMb));
        if (constrained) return new Pick(ok.get(0), demand, "aparelho quente ou em jogo: o menor modelo");
        Router.Model best = ok.get(ok.size() - 1);
        if (preferBest) return new Pick(best, demand, "perfil Avançado: o melhor que cabe");
        int need = minQuality(demand);
        for (Router.Model m : ok) if (m.id.equals(loadedId) && m.quality >= need) return new Pick(m, demand, "já carregado e suficiente");
        for (Router.Model m : ok) if (m.quality >= need) return new Pick(m, demand, "menor modelo que atende (" + demand + ")");
        return new Pick(best, demand, "melhor disponível abaixo do pedido (" + demand + ")");
    }
}
