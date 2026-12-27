package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.learning.HabitDetector;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** T52, objetivos 13 e 14: hábitos tirados dos comandos pelo caminho inteiro, com relógio simulado e executor falso, só como sugestão, com confirmação e reversão. */
class HabitsTest {
    static final ZoneId Z = ZoneId.of("America/Sao_Paulo");

    static final class Fake implements DeviceCommands.Executor {
        final List<String> ran = new ArrayList<>();
        @Override public Map<String, String> launchableApps() { return Collections.singletonMap("Spotify", "com.spotify.music"); }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind.name()); return new DeviceCommands.Result(true, "ok"); }
    }

    final AtomicLong now = new AtomicLong(LocalDate.of(2026, 12, 1).atTime(8, 5).atZone(Z).toInstant().toEpochMilli());
    final Fake fx = new Fake();
    final Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> Z);
    { ai.setDeviceExecutor(fx); }

    Response say(String t) { return ai.handle(Request.text(t), null); }

    /** Five mornings: at 8h, silence and then open Spotify two minutes later. */
    void fiveMornings() {
        for (int d = 0; d < 5; d++) {
            say("silencia o som");
            now.addAndGet(120_000);
            say("abre o spotify");
            now.addAndGet(86_400_000L - 120_000);
        }
    }

    @Test void repeatedCommandsBecomeSuggestionsNeverActions() {
        fiveMornings();
        int ran = fx.ran.size();
        List<HabitDetector.Habit> hs = ai.habits();
        Set<String> ids = new HashSet<>();
        for (HabitDetector.Habit h : hs) ids.add(h.id);
        assertTrue(ids.contains("sequencia:silencia o som\u2192abre o spotify"), ids.toString());
        assertTrue(ids.contains("hora:silencia o som@8"), ids.toString());
        Response r = say("que habitos voce notou");
        assertTrue(r.text.contains("Depois de silenciar o som, você costuma abrir spotify"), r.text);
        assertEquals(ran, fx.ran.size(), "observar e sugerir não executa nada");
        assertEquals(0, ai.procedures.count(), "nada é criado sem o dono aceitar");
    }

    @Test void acceptingMakesAProcedureAndDismissingStopsTheSuggestion() {
        fiveMornings();
        HabitDetector.Habit seq = null, hour = null;
        for (HabitDetector.Habit h : ai.habits()) {
            if (h.kind == HabitDetector.Kind.SEQUENCE) seq = h;
            else if (h.id.equals("hora:abre o spotify@8")) hour = h;
        }
        assertNotNull(seq); assertNotNull(hour);
        assertNull(ai.procedureFromHabit(seq, "Modo manhã").refusal);
        assertNotNull(ai.procedures.find("modo manha"));
        for (HabitDetector.Habit h : ai.habits()) assertNotEquals(HabitDetector.Kind.SEQUENCE, h.kind, "o procedimento já cobre a sequência");
        ai.dismissHabit(hour.id);
        for (HabitDetector.Habit h : ai.habits()) assertNotEquals(hour.id, h.id, "dispensado não volta");
        say("modo manha");
        assertEquals(Arrays.asList("VOLUME", "OPEN_APP"), fx.ran.subList(fx.ran.size() - 2, fx.ran.size()));
    }

    @Test void pausedLearningSensitiveCommandsAndFewDaysGiveNothing() {
        for (int d = 0; d < 3; d++) { say("silencia o som"); now.addAndGet(86_400_000L); }
        assertTrue(ai.habits().isEmpty(), "3 dias não bastam");
        for (int d = 0; d < 5; d++) { say("ligue para 71 99999-1234"); say("confirmo"); now.addAndGet(86_400_000L); }
        for (HabitDetector.Habit h : ai.habits()) assertFalse(h.id.contains("ligue"), "ligar nunca vira hábito sugerido");
        fiveMornings();
        assertFalse(ai.habits().isEmpty());
        ai.learning.setPaused(true);
        assertTrue(ai.habits().isEmpty(), "pausado não observa");
        assertTrue(say("quais sao meus habitos").text.contains("pausado"));
    }
}
