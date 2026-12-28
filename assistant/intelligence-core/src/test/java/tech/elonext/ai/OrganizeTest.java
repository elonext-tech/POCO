package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** What the screens Agenda and Notas e tarefas do on top of what the voice already did. */
class OrganizeTest {
    @Test void tasksAreEditedFinishedAndReopened() throws Exception {
        try (JdbcDb db = JdbcDb.memory()) {
            tech.elonext.ai.storage.Schema.migrate(db);
            Reminders r = new Reminders(db, () -> 1000L);
            long id = r.create("revisar", null, "tela");
            assertTrue(r.edit(id, " revisar o projeto ", 5000L));
            assertEquals("revisar o projeto", r.get(id).title); assertEquals(Long.valueOf(5000L), r.get(id).due);
            assertFalse(r.edit(id, "  ", null));
            assertTrue(r.complete(id)); assertTrue(r.pending().isEmpty()); assertEquals(1, r.done(10).size());
            assertFalse(r.edit(id, "outra", null), "concluída não muda");
            assertTrue(r.reopen(id)); assertEquals(1, r.pending().size());
        }
    }

    @Test void notesAreWrittenEditedAndDeletedButNeverSecrets() throws Exception {
        try (JdbcDb db = JdbcDb.memory()) {
            tech.elonext.ai.storage.Schema.migrate(db);
            Notes n = new Notes(db, () -> 1000L);
            assertNull(n.write("ideias para o projeto"));
            assertNotNull(n.write(" ")); assertNotNull(n.write("minha senha é 1234abcd"));
            n.handle("adiciona leite na lista de compras");
            assertEquals(2, n.all().size()); assertFalse(n.all().get(0).free()); assertTrue(n.all().get(1).free());
            long id = n.all().get(1).id;
            assertNull(n.edit(id, "ideias novas")); assertEquals("ideias novas", n.of("anotações").get(0));
            assertNotNull(n.edit(id, "a senha do banco é 9988"));
            assertTrue(n.delete(id)); assertNotNull(n.edit(id, "x y"));
        }
    }

    @Test void eventsBelongToEveryDayTheyTouch() {
        ZoneId z = ZoneId.of("America/Sao_Paulo");
        LocalDate d = LocalDate.of(2026, 12, 28);
        long at = d.atTime(23, 0).atZone(z).toInstant().toEpochMilli();
        List<Agenda.Event> all = Arrays.asList(new Agenda.Event("virada", "", at, at + 7_200_000L, false),
            new Agenda.Event("feriado", "", d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), true));
        assertEquals(Arrays.asList("feriado", "virada"), Arrays.asList(Agenda.on(all, d, z).get(0).title, Agenda.on(all, d, z).get(1).title));
        assertEquals(1, Agenda.on(all, d.plusDays(1), z).size());
        assertTrue(Agenda.on(all, d.plusDays(2), z).isEmpty());
    }
}
