package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.learning.HabitDetector;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T52: habit detection on synthetic usage logs (development data, written by the developer; there is no blind set for
 * habits). Each run plants one hour habit and one sequence among random commands and counts what the detector finds.
 * The detector's thresholds were fixed before this benchmark existed; the floors below guard against regressions.
 */
class HabitBenchTest {
    static final ZoneId Z = ZoneId.of("America/Sao_Paulo");
    static final String[] VOCAB = {"abre o spotify", "abre o whatsapp", "abre o instagram", "abre o youtube", "silencia o som",
        "aumenta o volume", "baixa o volume", "abre o kindle", "abre a camera", "abre o waze", "pausa a musica", "proxima musica"};
    static final String HOUR_HABIT = "abre o spotify", SEQ_A = "silencia o som", SEQ_B = "abre o kindle";
    static final int RUNS = 20, DAYS = 42;

    static List<HabitDetector.Event> log(long seed, double habitDays, int noisePerDay, long[] nowOut) {
        Random r = new Random(seed);
        LocalDate start = LocalDate.of(2026, 11, 1);
        List<HabitDetector.Event> ev = new ArrayList<>();
        for (int d = 0; d < DAYS; d++) {
            LocalDate day = start.plusDays(d);
            if (r.nextDouble() < habitDays) ev.add(at(day, 8, r.nextInt(50), HOUR_HABIT));
            if (r.nextDouble() < habitDays) {
                int h = 9 + r.nextInt(12), m = r.nextInt(50);
                ev.add(at(day, h, m, SEQ_A));
                ev.add(at(day, h, m + 1 + r.nextInt(5), SEQ_B));
            }
            int n = r.nextInt(noisePerDay + 1);
            for (int i = 0; i < n; i++) ev.add(at(day, 7 + r.nextInt(16), r.nextInt(60), VOCAB[r.nextInt(VOCAB.length)]));
        }
        nowOut[0] = start.plusDays(DAYS).atStartOfDay(Z).toInstant().toEpochMilli();
        return ev;
    }

    static HabitDetector.Event at(LocalDate day, int h, int m, String key) {
        return new HabitDetector.Event(day.atTime(h, Math.min(59, m)).atZone(Z).toInstant().toEpochMilli(), key, key);
    }

    @Test void plantedHabitsAreFoundAndRandomUseRarelyBecomesASuggestion() throws Exception {
        StringBuilder rep = new StringBuilder("Hábitos (T52), logs sintéticos de " + DAYS + " dias, janela de " + HabitDetector.WINDOW_DAYS + " dias, " + RUNS + " sementes por cenário:\n");
        double[][] scenarios = {{0.7, 4}, {0.5, 6}, {0.0, 6}};
        double[] floorsRecall = {0.95, 0.8, 0};
        for (int s = 0; s < scenarios.length; s++) {
            double p = scenarios[s][0]; int noise = (int) scenarios[s][1];
            int hourFound = 0, seqFound = 0, falses = 0;
            for (int seed = 1; seed <= RUNS; seed++) {
                long[] now = new long[1];
                List<HabitDetector.Habit> hs = HabitDetector.detect(log(seed * 31L + s, p, noise, now), Z, now[0]);
                for (HabitDetector.Habit h : hs) {
                    if (h.id.equals("hora:" + HOUR_HABIT + "@8")) hourFound++;
                    else if (h.id.equals("sequencia:" + SEQ_A + "\u2192" + SEQ_B)) seqFound++;
                    else falses++;
                }
            }
            rep.append(String.format(Locale.ROOT, "  hábito em %.0f%% dos dias, até %d comandos aleatórios/dia: horário achado %d/%d, sequência achada %d/%d, sugestões falsas %d (%.2f por execução)%n",
                p * 100, noise, hourFound, RUNS, seqFound, RUNS, falses, falses / (double) RUNS));
            if (p > 0) {
                assertTrue(hourFound >= floorsRecall[s] * RUNS && seqFound >= floorsRecall[s] * RUNS, rep.toString());
            }
            assertTrue(falses / (double) RUNS <= 0.5, "sugestões falsas demais\n" + rep);
        }
        Bench.report("habits.txt", rep.toString());
    }
}
