package tech.elonext.ai.rag;

import java.util.*;

/** Reciprocal Rank Fusion (Cormack et al., 2009) of several ranked id lists; k = 60. */
public final class Fusion {
    private Fusion() {}

    public static LinkedHashMap<Long, Double> rrf(List<List<Long>> rankings, int k) {
        Map<Long, Double> score = new HashMap<>();
        for (List<Long> ranking : rankings)
            for (int r = 0; r < ranking.size(); r++) score.merge(ranking.get(r), 1.0 / (k + r + 1), Double::sum);
        List<Map.Entry<Long, Double>> e = new ArrayList<>(score.entrySet());
        e.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        LinkedHashMap<Long, Double> out = new LinkedHashMap<>();
        for (Map.Entry<Long, Double> x : e) out.put(x.getKey(), x.getValue());
        return out;
    }
}
