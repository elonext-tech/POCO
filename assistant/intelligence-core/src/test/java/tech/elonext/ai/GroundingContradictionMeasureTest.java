package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.Contradiction;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Measures Contradiction.check over the development pairs (test-fixtures/contradicao-dev.tsv), halves apart. No model. */
class GroundingContradictionMeasureTest {
    @Test void developmentPairs() throws Exception {
        StringBuilder log = new StringBuilder("Contradições nos pares de desenvolvimento (contradicao-dev.tsv; não cego, mesmo autor do código)\n");
        String[] half = {"calibração (pares)", "verificação (ímpares)"};
        List<String[]> rows = Bench.tsv("contradicao-dev.tsv");
        for (int h = 0; h < 2; h++) {
            Map<String, int[]> by = new TreeMap<>();
            StringBuilder miss = new StringBuilder();
            for (int i = h; i < rows.size(); i += 2) {
                String[] r = rows.get(i);
                List<Contradiction.Finding> f = Contradiction.check(r[3], Collections.singletonList(r[2]), "");
                boolean clear = false;
                for (Contradiction.Finding x : f) clear |= x.clear();
                boolean right = r[1].equals("ok") ? f.isEmpty() : r[1].equals("troca") ? !f.isEmpty() : clear;
                int[] n = by.computeIfAbsent(r[0], k -> new int[2]);
                n[1]++;
                if (right) n[0]++;
                else if (!Boolean.getBoolean("elx.hide") || h == 0) miss.append("    errou [").append(r[0]).append("] ").append(r[2]).append(" × ").append(r[3]).append(" → ").append(f).append('\n');
            }
            log.append("  ").append(half[h]).append(':');
            for (Map.Entry<String, int[]> e : by.entrySet()) log.append(' ').append(e.getKey()).append(' ').append(e.getValue()[0]).append('/').append(e.getValue()[1]);
            log.append('\n').append(miss);
            int[] ok = by.get("parafrase");
            assertTrue(ok[1] - ok[0] <= 1, "alarme falso em paráfrase:\n" + log);   // the priority: few false alarms
        }
        Bench.report("contradicao-dev.txt", log.toString());
    }
}
