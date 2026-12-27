package tech.elonext.ai;

import java.util.*;

/**
 * chrF (Popović 2015): F-score over character n-grams, n = 1..6, beta = 2 (recall weighted twice), spaces removed,
 * averaged over n. Used to compare a translation with a reference; 0..100. Sentence-level, no tokenizer.
 */
final class ChrF {
    private ChrF() {}

    static double score(String hypothesis, String reference) {
        String h = hypothesis.replaceAll("\\s+", ""), r = reference.replaceAll("\\s+", "");
        double sum = 0; int orders = 0;
        for (int n = 1; n <= 6; n++) {
            Map<String, Integer> hg = grams(h, n), rg = grams(r, n);
            int ht = total(hg), rt = total(rg);
            if (ht == 0 || rt == 0) { if (rt > 0 || ht > 0) orders++; continue; }
            int match = 0;
            for (Map.Entry<String, Integer> e : hg.entrySet()) match += Math.min(e.getValue(), rg.getOrDefault(e.getKey(), 0));
            double p = (double) match / ht, rc = (double) match / rt;
            double f = p + rc == 0 ? 0 : (1 + 4) * p * rc / (4 * p + rc);
            sum += f; orders++;
        }
        return orders == 0 ? 0 : 100 * sum / orders;
    }

    private static Map<String, Integer> grams(String s, int n) {
        Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i + n <= s.length(); i++) m.merge(s.substring(i, i + n), 1, Integer::sum);
        return m;
    }

    private static int total(Map<String, Integer> m) { int t = 0; for (int v : m.values()) t += v; return t; }
}
